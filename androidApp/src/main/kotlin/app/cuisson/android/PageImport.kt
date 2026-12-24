package app.cuisson.android

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.cuisson.domain.PagePhoto
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.importer.ImportOutcome
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * An import from photographed pages, from the first photo to the saved recipe.
 *
 * It outlives the screen, because people turn the phone while photographing a book. Copying ten
 * photos, reading them and saving them all go on, and nothing is started twice.
 *
 * Each import has a folder of its own. Two can be open at once, one of them in the gallery's task.
 */
class PageImport(app: Application) : AndroidViewModel(app) {

    var state by mutableStateOf<ImportState>(ImportState.AskingForUrl(""))

    /** Whether what is on the screen came from photos, and is therefore kept here. */
    var underWay = false
        private set

    /** The photo the camera app is taking now. */
    var shot: String? = null

    private var pending = emptyList<Uri>()
    private var job: Job? = null
    private var folder: File? = null

    private val all = File(app.cacheDir, "pages")

    fun newShot(): File = File(ownFolder(), "shot-${System.currentTimeMillis()}.jpg").also { shot = it.path }

    private fun ownFolder(): File = folder?.also { it.mkdirs() } ?: File(all, UUID.randomUUID().toString()).also {
        // Whatever an import left behind when Android stopped the app in the middle of it, and nobody
        // came back to. One still open in another window is not that, however old it is.
        val lastWeek = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
        all.listFiles()?.filter { old -> old.lastModified() < lastWeek && old.path !in open }?.forEach { old -> old.deleteRecursively() }
        it.mkdirs()
        open += it.path
        folder = it
    }

    /**
     * Copies the photos in, because the right to read a shared one ends with the screen.
     *
     * The camera's own file stays until the import is over. Android may have written down that it
     * is still to be copied, and look for it again after stopping the app.
     */
    fun add(photos: List<Uri>) {
        if (photos.isEmpty()) return
        val before = (state as? ImportState.Pages)?.paths.orEmpty()
        val wanted = photos.take(MOST_PAGES - before.size)
        underWay = true
        pending = wanted
        state = ImportState.Pages(before, adding = true)
        job?.cancel()
        job = viewModelScope.launch {
            val into = ownFolder()
            var unread = 0
            wanted.forEach { photo ->
                val path = withContext(Dispatchers.IO) { copy(photo, into) }
                ensureActive()
                if (path == null) unread++
                pending = pending - photo
                state = ImportState.Pages((state as? ImportState.Pages)?.paths.orEmpty() + listOfNotNull(path), adding = true)
            }
            val paths = (state as? ImportState.Pages)?.paths.orEmpty()
            val problems = listOfNotNull(
                words.photosUnread(unread).takeIf { unread > 0 },
                words.tooManyPages(MOST_PAGES).takeIf { photos.size > wanted.size },
            )
            state = if (paths.isEmpty()) ImportState.Broke(words.photosUnread(maxOf(unread, 1)))
            else ImportState.Pages(paths, problem = problems.joinToString(" ").ifEmpty { null })
        }
    }

    private fun copy(photo: Uri, into: File): String? {
        val picture = PageReading.open(getApplication<Application>().contentResolver, photo) ?: return null
        val file = File(into, "${UUID.randomUUID()}.jpg")
        return try {
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            file.path
        } catch (e: java.io.IOException) {
            file.delete()
            null
        } finally {
            picture.recycle()
        }
    }

