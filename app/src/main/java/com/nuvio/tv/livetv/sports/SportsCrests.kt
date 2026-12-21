package com.nuvio.tv.livetv.sports

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Crests and league badges for the game cards, decoded at card size ahead of being drawn. The
 * cards only ever look a bitmap up ([get]); nothing is loaded or laid out while drawing.
 */
internal object SportsCrests {
    private const val PX = 128
    private val bitmaps = LruCache<String, Bitmap>(96)
    private val missing = LruCache<String, Boolean>(64)

    /** Read while drawing, so the rows draw again when a picture arrives. */
    val arrived = mutableIntStateOf(0)

    fun get(url: String?): Bitmap? = url?.let { bitmaps.get(it) }

    /** Loads what isn't held yet, one at a time, waiting out fast scrolling. Call from the main thread. */
    suspend fun load(context: Context, urls: List<String>) {
        for (url in urls) {
            if (bitmaps.get(url) != null || missing.get(url) != null) continue
            com.nuvio.tv.CanvasMotion.awaitIdle()
            currentCoroutineContext().ensureActive()
            val small = SportsImages.sized(url, PX)
            val bitmap = fetch(context, small ?: url) ?: small?.let { fetch(context, url) }
            if (bitmap != null) {
                bitmaps.put(url, bitmap)
                arrived.intValue++
            } else missing.put(url, true)
        }
    }

    private suspend fun fetch(context: Context, url: String): Bitmap? {
        val request = ImageRequest.Builder(context).data(url).size(PX, PX).build()
        return (SingletonImageLoader.get(context).execute(request).image as? BitmapImage)?.bitmap
    }
}
