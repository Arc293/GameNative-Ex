package app.gamenative.ex.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ExTabs(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Catalog", "Registered", "Tools", "Settings", "Clean files").forEachIndexed { index, label ->
            FilterChip(selected = selected == index, onClick = { onSelect(index) }, label = { Text(label) })
        }
    }
}

/** Only the navigation row is fixed on short displays. Long messages cannot collapse the list. */
@Composable
internal fun CatalogLayout(
    onBack: () -> Unit,
    onTab: (Int) -> Unit,
    query: String,
    offset: Int,
    controls: @Composable ColumnScope.() -> Unit,
    results: LazyListScope.(compact: Boolean) -> Unit,
) {
    // Reset on submitted searches and page changes, not individual keystrokes.
    val list = key(query, offset) { rememberLazyListState() }
    val sidebar = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val landscape = maxWidth > maxHeight
        val compactHeader = landscape || maxHeight < 520.dp
        val split = landscape && maxWidth >= 440.dp
        val panelWidth = (maxWidth * 0.34f).coerceIn(196.dp, 312.dp)
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (landscape) 10.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 4.dp else 8.dp),
        ) {
            if (compactHeader) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ExTabs(0, onTab, Modifier.weight(1f))
                    TextButton(onClick = onBack) { Text("Back") }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("GameNative-Ex", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary)
                    TextButton(onClick = onBack) { Text("Back") }
                }
                ExTabs(0, onTab)
            }
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (split) {
                    Column(
                        Modifier.width(panelWidth).fillMaxHeight().verticalScroll(sidebar).padding(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        content = controls,
                    )
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    state = list,
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (split) 6.dp else 10.dp),
                ) {
                    if (!split) item(key = "controls") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp), content = controls)
                    }
                    results(split)
                }
            }
        }
    }
}
