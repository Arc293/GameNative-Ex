package app.gamenative.ex.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.gamenative.ex.hubcap.DAY_MS
import app.gamenative.ex.hubcap.TokenStatus
import app.gamenative.ex.hubcap.at
import kotlinx.coroutines.delay

@Composable
internal fun HubcapConnection(token: TokenStatus, busy: Boolean, onUpdated: () -> Unit) {
    // Recompute locally, without polling Hubcap or consuming requests.
    val now by produceState(System.currentTimeMillis(), token) {
        value = System.currentTimeMillis()
        while (token is TokenStatus.Active && token.deadline > value) {
            delay(minOf(60_000L, token.deadline - value))
            value = System.currentTimeMillis()
        }
    }
    val status = token.at(now)
    val expired = status as? TokenStatus.Expired
    var dismissed by rememberSaveable(expired != null) { mutableStateOf(false) }
    var show by rememberSaveable { mutableStateOf(false) }
    val soon = status is TokenStatus.Active && status.deadline - now <= DAY_MS
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when (status) {
                TokenStatus.Checking -> "Checking Hubcap connection…"
                TokenStatus.Missing -> "Hubcap · No API key saved"
                is TokenStatus.Active -> status.remaining(now)
                is TokenStatus.Expired -> status.reason
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = when {
                expired != null -> MaterialTheme.colorScheme.error
                soon -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        TextButton(onClick = { show = true }, enabled = !busy && status != TokenStatus.Checking) {
            Text(when {
                status == TokenStatus.Missing -> "Set up Hubcap"
                expired != null || soon -> "Renew via Discord"
                else -> "Update key"
            })
        }
    }
    LaunchedEffect(expired, busy) {
        if (expired != null && !dismissed && !busy) show = true
    }
    if (show) {
        HubcapTokenUpdateDialog(
            reason = expired?.reason,
            onDismiss = { dismissed = true; show = false },
            onTokenUpdated = {
                dismissed = false
                show = false
                onUpdated()
            },
        )
    }
}
