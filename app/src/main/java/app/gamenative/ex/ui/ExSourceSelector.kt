package app.gamenative.ex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.gamenative.ex.ExIntegration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Persisted source is also used by the native install and update actions. */
@Composable
internal fun ExSourceSelector(appId: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hubcap by remember(appId) { mutableStateOf<Boolean?>(null) }
    var busy by remember(appId) { mutableStateOf(false) }
    var error by remember(appId) { mutableStateOf<String?>(null) }
    LaunchedEffect(appId) {
        try { hubcap = withContext(Dispatchers.IO) { ExIntegration.usesHubcap(context, appId) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Cannot read download source" }
    }
    fun select(enabled: Boolean) {
        scope.launch {
            busy = true
            error = null
            try {
                withContext(Dispatchers.IO) { ExIntegration.useHubcap(context, appId, enabled) }
                hubcap = enabled
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Cannot change download source" }
            finally { busy = false }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Download source")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = hubcap == true, onClick = { select(true) }, enabled = !busy && hubcap != null, label = { Text("Hubcap manifest") })
            FilterChip(selected = hubcap == false, onClick = { select(false) }, enabled = !busy && hubcap != null, label = { Text("Steam account") })
        }
        error?.let { Text(it) }
    }
}
