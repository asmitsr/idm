package ai.antigem.ui.accountshub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * QR code for the LAN share link (HubLanShare.url), drawn with ZXing core.
 *
 * REQUIRED dependency (add together with this file, or the build breaks —
 * there is no reflection fallback; the text link + one-time code in
 * HubLanSyncSection remain the no-QR fallback for the user):
 *
 *   implementation("com.google.zxing:core:3.6.0")   // Apache-2.0, F-Droid-safe
 *
 * Black modules on a white quiet zone in both themes: scanner contrast
 * matters more than theme matching here.
 */
@Composable
fun HubQr(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    contentDescription: String = "QR code for the LAN share link"
) {
    val matrix = remember(content) {
        runCatching {
            QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                0, 0, // 0 = smallest matrix that fits; we scale when drawing
                mapOf(
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                    EncodeHintType.MARGIN to 2,
                    EncodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
        }.getOrNull()
    }
    // Encoding can only fail on absurdly long content; the caller still shows
    // the text link + code, so rendering nothing here is the honest fallback.
    if (matrix == null) return

    Box(
        modifier
            .size(size)
            .background(Color.White)
            .padding(8.dp)
            .semantics { this.contentDescription = contentDescription }
    ) {
        Canvas(Modifier.size(size - 16.dp)) {
            val cellW = this.size.width / matrix.width
            val cellH = this.size.height / matrix.height
            val path = Path()
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (matrix[x, y]) {
                        path.addRect(
                            androidx.compose.ui.geometry.Rect(
                                Offset(x * cellW, y * cellH),
                                // +0.5px overlap avoids hairline gaps between modules
                                Size(cellW + 0.5f, cellH + 0.5f)
                            )
                        )
                    }
                }
            }
            drawPath(path, Color.Black)
        }
    }
}
