package com.jholok.share.media

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Native Android Video Thumbnail Loader backed by an in-memory LruCache and bounded
 * concurrency (Semaphore(2)) so fast scrolling never saturates hardware decoders.
 */
class VideoThumbnailLoader private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val decodeSemaphore = Semaphore(2)

    private val maxCacheKb: Int = run {
        val maxMemKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        (maxMemKb / 8).coerceIn(4 * 1024, 16 * 1024)
    }

    private val cache = object : LruCache<String, ImageBitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height.toLong() * 4L) / 1024L)
                .toInt()
                .coerceAtLeast(1)
    }

    fun getCached(uri: Uri): ImageBitmap? = cache.get(uri.toString())

    suspend fun loadThumbnail(uri: Uri): ImageBitmap? {
        val key = uri.toString()
        cache.get(key)?.let { return it }

        return decodeSemaphore.withPermit {
            cache.get(key)?.let { return@withPermit it }
            withContext(Dispatchers.IO) {
                val bmp: Bitmap? = decodeVideoFrame(uri)
                bmp?.asImageBitmap()?.also { cache.put(key, it) }
            }
        }
    }

    private fun decodeVideoFrame(uri: Uri): Bitmap? {
        // Method 1: Android 10+ native MediaStore loadThumbnail (fastest, hardware-accelerated)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                appContext.contentResolver.loadThumbnail(uri, Size(240, 240), null)
            }.getOrNull()?.let { return it }
        } else {
            // Method 2: Android 8-9 legacy MediaStore mini thumbnail
            runCatching {
                val id = ContentUris.parseId(uri)
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    appContext.contentResolver,
                    id,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null
                )
            }.getOrNull()?.let { return it }
        }

        // Method 3: MediaMetadataRetriever fallback for any video URI
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(appContext, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    500_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    240,
                    240
                ) ?: retriever.frameAtTime
            } else {
                retriever.frameAtTime
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        @Volatile
        private var instance: VideoThumbnailLoader? = null

        fun getInstance(context: Context): VideoThumbnailLoader =
            instance ?: synchronized(this) {
                instance ?: VideoThumbnailLoader(context).also { instance = it }
            }
    }
}

@Composable
fun rememberVideoThumbnail(uri: Uri): ImageBitmap? {
    val context = LocalContext.current
    val loader = remember(context) { VideoThumbnailLoader.getInstance(context) }
    var thumb by remember(uri) { mutableStateOf(loader.getCached(uri)) }

    LaunchedEffect(uri) {
        if (thumb == null) {
            thumb = loader.loadThumbnail(uri)
        }
    }

    return thumb
}
