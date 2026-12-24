package app.cuisson.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import app.cuisson.domain.DraftRecipe
import app.cuisson.domain.ExtractionTier
import app.cuisson.domain.ExtractionWarning
import app.cuisson.domain.RecipeId

@Composable
fun ImportScreen(
    state: ImportState,
    onUrlChanged: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onSave: (DraftRecipe) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onTypeInstead: () -> Unit = {},
    onOpenSaved: (RecipeId) -> Unit = {},
    onImportAnyway: (ImportState.AlreadyHave) -> Unit = {},
    onTypedChanged: (String, String) -> Unit = { _, _ -> },
    onParseTyped: (String, String) -> Unit = { _, _ -> },
    onOpenFile: () -> Unit = {},
    onChoose: (ImportState.Found) -> Unit = {},
    onSaveFound: (ImportState.Found) -> Unit = {},
    onPhotograph: () -> Unit = {},
    onChoosePages: () -> Unit = {},
    onPagesChanged: (List<String>) -> Unit = {},
    onReadPages: () -> Unit = {},
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding()) {
        when (state) {
            is ImportState.AskingForUrl ->
                AskForUrl(
                    state.input, onUrlChanged, onSubmit, onCancel, onTypeInstead, onOpenFile, onPhotograph, onChoosePages,
                )
            is ImportState.Saving, is ImportState.Done -> Working(words.savingPages)
            is ImportState.Pages -> if (state.reading) Working(words.readingPages) else PagesToRead(
                pages = state.paths,
                adding = state.adding,
                problem = state.problem,
                onChanged = onPagesChanged,
                onPhotograph = onPhotograph,
                onChoose = onChoosePages,
                onRead = onReadPages,
                onCancel = onCancel,
            )
            is ImportState.TypingText -> TypeRecipe(
                title = state.title,
                body = state.body,
                onChanged = onTypedChanged,
                onDone = onParseTyped,
                onCancel = onCancel,
            )
            is ImportState.Working -> Working(state.url)
            is ImportState.Reviewing -> Review(state, onSave, onCancel)
            is ImportState.ReadingFile -> Working(words.readingFile)
            is ImportState.Found -> Found(state, onChoose, onSaveFound, onCancel)
            is ImportState.Refused -> Message(
                heading = words.refused,
                body = words.refusedHelp(state.status),
                onCancel = onCancel,
            )
            is ImportState.ReadOnly -> Message(
                heading = words.readOnly,
                body = words.readOnlyHelp,
                onCancel = onCancel,
            )
            is ImportState.NoNetworkPermission -> Message(
                heading = words.noNetwork,
                body = words.noNetworkHelp,
                onCancel = onCancel,
                action = words.openSettings to onOpenSettings,
            )
            is ImportState.AlreadyHave -> AlreadyHave(
                state = state,
                onOpen = { onOpenSaved(state.existing.id) },
                onImportAnyway = { onImportAnyway(state) },
                onCancel = onCancel,
            )
            is ImportState.Broke -> Message(
                heading = words.didNotWork,
                body = state.reason,
                onCancel = onCancel,
            )
        }
        }
    }
}

