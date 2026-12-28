package com.jholok.share.media

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AppIconLoader private constructor(context: Context) {

    private val packageManager: PackageManager = context.applicationContext.packageManager

    private val maxCacheKb: Int = run {
        val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        (maxMemoryKb / 8).coerceIn(2 * 1024, 12 * 1024)
    }

    private val cache = object : LruCache<String, ImageBitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            ((value.width.toLong() * value.height.toLong() * 4L) / 1024L)
                .toInt()
                .coerceAtLeast(1)
    }

    fun getCached(packageName: String, sizePx: Int = DEFAULT_ICON_SIZE_PX): ImageBitmap? =
        cache.get("$packageName@$sizePx")

    suspend fun loadIcon(
        packageName: String,
        sizePx: Int = DEFAULT_ICON_SIZE_PX
    ): ImageBitmap? {
        val key = "$packageName@$sizePx"
        cache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val drawable = packageManager.getApplicationIcon(packageName)
                drawable.toCrispBitmap(sizePx).asImageBitmap()
            }.getOrNull()?.also { cache.put(key, it) }
        }
    }

    suspend fun loadApkIcon(
        apkPath: String,
        sizePx: Int = DEFAULT_ICON_SIZE_PX
    ): ImageBitmap? {
        val key = "apk:$apkPath@$sizePx"
        cache.get(key)?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val info = packageManager.getPackageArchiveInfo(apkPath, 0) ?: return@runCatching null
                val appInfo = info.applicationInfo ?: return@runCatching null
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                val drawable = appInfo.loadIcon(packageManager) ?: return@runCatching null
                drawable.toCrispBitmap(sizePx).asImageBitmap()
            }.getOrNull()?.also { cache.put(key, it) }
        }
    }

    fun getCachedApkIcon(apkPath: String, sizePx: Int = DEFAULT_ICON_SIZE_PX): ImageBitmap? =
        cache.get("apk:$apkPath@$sizePx")

    private fun Drawable.toCrispBitmap(sizePx: Int): Bitmap {
        val target = sizePx.coerceIn(32, 256)
        if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
            return if (bitmap.width == target && bitmap.height == target) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, target, target, true)
            }
        }
        val bmp = createBitmap(target, target, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        setBounds(0, 0, canvas.width, canvas.height)
        draw(canvas)
        return bmp
    }

    companion object {
        const val DEFAULT_ICON_SIZE_PX = 128

        @Volatile
        private var instance: AppIconLoader? = null

        fun getInstance(context: Context): AppIconLoader =
            instance ?: synchronized(this) {
                instance ?: AppIconLoader(context).also { instance = it }
            }
    }
}

@Composable
fun rememberAppIcon(
    packageName: String?,
    sizePx: Int = AppIconLoader.DEFAULT_ICON_SIZE_PX
): ImageBitmap? {
    if (packageName.isNullOrBlank()) return null
    val context = LocalContext.current
    val loader = remember(context) { AppIconLoader.getInstance(context) }
    var icon by remember(packageName, sizePx) {
        mutableStateOf(loader.getCached(packageName, sizePx))
    }

    LaunchedEffect(packageName, sizePx) {
        if (icon == null) {
            icon = loader.loadIcon(packageName, sizePx)
        }
    }

    return icon
}

@Composable
fun rememberApkIcon(
    apkPath: String?,
    sizePx: Int = AppIconLoader.DEFAULT_ICON_SIZE_PX
): ImageBitmap? {
    if (apkPath.isNullOrBlank()) return null
    val context = LocalContext.current
    val loader = remember(context) { AppIconLoader.getInstance(context) }
    var icon by remember(apkPath, sizePx) {
        mutableStateOf(loader.getCachedApkIcon(apkPath, sizePx))
    }

    LaunchedEffect(apkPath, sizePx) {
        if (icon == null) {
            icon = loader.loadApkIcon(apkPath, sizePx)
        }
    }

    return icon
}
