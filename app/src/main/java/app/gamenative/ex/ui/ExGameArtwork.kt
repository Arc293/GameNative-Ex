package app.gamenative.ex.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.gamenative.data.SteamApp
import com.skydoves.landscapist.ImageOptions
import com.skydoves.landscapist.coil.CoilImage

/** Decorative Steam artwork; the adjacent game title supplies its accessible label. */
@Composable
internal fun ExGameArtwork(appId: Int, modifier: Modifier = Modifier) {
    val headerUrl = remember(appId) { SteamApp(id = appId).headerUrl }
    Box(
        modifier = modifier
            .aspectRatio(460f / 215f)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        // Keep the same placeholder behind loading, missing, and unavailable artwork.
        ArtworkPlaceholder()
        CoilImage(
            imageModel = { headerUrl },
            modifier = Modifier.fillMaxSize(),
            imageOptions = ImageOptions(
                contentScale = ContentScale.Crop,
                contentDescription = null,
            ),
            loading = { ArtworkPlaceholder() },
            failure = { ArtworkPlaceholder() },
        )
    }
}

@Composable
private fun ArtworkPlaceholder() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = Icons.Rounded.SportsEsports,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
    }
}
