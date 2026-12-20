package app.gamenative.ex.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.ex.hubcap.HubcapRepository
import app.gamenative.ex.hubcap.normalizeTokenInput
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val HUBCAP_HOME_URL = "https://hubcapmanifest.com/"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HubcapTokenUpdateDialog(
    reason: String? = null,
    onDismiss: () -> Unit,
    onTokenUpdated: () -> Unit,
) {
    val context = LocalContext.current
    val hubcap = remember(context) { HubcapRepository.get(context) }
    val scope = rememberCoroutineScope()

    var tokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun pasteClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = try {
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        } catch (_: SecurityException) {
            error = "Clipboard unavailable. Enter your Hubcap key manually."
            return
        }
        if (clip.isNullOrBlank()) {
            error = "Clipboard is empty"
        } else {
            tokenInput = normalizeTokenInput(clip)
            error = null
        }
    }

    fun validateAndSave() {
        if (busy) return
        busy = true
        scope.launch {
            error = null
            try {
                hubcap.updateAndVerifyApiKey(tokenInput)
                onTokenUpdated()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                error = e.message ?: "Could not verify Hubcap API token"
            } finally {
                busy = false
            }
        }
    }

    fun openCustomTab() {
        runCatching {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(context, Uri.parse(HUBCAP_HOME_URL))
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HUBCAP_HOME_URL)))
            }.onFailure {
                error = "No browser app found"
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 620.dp),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Connect to Hubcap", style = MaterialTheme.typography.headlineSmall)
                reason?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text(
                    "Sign in to Hubcap via Discord in your browser. Copy your API key, return here, then tap Paste and Verify & Save. Keys normally expire after 7 days.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it; error = null },
                    label = { Text("Hubcap API key") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = ::openCustomTab, enabled = !busy) {
                        Text("Sign in via Discord")
                    }
                    OutlinedButton(onClick = ::pasteClipboard, enabled = !busy) {
                        Text("Paste")
                    }
                    TextButton(onClick = { showToken = !showToken }, enabled = !busy) {
                        Text(if (showToken) "Hide" else "Show")
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, enabled = !busy) {
                        Text("Later")
                    }
                    Button(
                        onClick = ::validateAndSave,
                        enabled = !busy && tokenInput.isNotBlank(),
                    ) {
                        Text("Verify & Save")
                    }
                }
            }
        }
    }
}
