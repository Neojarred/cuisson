package app.cuisson.importer

import com.fleeksoft.ksoup.nodes.Document
import kotlinx.serialization.json.JsonPrimitive

/** What somebody wrote under their video or photo, and the picture that goes with it. */
internal class Caption(val text: String, val title: String?, val imageUrl: String?)

/**
 * Finds the caption in a page from a social network.
 *
 * These pages have no recipe data, and what a reader sees is drawn by a script from a block of
 * JSON. The caption is in that block whole, while the page's own description tag holds only
 * the first hundred characters or so.
 *
 * Checked on real YouTube pages only. An Instagram profile fetched without an account came back
 * with no text in it, so its posts may too. Pasting the caption works whatever the site does.
 */
internal fun captionIn(html: String, document: Document, sourceUrl: String?): Caption? {
    val host = Regex("https?://([^/:?#]+)").find(sourceUrl.orEmpty())?.groupValues?.get(1)
        ?.lowercase().orEmpty()
    fun on(site: String) = host == site || host.endsWith(".$site")
    fun meta(name: String) =
        document.select("meta[property=$name]").attr("content").trim().takeIf { it.isNotEmpty() }

    return when {
        on("youtube.com") || on("youtu.be") -> jsonTextAfter(html, "\"shortDescription\":")
            ?.let { Caption(it, meta("og:title"), meta("og:image")) }
        on("tiktok.com") -> {
            val from = html.indexOf("\"itemStruct\":").takeIf { it >= 0 } ?: return null
            jsonTextAfter(html, "\"desc\":", from)?.let { Caption(it, null, meta("og:image")) }
        }
        on("instagram.com") || on("facebook.com") -> meta("og:description")?.let { description ->
            // "120 likes, 4 comments - someone on 3 May: "the caption"." on Instagram.
            val quoted = description.substringAfter(": \"", "").substringBeforeLast('"')
            Caption(quoted.ifEmpty { description }, null, meta("og:image"))
        }
        else -> null
    }?.takeIf { it.text.isNotBlank() }
}

/** Reads the JSON string that follows [key], by hand, because a caption can be thousands long. */
private fun jsonTextAfter(html: String, key: String, from: Int = 0): String? {
    val open = html.indexOf(key, from).takeIf { it >= 0 }?.let { it + key.length } ?: return null
    if (html.getOrNull(open) != '"') return null
    var at = open + 1
    while (at < html.length && html[at] != '"') at += if (html[at] == '\\') 2 else 1
    if (at >= html.length) return null
    return runCatching {
        (lenientJson.parseToJsonElement(html.substring(open, at + 1)) as JsonPrimitive).content
    }.getOrNull()
}
