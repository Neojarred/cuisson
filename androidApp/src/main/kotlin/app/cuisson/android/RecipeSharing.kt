package app.cuisson.android

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.FileProvider
import app.cuisson.domain.Recipe
import java.io.File

enum class ShareAs { TEXT, FILE, PRINT }

/** Hands a recipe to another app, as words, as a file another Cuisson opens, or on paper. */
class RecipeSharing(private val activity: Activity) {

    fun text(recipe: Recipe, body: String) = activity.startActivity(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, recipe.title)
                .putExtra(Intent.EXTRA_TEXT, body),
            null,
        )
    )

    /** Writes the file where another app can be lent it. The last one shared is cleared first. */
    fun keep(recipe: Recipe, bytes: ByteArray): File {
        val folder = File(activity.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
        return File(folder, fileName(recipe) + ".cuisson").apply { writeBytes(bytes) }
    }

    fun file(recipe: Recipe, file: File) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        activity.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND)
                    .setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_SUBJECT, recipe.title)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                null,
            )
        )
    }

    /** Android's own print dialog, which is also where "Save as PDF" lives. */
    fun print(recipe: Recipe, page: (photo: String?) -> String) {
        val photo = recipe.userImagePath?.let(::File)?.takeIf { it.isFile }?.let {
            "data:image/jpeg;base64," + Base64.encodeToString(it.readBytes(), Base64.NO_WRAP)
        }
        val web = WebView(activity)
        // Scripts are off by default and the page has none. Nothing is fetched either.
        web.settings.blockNetworkLoads = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val name = fileName(recipe)
                (activity.getSystemService(Context.PRINT_SERVICE) as PrintManager).print(
                    name,
                    view.createPrintDocumentAdapter(name),
                    PrintAttributes.Builder().build(),
                )
                printing = null
            }
        }
        web.loadDataWithBaseURL(null, page(photo), "text/html", "utf-8", null)
        // Nothing on the screen holds this view, and it must live until the page is drawn.
        printing = web
    }

    private fun fileName(recipe: Recipe): String =
        recipe.title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\s]+"), " ").trim().take(60).ifEmpty { "recipe" }

    private companion object {
        var printing: WebView? = null
    }
}
