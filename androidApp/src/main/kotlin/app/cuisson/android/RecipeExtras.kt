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
            Text(words.tags, style = MaterialTheme.typography.labelLarge)
        }
        TextButton(onClick = onPickPhoto, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(
                if (hasOwnPhoto) words.changePhoto else words.yourPhoto,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (hasOwnPhoto) {
            TextButton(onClick = onRemovePhoto, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(words.removePhoto, style = MaterialTheme.typography.labelLarge)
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
        title = { Text(words.tags, style = MaterialTheme.typography.headlineSmall) },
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
                    label = { Text(words.newTags) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val new = written.split(',').map { it.trim() }.filter { it.isNotEmpty() && !has(it) }
                onSave((chosen + new).distinctBy { it.lowercase() })
            }) { Text(words.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(words.cancel) } },
    )
}

@Composable
internal fun ShareDialog(onPick: (ShareAs) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(words.share, style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                ShareRow(words.asText, words.asTextDetail) { onPick(ShareAs.TEXT) }
                ShareRow(words.print, words.printDetail) {
                    onPick(ShareAs.PRINT)
                }
                ShareRow(words.forCuisson, words.forCuissonDetail) { onPick(ShareAs.FILE) }
                Spacer(Modifier.height(8.dp))
                Text(
                    words.staysHere,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(words.cancel) } },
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
        Text(if (expanded) words.hideTimeline else words.timeline(events.size))
    }
    if (!expanded) return
    events.forEach { event ->
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (event is TimelineEvent.Cooked) {
                        Modifier.clickable(onClickLabel = words.rateOrNote) { onCooked(event) }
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
                is TimelineEvent.Added -> Text(words.added, style = MaterialTheme.typography.bodyLarge)
                is TimelineEvent.Cooked -> {
                    Text(
                        words.cooked(event.rating),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        event.note ?: words.rateIt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (event.note == null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
                is TimelineEvent.Changed -> {
                    Text(words.changed, style = MaterialTheme.typography.bodyLarge)
                    event.what.take(SHOWN_DIFFERENCES).forEach { DifferenceRow(it) }
                    if (event.what.size > SHOWN_DIFFERENCES) {
                        Text(
                            words.andMore(event.what.size - SHOWN_DIFFERENCES),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(
                        onClick = { onWalkBack(event.id) },
                        contentPadding = PaddingValues(0.dp),
                    ) { Text(words.goBack, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}

private const val SHOWN_DIFFERENCES = 6

@Composable
private fun DifferenceRow(difference: Difference) {
    fun say(text: String) = when (difference.part) {
        Difference.Part.TITLE -> words.changedName(text)
        Difference.Part.SERVINGS -> words.changedServings(text)
        Difference.Part.TIME -> words.changedMinutes(text)
        Difference.Part.NOTE -> words.changedNote(text)
        else -> text
    }
    difference.before?.let {
        Text(
            say(it),
            style = MaterialTheme.typography.bodyMedium,
            textDecoration = TextDecoration.LineThrough,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
        )
    }
    difference.after?.let { Text(say(it), style = MaterialTheme.typography.bodyMedium, maxLines = 3) }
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
        title = { Text(words.cookedOn(dayOf(entry.at)), style = MaterialTheme.typography.headlineSmall) },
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
                    label = { Text(words.howDidItGo) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onDelete, contentPadding = PaddingValues(0.dp)) {
                    Text(words.removeFromTimeline, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(rating, note) }) { Text(words.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(words.cancel) } },
    )
}

private fun dayOf(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
