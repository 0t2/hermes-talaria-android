package me.zerot2.talaria.ui.files

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.ui.theme.Spacing

private const val MAX_PDF_WIDTH = 1600
private const val MAX_PDF_HEIGHT = 4096
private const val MAX_PDF_PIXELS = 4 * 1024 * 1024

internal fun pdfBitmapSize(pageWidth: Int, pageHeight: Int, targetWidth: Int): Pair<Int, Int>? {
    if (pageWidth <= 0 || pageHeight <= 0 || targetWidth <= 0) return null
    val scale = minOf(
        targetWidth.coerceAtMost(MAX_PDF_WIDTH).toDouble() / pageWidth,
        MAX_PDF_HEIGHT.toDouble() / pageHeight,
        sqrt(MAX_PDF_PIXELS.toDouble() / (pageWidth.toDouble() * pageHeight)),
    )
    return (pageWidth * scale).toInt().coerceAtLeast(1) to (pageHeight * scale).toInt().coerceAtLeast(1)
}

/** The pages of a PDF, drawn by the platform as they come on screen. */
@Composable
internal fun PdfPages(file: File) {
    val renderer = remember(file) { openPdf(file) }
    if (renderer == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PdfFailure() }
        return
    }
    val appScope = (LocalContext.current.applicationContext as TalariaApplication).container.appScope
    val oneAtATime = remember(renderer) { Mutex() }
    val closing = remember(renderer) { AtomicBoolean() }
    val pageCount = remember(renderer) { renderer.pageCount }
    DisposableEffect(renderer) {
        onDispose {
            closing.set(true)
            // A native render can finish after its composition coroutine has been cancelled.
            appScope.launch(Dispatchers.IO) { oneAtATime.withLock { renderer.close() } }
        }
    }
    val width = LocalWindowInfo.current.containerSize.width.coerceAtMost(MAX_PDF_WIDTH)
    LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        items(pageCount, key = { it }) { index ->
            val page by produceState<Result<Bitmap>?>(null, renderer, index, width) {
                if (width > 0) value = withContext(Dispatchers.Default) {
                    oneAtATime.withLock {
                        if (closing.get()) return@withLock null
                        drawPdfPage(renderer, index, width)
                    }
                }
            }
            val drawn = page?.getOrNull()
            if (drawn != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        drawn.asImageBitmap(),
                        stringResource(R.string.files_pdf_page, index + 1),
                        Modifier.fillMaxWidth((drawn.width.toFloat() / width.coerceAtLeast(1)).coerceAtMost(1f)),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            } else {
                Box(Modifier.fillMaxWidth().padding(vertical = 120.dp), contentAlignment = Alignment.Center) {
                    if (page == null) CircularProgressIndicator(Modifier.size(24.dp)) else PdfFailure()
                }
            }
        }
    }
}

private fun openPdf(file: File): PdfRenderer? {
    val descriptor = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    } catch (_: IOException) {
        return null
    } catch (_: RuntimeException) {
        return null
    }
    try {
        return PdfRenderer(descriptor)
    } catch (_: IOException) {
        // Invalid PDF.
    } catch (_: RuntimeException) {
        // Includes password-protected PDFs.
    }
    try {
        descriptor.close()
    } catch (_: IOException) {
        // The renderer may already have closed it.
    }
    return null
}

private fun drawPdfPage(renderer: PdfRenderer, index: Int, width: Int): Result<Bitmap> = try {
    val bitmap = renderer.openPage(index).use { page ->
        val (w, h) = pdfBitmapSize(page.width, page.height, width) ?: error("Invalid PDF page size")
        val scale = minOf(w.toFloat() / page.width, h.toFloat() / page.height)
        val matrix = Matrix().apply { setScale(scale, scale) }
        createBitmap(w, h).also {
            it.eraseColor(Color.WHITE)
            page.render(it, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }
    Result.success(bitmap)
} catch (error: RuntimeException) {
    Result.failure(error)
} catch (error: OutOfMemoryError) {
    Result.failure(error)
}

@Composable
private fun PdfFailure() {
    Text(stringResource(R.string.files_pdf_failed), color = MaterialTheme.colorScheme.onSurfaceVariant)
}