    fun read() {
        val paths = (state as? ImportState.Pages)?.takeIf { !it.adding }?.paths ?: return
        state = ImportState.Pages(paths, reading = true)
        job?.cancel()
        job = viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                try {
                    Cuisson.pageReading(getApplication()).use { reading ->
                        val pages = paths.mapNotNull { ensureActive(); reading.read(File(it)) }
                        if (pages.all { it.lines.isEmpty() }) null else Cuisson.importPipeline.fromPages(pages)
                    }
                } catch (e: OutOfMemoryError) {
                    null
                }
            }
            state = if (outcome is ImportOutcome.NeedsWork) ImportState.Reviewing(outcome.draft, clean = false, pages = paths)
            else ImportState.Broke(words.nothingOnPage)
        }
    }

    /** The recipe and its pages at once, so that no device ever syncs one without the other. */
    fun save(recipe: Recipe, review: ImportState.Reviewing) {
        val saving = ImportState.Saving(recipe.id, review)
        state = saving
        val app = getApplication<Application>()
        val store = ImageStore(app)
        val repository = Cuisson.repository(app)
        val from = folder
        val work = Cuisson.background.async {
            val said = try {
                val kept = review.pages.mapIndexedNotNull { index, path ->
                    store.writePage(recipe.id.value, index, File(path))?.let { PagePhoto(index, it) }
                }
                repository.saveAll(listOf(recipe.copy(pagePhotos = kept)))
                val lost = review.pages.size - kept.size
                if (lost > 0) "${words.saved} ${words.photosUnread(lost)}" else words.saved
            } catch (e: Exception) {
                // A full phone, nearly always. The Review comes back with everything in it.
                store.delete(recipe.id.value)
                null
            }
            if (said != null) {
                from?.deleteRecursively()
                // Leaving the screen asked for a sync too, perhaps before there was anything to send.
                Syncing.now(app)
            }
            withContext(Dispatchers.Main) { Toast.makeText(app, said ?: words.noRoom, Toast.LENGTH_LONG).show() }
            said != null
        }
        saves[recipe.id.value] = saving to work
        work.invokeOnCompletion { saves -= recipe.id.value }
        follow(saving, work)
    }

    /** Waits for a save, perhaps one that a screen Android has taken away had started. */
    private fun follow(saving: ImportState.Saving, work: Deferred<Boolean>) {
        viewModelScope.launch {
            val saved = work.await()
            // Unless something else was shared here in the meantime.
            if (state === saving) state = if (saved) ImportState.Done else saving.review
        }
    }

    override fun onCleared() { folder?.let { open -= it.path } }

    /** Forgets this import and its photos. One that is being saved deletes its own when it is done. */
    fun drop() {
        job?.cancel()
        if (state !is ImportState.Saving) folder?.deleteRecursively()
        folder?.let { open -= it.path }
        folder = null
        pending = emptyList()
        underWay = false
    }

    fun keep(out: Bundle) {
        out.putString(SHOT, shot)
        out.putString(FOLDER, folder?.path)
        folder?.setLastModified(System.currentTimeMillis())
        val now = state
        val paths = when (now) {
            is ImportState.Pages -> now.paths
            is ImportState.Reviewing -> now.pages
            is ImportState.Saving -> now.review.pages
            else -> return
        }
        out.putStringArrayList(PAGES, ArrayList(paths))
        out.putStringArrayList(PENDING, ArrayList(pending.map(Uri::toString)))
        out.putBoolean(READ, now !is ImportState.Pages || now.reading)
        if (now is ImportState.Saving) out.putString(SAVING, now.id.value)
    }

    /** After Android stopped the app, which it often does while the camera is open. */
    fun restore(from: Bundle): Boolean {
        shot = from.getString(SHOT)
        folder = from.getString(FOLDER)?.let(::File)?.takeIf { it.isDirectory }?.also { open += it.path }
        from.getString(SAVING)?.let { id ->
            saves[id]?.let { (saving, work) ->
                underWay = true
                state = saving
                follow(saving, work)
                return true
            }
            if (Cuisson.repository(getApplication()).find(RecipeId(id)) != null) {
                underWay = true
                state = ImportState.Done
                return true
            }
        }
        val pages = from.getStringArrayList(PAGES)?.filter { File(it).isFile }.orEmpty()
        val waiting = from.getStringArrayList(PENDING)?.map(Uri::parse).orEmpty()
        if (pages.isEmpty() && waiting.isEmpty()) return false
        underWay = true
        state = ImportState.Pages(pages)
        if (waiting.isNotEmpty()) add(waiting) else if (from.getBoolean(READ)) read()
        return true
    }

    companion object {
        /** A recipe longer than this is a chapter. */
        const val MOST_PAGES = 10

        /** Folders of imports that are on a screen now. */
        private val open: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Saves that are not done, by recipe, for a screen that comes back during one. */
        private val saves = ConcurrentHashMap<String, Pair<ImportState.Saving, Deferred<Boolean>>>()

        private const val SHOT = "shot"
        private const val FOLDER = "folder"
        private const val PAGES = "pages"
        private const val PENDING = "pending"
        private const val READ = "read"
        private const val SAVING = "saving"
    }
}
