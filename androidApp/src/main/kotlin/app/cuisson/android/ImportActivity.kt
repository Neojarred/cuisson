package app.cuisson.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.cuisson.data.SavedSource
import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.Recipe
import app.cuisson.domain.RecipeId
import app.cuisson.domain.toRecipe
import app.cuisson.importer.ImportOutcome
import app.cuisson.importer.OtherAppImport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.time.Clock

/**
 * Where a shared link becomes a recipe.
 *
 * Registered for the Android share sheet, so browsing happens wherever the user already
 * browses and Cuisson never needs a browser of its own. That was decided in D2, and it is
 * also what keeps ADR-0005 true: the fetch happens here, on this device, because a person
 * pressed share on a page they were reading.
 */
class ImportActivity : ComponentActivity() {

    private val pageImport: PageImport by viewModels()
    private var state: ImportState
        get() = pageImport.state
        set(value) { pageImport.state = value }
    private val imageStore by lazy { ImageStore(applicationContext) }

    /** The file being read, kept so that turning the phone reads it again. */
    private var file: Uri? = null

    private var reading: Job? = null
    private var picture: Job? = null

    /**
     * One import at a time, and the last one asked for wins. Android can restart this screen
     * with an old link and hand it a new one straight after. With both running, the slower
     * one would have been shown.
     */
    private fun read(block: suspend CoroutineScope.() -> Unit) {
        reading?.cancel()
        picture?.cancel()
        reading = lifecycleScope.launch(block = block)
    }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val file = pageImport.shot?.let(::File)
        pageImport.shot = null
        if (taken && file != null) pageImport.add(listOf(Uri.fromFile(file))) else file?.delete()
    }

    private val choosePages = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(PageImport.MOST_PAGES)
    ) { pageImport.add(it) }

    private val openFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(::readFile) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val typed = savedInstanceState?.getStringArray(STATE_TYPED)
        val address = savedInstanceState?.getString(STATE_ADDRESS)
        when {
            // The phone was turned, and the photos are where they were.
            pageImport.underWay -> Unit
            savedInstanceState != null && pageImport.restore(savedInstanceState) -> Unit
            savedInstanceState?.getString(STATE_FILE) != null ->
                readFile(Uri.parse(savedInstanceState.getString(STATE_FILE)))
            typed != null -> state = ImportState.TypingText(typed[0], typed[1])
            address != null -> state = ImportState.AskingForUrl(address)
            else -> handle(intent)
        }

        setContent {
            CuissonTheme {
                if (state is ImportState.Done) LaunchedEffect(Unit) { finish() }
                ImportScreen(
                    state = state,
                    onUrlChanged = { state = ImportState.AskingForUrl(it) },
                    onSubmit = ::start,
                    onTypeInstead = { state = ImportState.TypingText("", "") },
                    onTypedChanged = { t, b -> state = ImportState.TypingText(t, b) },
                    onParseTyped = ::parseTyped,
                    onSave = ::save,
                    onCancel = { imageStore.clearStaging(); finish() },
                    onOpenSettings = ::openAppSettings,
                    onOpenSaved = ::openSaved,
                    onImportAnyway = ::importAnyway,
                    onOpenFile = { openFile.launch(arrayOf("*/*")) },
                    onChoose = { state = it },
                    onSaveFound = ::saveFound,
                    onPhotograph = ::photograph,
                    onChoosePages = {
                        choosePages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly, PageImport.MOST_PAGES, true)
                        )
                    },
                    onPagesChanged = { state = ImportState.Pages(it) },
                    onReadPages = pageImport::read,
                )
            }
        }
    }

    /**
     * Sharing a second link while this screen is open delivers a new intent to the
     * running activity rather than creating another one. Without this the app would sit
     * showing the previous recipe and appear to have ignored the share.
     */
    /** A recipe saved from a browser goes to the NAS without Cuisson itself being opened. */
    override fun onStop() {
        super.onStop()
        Syncing.now(this)
    }

    /** Not when Android takes the screen away for its own reasons, because then it comes back. */
    override fun onDestroy() {
        if (isFinishing) pageImport.drop()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** A recipe typed out by hand is the one thing here that cannot be fetched again. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pageImport.keep(outState)
        when (val now = state) {
            is ImportState.TypingText ->
                outState.putStringArray(STATE_TYPED, arrayOf(now.title, now.body))
            is ImportState.AskingForUrl -> outState.putString(STATE_ADDRESS, now.input)
            is ImportState.ReadingFile, is ImportState.Found ->
                outState.putString(STATE_FILE, file?.toString())
            else -> Unit
        }
    }

    private fun handle(intent: Intent?) {
        reading?.cancel()
        picture?.cancel()
        pageImport.drop()
        if (!Cuisson.mayWrite(this)) {
            state = ImportState.ReadOnly
            return
        }
        photosFrom(intent)?.let {
            state = ImportState.Pages(emptyList())
            return pageImport.add(it)
        }
        fileFrom(intent)?.let { return readFile(it) }
        val shared = sharedTextFrom(intent)
        state = if (shared != null) ImportState.Working(shared) else ImportState.AskingForUrl("")
        if (shared != null) start(shared)
    }

    /**
     * Whether a failure happened before any server was reached.
     *
     * These two causes cannot be told apart from inside the app. The device may be
     * offline, or this app in particular may have been denied the network, which
     * GrapheneOS allows per app and enforces in the network stack: checkSelfPermission
     * still answers "granted" while every connection fails, and ConnectivityManager
     * reports no network at all because we are not allowed to see one.
     *
     * So the message names both possibilities instead of guessing at one. Being told the
     * wrong cause confidently is worse than being told two and shown where to look.
     */
    private fun failedBeforeReachingAnyServer(reason: String): Boolean = listOf(
        "UnknownHostException", "ConnectException", "SecurityException",
        "SocketException", "NoRouteToHost", "UnresolvedAddress",
    ).any { reason.contains(it, ignoreCase = true) }

    /** Photos shared from a gallery. Someone sending a picture here has photographed a recipe. */
    @Suppress("DEPRECATION")
    private fun photosFrom(intent: Intent?): List<Uri>? {
        if (intent?.type?.startsWith("image/") != true) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }?.takeIf { it.isNotEmpty() }
    }

    /**
     * Hands over to the phone's own camera app, which needs no permission from the user. Cuisson
     * never asks for the camera itself.
     */
    private fun photograph() {
        val file = pageImport.newShot()
        try {
            takePhoto.launch(FileProvider.getUriForFile(this, "$packageName.files", file))
        } catch (e: ActivityNotFoundException) {
            pageImport.shot = null
            Toast.makeText(this, words.noCamera, Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun fileFrom(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM)
        Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "content" }
        else -> null
    }

    /**
     * Reads a file exported by another recipe app, or a web page saved to the phone.
     *
     * Cuisson's own Export File has to go through Restore instead, which keeps ids, cookbooks
     * and Cook Entries, so it is passed on to the screen that does that.
     */
    private fun readFile(uri: Uri) {
        if (contentResolver.getType(uri)?.startsWith("image/") == true) {
            state = ImportState.Pages(emptyList())
            return pageImport.add(listOf(uri))
        }
        file = uri
        state = ImportState.ReadingFile
        val repository = Cuisson.repository(this)
        val exports = Cuisson.exports(this)
        read {
            val next = withContext(Dispatchers.IO) {
                try {
                    if (contentResolver.inPieces(uri, cacheDir, exports::isExport)) return@withContext null
                    val bytes = contentResolver.readWhole(uri)
                    imageStore.clearStaging()
                    val now = Clock.System.now()
                    val found = mutableListOf<FoundItem>()
                    OtherAppImport.read(bytes) { one ->
                        val recipe = one.toRecipe(UUID.randomUUID().toString(), now, words.untitled)
                        one.picture?.let { imageStore.writeFound(recipe.id.value, it) }
                        found += FoundItem(recipe, one.draft.imageUrl)
                    }
                    val already = repository.alreadySaved(found.map { it.recipe })
                    if (found.isEmpty()) ImportState.Broke(words.noRecipeInFile)
                    else ImportState.Found(
                        items = found,
                        already = already,
                        chosen = found.map { it.recipe.id }.toSet() - already,
                    )
                } catch (e: Exception) {
                    ImportState.Broke(words.fileUnread)
                } catch (e: OutOfMemoryError) {
                    ImportState.Broke(
                        words.fileTooLarge
                    )
                }
            }
            if (next != null) {
                state = next
            } else {
                startActivity(
                    Intent(Intent.ACTION_VIEW, uri, this@ImportActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                finish()
            }
        }
    }

    private fun saveFound(state: ImportState.Found) {
        val kept = state.items.filter { it.recipe.id in state.chosen }
        val repository = Cuisson.repository(this)
        val store = imageStore
        this.state = ImportState.ReadingFile
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                repository.saveAll(
                    kept.map { it.recipe.copy(imagePath = store.promoteFound(it.recipe.id.value)) }
                )
                store.clearStaging()
            }
            // A saved web page names its picture rather than holding it.
            Cuisson.background.launch {
                kept.filter { it.imageUrl != null && store.pathFor(it.recipe.id.value) == null }.forEach {
                    Cuisson.importPipeline.fetcher.fetchBytes(it.imageUrl!!)?.let { bytes ->
                        repository.setImagePath(it.recipe.id, store.write(it.recipe.id.value, bytes))
                    }
                }
            }
            val said = words.savedRecipes(kept.size)
            Toast.makeText(this@ImportActivity, said, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun sharedTextFrom(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
        Intent.ACTION_VIEW -> intent.dataString
        else -> null
    }?.takeIf { it.isNotBlank() }

    private fun start(input: String) {
        state = ImportState.Working(input)
        read {
            val outcome = Cuisson.importPipeline.importUrl(input)
            Log.i(IMPORT_LOG, describeForLog(input, outcome))
            // Every outcome that produces a Review goes through reviewOf, which is
            // what starts the image download. An earlier version built two of these
            // states inline and silently skipped it.
            state = when (outcome) {
                is ImportOutcome.Ready, is ImportOutcome.NeedsWork -> reviewOf(outcome)
                is ImportOutcome.Blocked -> ImportState.Refused(outcome.status, outcome.url)
                is ImportOutcome.Failed ->
                    if (failedBeforeReachingAnyServer(outcome.describe)) {
                        ImportState.NoNetworkPermission
                    } else {
                        ImportState.Broke(outcome.describe)
                    }
                // Not an address, so it is presumably the recipe itself: someone
                // selected text in another app and shared it here.
                is ImportOutcome.NotAUrl ->
                    reviewOf(Cuisson.importPipeline.fromText(outcome.input))
            }
        }
    }

    private fun reviewOf(outcome: ImportOutcome): ImportState {
        val review = when (outcome) {
            is ImportOutcome.Ready -> ImportState.Reviewing(outcome.draft, clean = true)
            is ImportOutcome.NeedsWork -> ImportState.Reviewing(outcome.draft, clean = false)
            else -> return ImportState.Broke(words.notARecipe)
        }
        // The same page imported twice is almost always a mistake rather than an
        // intention, so the recipe already saved from that address is offered first.
        // Saving a second copy stays available, because sites do edit their recipes.
        Cuisson.repository(this).findBySourceUrl(review.draft.sourceUrl)?.let { existing ->
            return ImportState.AlreadyHave(existing, review.draft, review.clean)
        }

        fetchImageForReview(review.draft.imageUrl)
        return review
    }

    private fun openSaved(id: RecipeId) {
        imageStore.clearStaging()
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_RECIPE, id.value)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finish()
    }

    private fun importAnyway(state: ImportState.AlreadyHave) {
        val review = ImportState.Reviewing(state.draft, state.clean)
        fetchImageForReview(state.draft.imageUrl)
        this.state = review
    }

    /**
     * Downloads the picture while the user is reading the Review.
     *
     * An import that lands with no photograph reads as one that failed, even when every
     * ingredient is right. So the image arrives before the decision rather than after it.
     * It goes to a staging file and is promoted only if the recipe is saved.
     */
    private fun fetchImageForReview(url: String?) {
        imageStore.clearStaging()
        if (url == null) return
        picture?.cancel()
        picture = lifecycleScope.launch {
            val bytes = Cuisson.importPipeline.fetcher.fetchBytes(url) ?: return@launch
            val path = imageStore.writeStaging(bytes)
            (state as? ImportState.Reviewing)?.takeIf { it.draft.imageUrl == url }?.let { state = it.copy(imagePath = path) }
        }
    }

    fun parseTyped(title: String, body: String) {
        state = reviewOf(Cuisson.importPipeline.fromText(body, title.takeIf { it.isNotBlank() }))
    }

    /**
     * One line per import, so a run over many sites can be measured from the device
     * rather than from a desktop whose TLS fingerprint sites treat differently.
     */
    private fun describeForLog(input: String, outcome: ImportOutcome): String {
        val host = Regex("https?://([^/]+)").find(input)?.groupValues?.get(1) ?: input.take(40)
        return when (outcome) {
            is ImportOutcome.Ready -> "OK       $host ing=${outcome.draft.ingredientLines.size} " +
                "steps=${outcome.draft.steps.size} warn=${outcome.draft.warnings.size}"
            is ImportOutcome.NeedsWork -> "THIN     $host tier=${outcome.draft.tier} " +
                "ing=${outcome.draft.ingredientLines.size}"
            is ImportOutcome.Blocked -> "BLOCKED  $host status=${outcome.status}"
            is ImportOutcome.Failed -> "FAILED   $host ${outcome.describe.take(60)}"
            is ImportOutcome.NotAUrl -> "NOTAURL  $input"
        }
    }

    private fun save(draft: DraftRecipe) {
        // A second tap before the screen has changed is not a second recipe.
        val review = state as? ImportState.Reviewing ?: return
        val id = UUID.randomUUID().toString()
        val recipe = draft.toRecipe(id, Clock.System.now(), words.untitled)
        val repository = Cuisson.repository(this)
        if (review.pages.isNotEmpty()) return pageImport.save(recipe, review)
        repository.saveAll(listOf(recipe))

        // The picture was already downloaded for the Review, so saving is a rename of
        // that exact file rather than of whatever is sitting in the staging slot.
        val staged = review.imagePath
        imageStore.promoteStaged(staged, id)?.let { repository.setImagePath(recipe.id, it) }

        // Unless the download had not finished yet, in which case it continues on the
        // application scope. This screen is closing and would cancel anything tied to it.
        if (imageStore.pathFor(id) == null) {
            val url = draft.imageUrl
            val store = imageStore
            if (url != null) {
                Cuisson.background.launch {
                    val bytes = Cuisson.importPipeline.fetcher.fetchBytes(url)
                    if (bytes != null) {
                        repository.setImagePath(recipe.id, store.write(id, bytes))
                    }
                }
            }
        }
        Toast.makeText(this, words.saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    fun openAppSettings() {
        startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            )
        )
    }
}

private const val IMPORT_LOG = "CuissonImport"
private const val STATE_TYPED = "typed"
private const val STATE_ADDRESS = "address"
private const val STATE_FILE = "file"


/** [imageUrl] is set when the file says where a picture is instead of containing it. */
data class FoundItem(val recipe: Recipe, val imageUrl: String?)

sealed interface ImportState {
    data class AskingForUrl(val input: String) : ImportState

    /** Typing or pasting the recipe itself, when there is no page to fetch. */
    data class TypingText(val title: String, val body: String) : ImportState
    data class Working(val url: String) : ImportState
    data class Reviewing(
        val draft: DraftRecipe,
        val clean: Boolean,
        val imagePath: String? = null,
        /** The photographed pages it was read from. */
        val pages: List<String> = emptyList(),
    ) : ImportState

    /** Photos of printed pages, being put in order or being read. */
    data class Pages(
        val paths: List<String>,
        val reading: Boolean = false,
        /** More photos are being copied in, so the list is not to be changed or read yet. */
        val adding: Boolean = false,
        /** What did not go in, and why. */
        val problem: String? = null,
    ) : ImportState

    /** [id] was chosen once, so that being asked twice cannot make two recipes. */
    data class Saving(val id: RecipeId, val review: Reviewing) : ImportState

    /** Saved, with nothing left to show. */
    data object Done : ImportState

    data object ReadingFile : ImportState

    /** Recipes read out of a file, waiting for the user to say which ones to keep. */
    data class Found(
        val items: List<FoundItem>,
        val already: Set<RecipeId>,
        val chosen: Set<RecipeId>,
    ) : ImportState

    /** The site refused us. Distinct from a failure because the advice differs. */
    data class Refused(val status: Int, val url: String) : ImportState
    data class Broke(val reason: String) : ImportState

    /** Only reachable where INTERNET is revocable, which in practice means GrapheneOS. */
    data object NoNetworkPermission : ImportState

    /** The Trial is over, so there is nothing to import into. */
    data object ReadOnly : ImportState

    /** This address has already been saved once. */
    data class AlreadyHave(
        val existing: SavedSource,
        val draft: DraftRecipe,
        val clean: Boolean,
    ) : ImportState
}
