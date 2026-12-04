package me.zerot2.talaria.ui.management

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R

/** Pairing material stays on the device. The enclosing pairing result secures the window. */
@Composable
internal fun PairingQr(value: String) {
    val image by produceState<Bitmap?>(null, value) {
        this.value = withContext(Dispatchers.Default) {
            val matrix = try { QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 480, 480) }
                catch (_: com.google.zxing.WriterException) { return@withContext null }
            val pixels = IntArray(matrix.width * matrix.height) { i ->
                if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
            Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        }
    }
    image?.let { Image(it.asImageBitmap(), stringResource(R.string.native_pairing_qr), Modifier.fillMaxWidth().aspectRatio(1f)) }
        ?: Text(stringResource(R.string.native_pairing_qr))
}
