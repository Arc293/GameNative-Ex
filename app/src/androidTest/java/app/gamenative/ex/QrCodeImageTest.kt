package app.gamenative.ex

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.gamenative.ui.screen.login.QrCodeImage
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class QrCodeImageTest {
    @get:Rule val compose = createComposeRule()
    private val payload = "https://s.team/q/1/1234567890123456789"

    @Test fun darkThemeQrScansWithoutColorInversion() = assertReadable(dark = true)
    @Test fun lightThemeQrScansWithoutColorInversion() = assertReadable(dark = false)

    private fun assertReadable(dark: Boolean) {
        compose.setContent {
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                QrCodeImage(Modifier.testTag("qr"), payload, 200.dp)
            }
        }
        // Wait until the bitmap replaces the asynchronous loading indicator.
        compose.waitUntil(10_000) { decode(false) != null || decode(true) != null }
        assertEquals("A normal scanner must read the QR in either theme", payload, decode(false))
        val bitmap = compose.onNodeWithTag("qr").captureToImage().asAndroidBitmap()
        assertEquals("Quiet zone stays white", android.graphics.Color.WHITE, bitmap.getPixel(0, 0))
    }

    private fun decode(inverted: Boolean): String? = runCatching {
        val bitmap = compose.onNodeWithTag("qr").captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(if (inverted) source.invert() else source))).text
    }.getOrNull()
}
