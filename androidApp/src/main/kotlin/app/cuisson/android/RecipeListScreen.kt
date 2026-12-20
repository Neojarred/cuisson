package app.cuisson.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cuisson.data.LibraryOrder
import app.cuisson.data.SearchMeaning
import app.cuisson.data.SearchHit
import app.cuisson.data.SearchResult
import app.cuisson.domain.Recipe
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
fun RecipeListScreen(
    recipes: List<Recipe>,
    query: String,
    onQueryChange: (String) -> Unit,
    total: Int,
    onOpen: (Recipe) -> Unit,
    onImport: () -> Unit,
    title: String = words.recipes,
    showSearch: Boolean = true,
    importLabel: String = words.import,
    onExport: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    result: SearchResult? = null,
    order: LibraryOrder = LibraryOrder.RECENT,
    onOrder: (LibraryOrder) -> Unit = {},
    tags: List<String> = emptyList(),
    chosenTags: Set<String> = emptySet(),
    onToggleTag: (String) -> Unit = {},
    readOnly: Boolean = false,
) {
    val hits = result?.hits.orEmpty().associateBy { it.recipe.id }
    val narrowed = query.isNotBlank() || chosenTags.isNotEmpty()

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .safeDrawingPadding()
                .padding(horizontal = 22.dp)
        ) {
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Button(
                    onClick = onImport,
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 18.dp,
                        vertical = 10.dp,
                    ),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Text(importLabel, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (showSearch) {
                Spacer(Modifier.height(14.dp))
                SearchField(query, onQueryChange)
                if (total > 1) {
                    OrderAndTags(order, onOrder, tags, chosenTags, onToggleTag, searching = query.isNotBlank())
                }
                result?.meaning?.let { meaningOf(it) }?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        total == 0 -> ""
                        narrowed -> words.shownOf(recipes.size, total)
                        else -> words.savedCount(total)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                // The whole library out to one file and back, beside the count it protects.
                // Restore stays available on an empty library, which is exactly when a new
                // phone needs it.
                onExport?.takeIf { total > 0 }?.let {
                    TextButton(onClick = it) {
                        Text(words.export, style = MaterialTheme.typography.labelMedium)
                    }
                }
                onRestore?.let {
                    TextButton(onClick = it) {
                        Text(words.restore, style = MaterialTheme.typography.labelMedium)
                    }
                }
                onSettings?.let {
                    TextButton(onClick = it) {
                        Text(words.settings, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (readOnly) {
                val writing = LocalWriting.current
                Text(
                    words.readOnly,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.clickable { writing {} }.padding(vertical = 8.dp),
                )
            }
            Spacer(Modifier.height(12.dp))

            if (recipes.isEmpty() && narrowed) {
                Text(
                    text = words.nothingMatches,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (recipes.isEmpty()) {
                EmptyLibrary()
            } else {
                LazyColumn {
                    items(recipes) { recipe ->
                        RecipeRow(recipe, uses(hits[recipe.id], result), onClick = { onOpen(recipe) })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

/**
 * Searches names, ingredients and the author's notes at once, because what a person
 * remembers about a recipe is as often "the one with miso" as its title.
 */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = {
            Text(words.searchHint, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        trailingIcon = if (query.isBlank()) null else {
            {
                TextButton(onClick = { onQueryChange("") }) {
                    Text(words.clear, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The order the library is in, and the tags to narrow it by. One row that scrolls. */
@Composable
private fun OrderAndTags(
    order: LibraryOrder,
    onOrder: (LibraryOrder) -> Unit,
    tags: List<String>,
    chosen: Set<String>,
    onToggle: (String) -> Unit,
    searching: Boolean,
) {
    var choosing by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A search has its own order, best match first.
        if (!searching) {
            Box {
                AssistChip(onClick = { choosing = true }, label = { Text(nameOf(order)) })
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    LibraryOrder.entries.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(nameOf(entry)) },
                            onClick = { choosing = false; onOrder(entry) },
                        )
                    }
                }
            }
        }
        tags.forEach { tag ->
            FilterChip(selected = tag in chosen, onClick = { onToggle(tag) }, label = { Text(tag) })
        }
    }
}

private fun nameOf(order: LibraryOrder): String = when (order) {
    LibraryOrder.RECENT -> words.newestFirst
    LibraryOrder.TITLE -> words.aToZ
    LibraryOrder.QUICKEST -> words.quickestFirst
    LibraryOrder.LAST_COOKED -> words.lastCooked
}

/** Says back what a search was taken to mean, whenever it meant more than its words. */
private fun meaningOf(meaning: SearchMeaning): String? = listOfNotNull(
    meaning.have.takeIf { it.isNotEmpty() }?.let { words.usingMostOf(it.joinToString(", ")) },
    meaning.maxMinutes?.let { words.orLess(it) },
    words.neverCooked.takeIf { meaning.neverCooked },
    meaning.without.takeIf { it.isNotEmpty() }?.let { words.without(it.joinToString(", ")) },
).joinToString(" · ").takeIf { it.isNotEmpty() }

/** For a list of what there is: how much of it a recipe uses, and what it still needs. */
private fun uses(hit: SearchHit?, result: SearchResult?): String? {
    val asked = result?.meaning?.have?.size ?: return null
    val matched = hit?.matched ?: return null
    val missing = hit.missing
    val besides = if (missing.isEmpty()) words.needsNothingElse
    else words.alsoNeeds(missing.take(MISSING_SHOWN), (missing.size - MISSING_SHOWN).coerceAtLeast(0))
    return words.uses(matched, asked) + "\n" + besides
}

private const val MISSING_SHOWN = 3

@Composable
private fun EmptyLibrary() {
    Column {
        Text(words.nothingYet, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(10.dp))
        Text(
            text = words.nothingYetHelp,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RecipeRow(recipe: Recipe, uses: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = recipe.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = uses ?: summaryOf(recipe),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (recipe.extraction.needsReview) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = words.needsReview.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        // A wall of text is what the apps he rejected look like. The picture is the
        // fastest way to recognise a recipe you have cooked before.
        val cover = recipe.coverPath
        if (cover != null) {
            LocalImage(cover, modifier = Modifier.size(64.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

private fun summaryOf(recipe: Recipe): String {
    val parts = mutableListOf<String>()
    recipe.timings.totalMinutes?.let { parts += words.minutes(it) }
    parts += words.ingredientCount(recipe.ingredients.size)
    recipe.source.url?.let { url ->
        parts += url.removePrefix("https://").removePrefix("http://")
            .substringBefore('/')
            .removePrefix("www.")
    }
    return parts.joinToString("  ·  ")
}