@Composable
private fun AskForUrl(
    input: String,
    onChanged: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    onTypeInstead: () -> Unit,
    onOpenFile: () -> Unit,
    onPhotograph: () -> Unit,
    onChoosePages: () -> Unit,
) {
    Column(modifier = Modifier.padding(20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text(words.importRecipe, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = input,
            onValueChange = onChanged,
            label = { Text(words.recipeAddress) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSubmit(input) }, enabled = input.isNotBlank()) {
                Text(words.import)
            }
            TextButton(onClick = onCancel) { Text(words.cancel) }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onPhotograph, contentPadding = PaddingValues(0.dp)) {
            Text(words.photographPage)
        }
        TextButton(onClick = onChoosePages, contentPadding = PaddingValues(0.dp)) {
            Text(words.choosePages)
        }
        TextButton(onClick = onTypeInstead, contentPadding = PaddingValues(0.dp)) {
            Text(words.pasteInstead)
        }
        TextButton(onClick = onOpenFile, contentPadding = PaddingValues(0.dp)) {
            Text(words.openFile)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = words.shareHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * For a recipe with no page behind it: dictated by a relative, copied out of a message,
 * or read off a card.
 *
 * One title and one block of text, because asking someone to sort their own ingredients
 * from their own method before the app will accept it is exactly the data entry that
 * makes people stop using these apps. Cuisson works out the split and the Review is where
 * it gets corrected.
 */
@Composable
private fun TypeRecipe(
    title: String,
    body: String,
    onChanged: (String, String) -> Unit,
    onDone: (String, String) -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text(words.typeOrPaste, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = title,
            onValueChange = { onChanged(it, body) },
            label = { Text(words.title) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = body,
            onValueChange = { onChanged(title, it) },
            label = { Text(words.ingredientsAndMethod) },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = words.pasteHelp,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onDone(title, body) }, enabled = body.isNotBlank()) {
                Text(words.next)
            }
            TextButton(onClick = onCancel) { Text(words.cancel) }
        }
    }
}

@Composable
private fun Working(url: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(url.take(60), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Message(
    heading: String,
    body: String,
    onCancel: () -> Unit,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(modifier = Modifier.padding(20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text(heading, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            action?.let { (label, onClick) ->
                Button(onClick = onClick) { Text(label) }
            }
            TextButton(onClick = onCancel) { Text(words.close) }
        }
    }
}

/**
 * Offered when this address has been imported before.
 *
 * The recipe already saved comes first, because importing the same page twice is nearly
 * always a slip. Saving a second copy is still one tap away, since publishers do change
 * their recipes and two versions of one page can both be worth keeping.
 */
@Composable
private fun AlreadyHave(
    state: ImportState.AlreadyHave,
    onOpen: () -> Unit,
    onImportAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.padding(20.dp)) {
        Spacer(Modifier.height(16.dp))
        Text(words.alreadyHave, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            text = state.existing.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = words.alreadyHaveHelp,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpen) { Text(words.openIt) }
            TextButton(onClick = onImportAnyway) { Text(words.saveSecond) }
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onCancel, contentPadding = PaddingValues(0.dp)) { Text(words.cancel) }
    }
}

/**
 * The Review. Always shown, and dismissible in one tap when the extraction was clean.
 *
 * What it must never do is present an uncertain result as a finished one, so anything the
 * extractor could not make sense of is stated here before the user commits to it.
 */
@Composable
private fun Review(
    state: ImportState.Reviewing,
    onSave: (DraftRecipe) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onTypeInstead: () -> Unit = {},
    onOpenSaved: (RecipeId) -> Unit = {},
    onImportAnyway: (ImportState.AlreadyHave) -> Unit = {},
    onTypedChanged: (String, String) -> Unit = { _, _ -> },
    onParseTyped: (String, String) -> Unit = { _, _ -> },
) {
    val draft = state.draft
    var seeingPages by rememberSaveable { mutableStateOf(false) }
    if (seeingPages) PagePhotosDialog(state.pages) { seeingPages = false }
    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(modifier = Modifier.weight(1f).padding(horizontal = 20.dp)) {
            item {
                Spacer(Modifier.height(16.dp))
                state.imagePath?.let {
                    LocalImage(it, Modifier.fillMaxWidth().height(170.dp))
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    text = draft.title.ifBlank { words.untitled },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = describe(draft),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (draft.warnings.isNotEmpty() || !state.clean) {
                    Spacer(Modifier.height(12.dp))
                    Warnings(draft)
                }
                if (state.pages.isNotEmpty()) {
                    TextButton(onClick = { seeingPages = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(words.seePages(state.pages.size))
                    }
                }
                Spacer(Modifier.height(20.dp))
                Heading(words.ingredients)
            }
            itemsIndexed(draft.ingredientLines) { index, line ->
                val previous = draft.ingredientLines.getOrNull(index - 1)?.group
                val group = line.group
                if (group != null && group != previous) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = group,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                if (line.unsure) CheckThis()
                Text(line.text, modifier = Modifier.padding(vertical = 4.dp))
            }
            item {
                Spacer(Modifier.height(20.dp))
                Heading(words.method)
            }
            itemsIndexed(draft.steps) { index, step ->
                Row(modifier = Modifier.padding(vertical = 6.dp)) {
                    Text(
                        text = "${index + 1}",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                    Column {
                        // Only where it changes. Ricardo labels every step "Meat Sauce",
                        // and repeating that above all eleven of them is noise.
                        val section = step.sectionLabel
                        if (section != null && section != draft.steps.getOrNull(index - 1)?.sectionLabel) {
                            Text(
                                text = section,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (step.unsure) CheckThis()
                        Text(step.text)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }

        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { onSave(draft) }) { Text(words.save) }
            TextButton(onClick = onCancel) { Text(words.discard) }
        }
    }
}

/**
 * The Review for a whole file. Everything new is ticked, everything already in the library is
 * not, and a recipe that came out incomplete says so beside its name.
 */
@Composable
private fun Found(
    state: ImportState.Found,
    onChoose: (ImportState.Found) -> Unit,
    onSave: (ImportState.Found) -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            val count = state.items.size
            Text(
                text = words.recipesInFile(count),
                style = MaterialTheme.typography.headlineSmall,
            )
            if (count > 1) {
                val all = state.items.map { it.recipe.id }.toSet()
                TextButton(
                    onClick = { onChoose(state.copy(chosen = if (state.chosen == all) emptySet() else all)) },
                    contentPadding = PaddingValues(0.dp),
                ) { Text(if (state.chosen == all) words.chooseNone else words.chooseAll) }
            }
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(state.items, key = { _, it -> it.recipe.id.value }) { _, item ->
                val recipe = item.recipe
                val chosen = recipe.id in state.chosen
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = chosen, role = Role.Checkbox) {
                            onChoose(
                                state.copy(
                                    chosen = if (it) state.chosen + recipe.id else state.chosen - recipe.id
                                )
                            )
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Checkbox(checked = chosen, onCheckedChange = null)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(recipe.title)
                        Text(
                            text = when {
                                recipe.id in state.already -> words.alreadyHere
                                recipe.ingredients.isEmpty() -> words.noIngredientsFound
                                recipe.steps.isEmpty() -> words.noMethodFound
                                else -> words.ingredientsAndSteps(recipe.ingredients.size, recipe.steps.size)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { onSave(state) }, enabled = state.chosen.isNotEmpty()) {
                Text(if (state.items.size == 1) words.save else words.saveCount(state.chosen.size))
            }
            TextButton(onClick = onCancel) { Text(words.discard) }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    HorizontalDivider()
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun CheckThis() {
    Text(words.checkThis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Warnings(draft: DraftRecipe) {
    Column {
        val unsure = draft.ingredientLines.count { it.unsure } + draft.steps.count { it.unsure }
        if (unsure > 0) {
            Text(
                text = words.hardToRead(unsure),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (draft.tier == ExtractionTier.PAGE_TEXT) {
            Text(
                text = words.pageTextOnly,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        draft.warnings.forEach { warning ->
            explain(warning)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun explain(warning: ExtractionWarning): String? = when (warning) {
    ExtractionWarning.NO_INGREDIENTS -> words.noIngredientsFound
    ExtractionWarning.NO_STEPS -> words.noMethodFound
    ExtractionWarning.PAGE_HARD_TO_READ -> words.poorPhoto
    ExtractionWarning.NO_TITLE -> words.noTitleFound
    ExtractionWarning.REFERENCES_UNCAPTURED_NOTES ->
        words.missingNotes
    ExtractionWarning.STEPS_CONTAINED_MARKUP -> null
    ExtractionWarning.SERVINGS_NOT_UNDERSTOOD -> words.servingsUnread
    ExtractionWarning.DURATION_NOT_UNDERSTOOD -> words.timingsUnread
}

private fun describe(draft: DraftRecipe): String {
    val parts = mutableListOf<String>()
    // "8 personnes" says what it is. A bare "4" does not, so it gets a noun.
    draft.servingsText?.let { parts += if (it.all(Char::isDigit)) words.servings(it) else it }
    draft.totalMinutes?.let { parts += words.minutes(it) }
    parts += words.ingredientCount(draft.ingredientLines.size)
    parts += when (draft.tier) {
        ExtractionTier.STRUCTURED -> words.fromSiteData
        ExtractionTier.SITE_RULE -> words.fromPage
        ExtractionTier.MODEL -> words.fromModel
        ExtractionTier.PAGE_TEXT -> words.fromPageText
        ExtractionTier.CAPTION -> words.fromCaption
        ExtractionTier.PHOTO -> words.fromPhoto
        ExtractionTier.HAND_WRITTEN -> words.typedIn
    }
    return parts.joinToString(" · ")
}
