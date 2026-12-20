package app.cuisson.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.cuisson.data.Difference
import app.cuisson.data.TimelineEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsAndPhoto(
    tags: List<String>,
    hasOwnPhoto: Boolean,
    onTags: () -> Unit,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
) {
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tags.forEach { AssistChip(onClick = onTags, label = { Text(it) }) }
        TextButton(onClick = onTags, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text("Tags", style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = onPickPhoto, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(
                if (hasOwnPhoto) "Change photo" else "Your photo",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (hasOwnPhoto) {
            TextButton(onClick = onRemovePhoto, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("Remove photo", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Tags already used come first, so the same thing is not called Winter and winters. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagsDialog(
    current: List<String>,
    known: List<String>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosen by remember { mutableStateOf(current) }
    var written by rememberSaveable { mutableStateOf("") }
    fun has(tag: String) = chosen.any { it.equals(tag, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (known + current).distinctBy { it.lowercase() }.forEach { tag ->
                        FilterChip(
                            selected = has(tag),
                            onClick = {
                                chosen = if (has(tag)) chosen.filterNot { it.equals(tag, true) } else chosen + tag
                            },
                            label = { Text(tag) },
                        )
                    }
                }
                OutlinedTextField(
                    value = written,
                    onValueChange = { written = it },
                    label = { Text("New tags, separated by commas") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val new = written.split(',').map { it.trim() }.filter { it.isNotEmpty() && !has(it) }
                onSave((chosen + new).distinctBy { it.lowercase() })
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun ShareDialog(onPick: (ShareAs) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                ShareRow("As text", "For a message or an email") { onPick(ShareAs.TEXT) }
                ShareRow("Print or save as PDF", "One page, your photo if you took one") {
                    onPick(ShareAs.PRINT)
                }
                ShareRow("For another Cuisson", "A file their app opens") { onPick(ShareAs.FILE) }
                Spacer(Modifier.height(8.dp))
                Text(
                    "The author's photo and notes, and your own note, stay on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ShareRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Everything that has happened to a recipe, out of the way until it is asked for. */
@Composable
internal fun TimelineSection(
    events: List<TimelineEvent>,
    onCooked: (TimelineEvent.Cooked) -> Unit,
    onWalkBack: (String) -> Unit,
) {
    if (events.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    HorizontalDivider()
    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(vertical = 8.dp)) {
        Text(if (expanded) "Hide the timeline" else "Timeline · ${events.size}")
    }
    if (!expanded) return
    events.forEach { event ->
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (event is TimelineEvent.Cooked) {
                        Modifier.clickable(onClickLabel = "Rate or add a note") { onCooked(event) }
                    } else Modifier
                )
                .padding(vertical = 8.dp),
        ) {
            Text(
                dayOf(event.at),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (event) {
                is TimelineEvent.Added -> Text("Added", style = MaterialTheme.typography.bodyLarge)
                is TimelineEvent.Cooked -> {
                    Text(
                        "Cooked" + (event.rating?.let { " · $it out of 5" } ?: ""),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        event.note ?: "Rate it or add a note",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (event.note == null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
                is TimelineEvent.Changed -> {
                    Text("Changed", style = MaterialTheme.typography.bodyLarge)
                    event.what.take(SHOWN_DIFFERENCES).forEach { DifferenceRow(it) }
                    if (event.what.size > SHOWN_DIFFERENCES) {
                        Text(
                            "and ${event.what.size - SHOWN_DIFFERENCES} more",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(
                        onClick = { onWalkBack(event.id) },
                        contentPadding = PaddingValues(0.dp),
                    ) { Text("Go back to before this", style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}

private const val SHOWN_DIFFERENCES = 6

@Composable
private fun DifferenceRow(difference: Difference) {
    val label = when (difference.part) {
        Difference.Part.TITLE -> "Name: "
        Difference.Part.SERVINGS -> "Servings: "
        Difference.Part.TIME -> "Minutes: "
        Difference.Part.NOTE -> "Your note: "
        else -> ""
    }
    difference.before?.let {
        Text(
            label + it,
            style = MaterialTheme.typography.bodyMedium,
            textDecoration = TextDecoration.LineThrough,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
    }
    difference.after?.let { Text(label + it, style = MaterialTheme.typography.bodyMedium, maxLines = 3) }
}

@Composable
internal fun CookEntryDialog(
    entry: TimelineEvent.Cooked,
    onSave: (Int?, String?) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var rating by rememberSaveable { mutableStateOf(entry.rating) }
    var note by rememberSaveable { mutableStateOf(entry.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cooked ${dayOf(entry.at)}", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..5).forEach { value ->
                        FilterChip(
                            selected = rating == value,
                            // Tapping the rating it already has takes it off again.
                            onClick = { rating = value.takeIf { rating != value } },
                            label = { Text("$value") },
                        )
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("How did it go?") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onDelete, contentPadding = PaddingValues(0.dp)) {
                    Text("Remove from the timeline", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(rating, note) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun dayOf(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
