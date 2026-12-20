package app.cuisson.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.cuisson.text.MeasureSystem

@Composable
fun SettingsScreen(
    measures: MeasureSystem,
    onMeasures: (MeasureSystem) -> Unit,
    syncLine: String?,
    onSync: () -> Unit,
    onTextFiles: () -> Unit,
    trialDaysLeft: Int?,
    version: String,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
                Text(words.back, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            Text(words.settings, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(24.dp))
            Text(words.measures, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                words.measuresHelp,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Choice(words.metric, words.metricDetail, measures == MeasureSystem.METRIC) {
                onMeasures(MeasureSystem.METRIC)
            }
            Choice(words.imperial, words.imperialDetail, measures == MeasureSystem.IMPERIAL) {
                onMeasures(MeasureSystem.IMPERIAL)
            }
            Choice(words.asWritten, words.asWrittenDetail, measures == MeasureSystem.AS_WRITTEN) {
                onMeasures(MeasureSystem.AS_WRITTEN)
            }
            Spacer(Modifier.height(28.dp))
            Text(words.sync, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                syncLine ?: words.syncHelp,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onSync, contentPadding = PaddingValues(0.dp)) {
                Text(if (syncLine == null) words.setUpSync else words.syncDetails, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(28.dp))
            Text(words.textFiles, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                words.textFilesHelp,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onTextFiles, contentPadding = PaddingValues(0.dp)) {
                Text(words.saveTextFiles, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(28.dp))
            trialDaysLeft?.let {
                Text(words.trialLeft(it), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                words.about(version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun Choice(title: String, detail: String, chosen: Boolean, onChoose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = chosen, onClick = null)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
