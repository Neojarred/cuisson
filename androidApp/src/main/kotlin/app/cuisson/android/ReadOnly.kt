package app.cuisson.android

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Does something that changes the library, or explains why it cannot.
 *
 * Asked at the tap that starts a change, so nobody types the name of a cookbook and then
 * learns that it will not be kept.
 */
internal val LocalWriting = staticCompositionLocalOf<(() -> Unit) -> Unit> { { it() } }

@Composable
internal fun ReadOnlyNotice(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(words.readOnly, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(words.readOnlyHelp) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(words.close) } },
    )
}
