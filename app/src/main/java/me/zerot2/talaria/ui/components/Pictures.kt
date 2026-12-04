package me.zerot2.talaria.ui.components

import android.content.res.Resources
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app's own pictures: the portraits, the covers, the voice characters. Each is decoded once
 * for the whole app, away from the main thread and no larger than it is shown.
 *
 * `painterResource` decodes a picture anew at every place it is called, on the main thread and at
 * its full size: in a list that is one decode for every row that scrolls into view, which is what
 * made long lists stutter in the appearances that have portraits.
 */
internal object Pictures {
    /** In kilobytes. Enough for every portrait at the size a list shows it, and one character's frames. */
    private val cache = object : LruCache<Long, ImageBitmap>(24 * 1024) {
        override fun sizeOf(key: Long, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }

    /** Sizes are rounded up to a power of two, so that a picture shown at two near sizes is one entry. */
    private fun key(id: Int, side: Int) = (id.toLong() shl 16) or Integer.highestOneBit((side - 1).coerceAtLeast(1)).toLong()

    fun cached(@DrawableRes id: Int, side: Int): ImageBitmap? = cache.get(key(id, side))

    /** @param side how many pixels its shorter side takes on screen */
    suspend fun load(resources: Resources, @DrawableRes id: Int, side: Int): ImageBitmap? {
        cached(id, side)?.let { return it }
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(resources, id, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= side) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                // As drawn in the file: these are not scaled for the screen's density a second time.
                inScaled = false
            }
            BitmapFactory.decodeResource(resources, id, options)?.asImageBitmap()?.also { cache.put(key(id, side), it) }
        }
    }
}

/** The picture [id], for showing with its shorter side [size] long; null for the moment it takes to decode the first time. */
@Composable
internal fun rememberPicture(@DrawableRes id: Int, size: Dp): ImageBitmap? {
    val side = with(LocalDensity.current) { size.roundToPx() }
    Pictures.cached(id, side)?.let { return it }
    val resources = LocalResources.current
    val loaded by produceState<ImageBitmap?>(null, id, side) { value = Pictures.load(resources, id, side) }
    return loaded
}

/** [rememberPicture] drawn. [modifier] gives its place, which it keeps while the picture is not there yet. */
@Composable
internal fun Picture(@DrawableRes id: Int, size: Dp, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit) {
    val picture = rememberPicture(id, size)
    if (picture != null) Image(picture, contentDescription = null, modifier = modifier, contentScale = contentScale) else Spacer(modifier)
}
