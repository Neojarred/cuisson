package app.cuisson.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import app.cuisson.data.SyncPictures
import app.cuisson.data.pagePhotoName
import app.cuisson.data.userImageName
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Where a recipe's picture lives.
 *
 * Images are copied into the app's own storage rather than fetched from the publisher
 * each time. Two reasons, and both are decisions rather than convenience: the app has to
 * work in a kitchen with no signal, and a page that is later edited or taken down should
 * not silently change the recipe you saved.
 *
 * Nothing in here is ever uploaded. See ADR-0007.
 */
class ImageStore(context: Context) : SyncPictures {

    private val resolver = context.contentResolver
    private val directory = File(context.filesDir, "images").apply { mkdirs() }

    override fun write(name: String, bytes: ByteArray): String {
        val file = File(directory, "$name.img")
        file.writeBytes(bytes)
        return file.absolutePath
    }

    override fun read(path: String): ByteArray? = File(path).takeIf { it.isFile }?.readBytes()

    override fun stamp(path: String): String? =
        File(path).takeIf { it.isFile }?.let { "${it.length()}-${it.lastModified()}" }

    /**
     * Deletes pictures no recipe uses any more, which is what a recipe deleted on another
     * device leaves behind. Only old ones: a new one may belong to an import still going on.
     */
    fun sweep(used: () -> List<String>) {
        val yesterday = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        // Listed before asking what is used, so a picture kept in between is not on the list.
        val old = directory.listFiles { file -> file.lastModified() < yesterday }.orEmpty()
        if (old.isEmpty()) return
        val inUse = used().toSet()
        old.filter { it.absolutePath !in inUse }.forEach { it.delete() }
    }

    /**
     * Holds a picture belonging to a recipe nobody has accepted yet.
     *
     * The Review downloads the image before the user decides, because an import that
     * shows no picture reads as one that went wrong even when every ingredient is
     * correct. Accepting the recipe promotes the file; discarding deletes it.
     */
    fun writeStaging(bytes: ByteArray): String = write(STAGING, bytes)

    /**
     * Takes a specific staged file, not whichever one happens to be lying around.
     *
     * An import abandoned with the back gesture never reaches Discard, so its staged
     * image survives. Promoting "the staging file" then attached one recipe's photograph
     * to the next recipe saved.
     */
    fun promoteStaged(stagedPath: String?, recipeId: String): String? {
        val staged = stagedPath?.let(::File)?.takeIf { it.exists() } ?: return null
        val destination = File(directory, "$recipeId.img")
        return if (staged.renameTo(destination)) destination.absolutePath else null
    }

    /** A picture for a recipe found in another app's file, before anyone has chosen to keep it. */
    fun writeFound(recipeId: String, bytes: ByteArray) = write("$FOUND$recipeId", bytes)

    fun promoteFound(recipeId: String): String? =
        promoteStaged(File(directory, "$FOUND$recipeId.img").path, recipeId)

    fun clearStaging() {
        File(directory, "$STAGING.img").delete()
        directory.listFiles { file -> file.name.startsWith(FOUND) }?.forEach { it.delete() }
    }

    private companion object {
        const val STAGING = "staging"
        const val FOUND = "found-"
        const val LONGEST_SIDE = 1600
    }

    fun pathFor(recipeId: String): String? =
        File(directory, "$recipeId.img").takeIf { it.exists() }?.absolutePath

    /** The recipe's pictures, the publisher's and the user's own. */
    fun delete(recipeId: String) {
        File(directory, "$recipeId.img").delete()
        // Those that came from another device say in their name which picture they are.
        directory.listFiles { file -> file.name.startsWith("$recipeId-") }?.forEach { it.delete() }
    }

    /**
     * Copies a photograph the user picked, small enough to keep hundreds of.
     *
     * The name changes every time, because pictures are cached by path and a second photo
     * under the first one's name would go on showing the first.
     */
    fun writeOwn(recipeId: String, picked: Uri, now: Long): String? = runCatching {
        val name = "${userImageName(recipeId)}-$now"
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder turns a photo taken sideways the right way up.
            val photo = ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(resolver, picked)
            ) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > LONGEST_SIDE) {
                    val scale = LONGEST_SIDE.toDouble() / longest
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1),
                    )
                }
            }
            ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                .toByteArray()
        } else {
            resolver.openInputStream(picked)!!.use { it.readBytes() }
        }
        deleteOwn(recipeId)
        write(name, bytes)
    }.getOrNull()

    /**
     * Keeps the photo of a printed page. Smaller than what was read, and still sharp enough to
     * check a quantity on.
     */
    fun writePage(recipeId: String, position: Int, photo: File): String? {
        val picture = PageReading.open(resolver, Uri.fromFile(photo), longest = 2000) ?: return null
        val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        return write(pagePhotoName(recipeId, position), bytes)
    }

    fun deleteOwn(recipeId: String) {
        directory.listFiles { file -> file.name.startsWith(userImageName(recipeId)) }
            ?.forEach { it.delete() }
    }
}
