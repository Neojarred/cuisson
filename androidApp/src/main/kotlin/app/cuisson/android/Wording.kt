package app.cuisson.android

import app.cuisson.domain.Cookbook
import app.cuisson.text.Words
import java.util.Locale

/**
 * What the interface says, in the phone's language.
 *
 * Read afresh every time. Android rebuilds each screen when the language changes, so nothing
 * is left showing the old one.
 */
internal val words: Words get() = Words.of(Locale.getDefault().language)

/** Unfiled is ours to name, so it follows the language. Every other name is the user's own. */
internal val Cookbook.shownName: String get() = if (isUnfiled) words.unfiled else name
