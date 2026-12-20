package app.cuisson.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.cuisson.data.SyncProblem
import java.text.DateFormat
import java.util.Date

@Composable
internal fun SyncScreen(
    status: SyncStatus,
    mayReachHome: Boolean,
    readOnly: Boolean,
    onConnect: (address: String, user: String, password: String) -> Unit,
    onSync: () -> Unit,
    onTrust: () -> Unit,
    onDistrust: () -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var address by rememberSaveable(status.address) { mutableStateOf(readable(status.address.orEmpty())) }
    var user by rememberSaveable(status.address) { mutableStateOf(status.user) }
    // Not saveable. A password does not belong in what Android writes down to rebuild a screen.
    var password by remember { mutableStateOf("") }
    // An address or a password that stopped working is put right in the same three fields.
    val form = status.address == null || status.settingUp || status.problem in NEEDS_FORM

    status.certificate?.let { certificate ->
        AlertDialog(
            onDismissRequest = onDistrust,
            title = { Text(words.isThisYourNas, style = MaterialTheme.typography.headlineSmall) },
            text = {
                Text(
                    if (status.changed) words.certificateChanged(certificate) else words.certificateUnknown(certificate),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = onTrust) { Text(words.trustIt) }
            },
            dismissButton = { TextButton(onClick = onDistrust) { Text(words.cancel) } },
        )
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
                Text(words.back, style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(10.dp))
            Text(words.sync, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(8.dp))
            Quiet(words.syncHelp)
            Spacer(Modifier.height(20.dp))

            if (status.address != null) {
                Text(words.syncedWith(readable(status.address)), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(4.dp))
                Quiet(
                    when {
                        status.running -> words.syncing
                        status.last == null -> words.neverSynced
                        else -> words.lastSynced(
                            DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(status.last))
                        )
                    }
                )
                if (status.copies > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(words.keptBoth(status.copies), style = MaterialTheme.typography.bodyMedium)
                }
                if (status.tooLarge > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(words.picturesTooLarge(status.tooLarge), style = MaterialTheme.typography.bodyMedium)
                }
                if (readOnly) {
                    Spacer(Modifier.height(8.dp))
                    Quiet(words.syncSendsOnly)
                }
            }

            status.problem?.takeIf { !status.running }?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    sentence(it, mayReachHome),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (form) {
                Spacer(Modifier.height(16.dp))
                Field(words.nasAddress, address, KeyboardType.Uri) { address = it }
                Spacer(Modifier.height(4.dp))
                Quiet(words.nasAddressHelp)
                if (address.trim().startsWith("http://", ignoreCase = true)) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        words.passwordInTheOpen,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Field(words.nasUser, user, KeyboardType.Text) { user = it }
                Spacer(Modifier.height(12.dp))
                Field(words.nasPassword, password, KeyboardType.Password) { password = it }
                Spacer(Modifier.height(16.dp))
                if (!mayReachHome) {
                    Quiet(words.networkWillBeAsked)
                    Spacer(Modifier.height(8.dp))
                }
                Button(
                    onClick = { onConnect(address, user, password) },
                    enabled = address.isNotBlank() && !status.running,
                ) { Text(if (status.running) words.connecting else words.connect) }
            } else {
                Spacer(Modifier.height(16.dp))
                Button(onClick = onSync, enabled = !status.running) {
                    Text(if (status.running) words.syncing else words.syncNow)
                }
            }

            if (status.address != null) {
                Spacer(Modifier.height(28.dp))
                TextButton(onClick = onStop, contentPadding = PaddingValues(0.dp)) {
                    Text(words.stopSyncing, style = MaterialTheme.typography.labelLarge)
                }
                Quiet(words.stopSyncingHelp)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** The address as somebody would type it. It is kept encoded, because that is how it is sent. */
internal fun readable(address: String): String =
    runCatching { java.net.URLDecoder.decode(address.replace("+", "%2B"), "UTF-8") }.getOrDefault(address)

private val NEEDS_FORM = setOf(
    SyncProblem.BAD_ADDRESS, SyncProblem.REFUSED, SyncProblem.NOT_ALLOWED, SyncProblem.NO_SUCH_FOLDER,
    SyncProblem.NOT_WEBDAV, SyncProblem.MOVED, SyncProblem.EXPOSED, SyncProblem.NO_HTTPS,
)

/** Also what Settings says under Sync when the last exchange did not work. */
internal fun sentence(problem: SyncProblem, mayReachHome: Boolean): String = when (problem) {
    SyncProblem.BAD_ADDRESS -> words.notAnAddress
    SyncProblem.REFUSED -> words.nasRefused
    SyncProblem.NOT_ALLOWED -> words.nasNotAllowed
    SyncProblem.NO_SUCH_FOLDER -> words.nasNoFolder
    SyncProblem.NOT_WEBDAV -> words.nasNotWebDav
    SyncProblem.FULL -> words.nasFull
    SyncProblem.TOO_LARGE -> words.nasTooLarge
    SyncProblem.NO_HTTPS -> words.nasNoHttps
    SyncProblem.BUSY -> words.nasBusy
    SyncProblem.MOVED -> words.nasMoved
    SyncProblem.EXPOSED -> words.nasExposed
    SyncProblem.UNTRUSTED -> words.nasUntrusted
    // Android makes a missing permission look the same as a NAS that is off.
    SyncProblem.UNREACHABLE -> if (mayReachHome) words.nasUnreachable else words.nasNetworkNotAllowed
    SyncProblem.DAMAGED -> words.nasDamaged
    SyncProblem.ANOTHER_FOLDER -> words.nasAnotherFolder
    SyncProblem.NEWER -> words.nasNewer
    SyncProblem.OTHER -> words.syncFailed
}

@Composable
private fun Quiet(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun Field(label: String, value: String, keyboard: KeyboardType, onChange: (String) -> Unit) =
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (keyboard == KeyboardType.Password) PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = keyboard,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
