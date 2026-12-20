package app.cuisson.domain

/**
 * Reduces a recipe's address to the part that identifies the page.
 *
 * The same recipe reaches Cuisson by several spellings of one address. A link shared from
 * a phone carries tracking parameters, a link copied from a browser may not, and the host
 * may or may not have www in front of it. Comparing the addresses as written therefore
 * misses duplicates that are plainly the same page.
 *
 * Deliberately conservative. Only what is known to be tracking is removed, because the rest
 * of a query can be the recipe itself: `recipe.php?id=12`, or `watch?v=` on YouTube. An
 * unknown parameter costs a missed duplicate. Dropping it would call two recipes one. Two
 * different addresses for the same dish are not duplicates and this is not trying to catch them.
 */
fun sourceUrlKey(url: String?): String? {
    val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // The video's id is case sensitive, and reaches us in four kinds of address.
    YOUTUBE.find(trimmed)?.let { return "youtube/" + it.groupValues[1] }

    val address = trimmed.substringBefore('#')
    val page = address.substringBefore('?').lowercase()
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .trimEnd('/')
        .takeIf { it.isNotEmpty() } ?: return null
    val query = address.substringAfter('?', "").split('&')
        .filter { it.isNotEmpty() && !isTracking(it.substringBefore('=').lowercase()) }
        .sorted()
    return if (query.isEmpty()) page else page + "?" + query.joinToString("&")
}

private fun isTracking(name: String) = name.startsWith("utm_") || name in TRACKING

private val TRACKING = setOf(
    "fbclid", "gclid", "dclid", "msclkid", "yclid", "twclid", "ttclid", "mc_cid", "mc_eid",
    "igsh", "igshid", "si", "_ga", "_gl", "ref", "ref_src", "ref_url", "share", "smid", "cmpid",
)

private val YOUTUBE = Regex(
    "^(?:https?://)?(?:(?:www|m)\\.)?(?:youtu\\.be/|youtube\\.com/(?:shorts/|watch\\?(?:[^#]*&)?v=))([\\w-]{11})(?![\\w-])",
    RegexOption.IGNORE_CASE,
)
