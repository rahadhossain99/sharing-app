package com.jholok.share.media

import android.content.ContentUris
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.jholok.share.model.DeviceStorageSummary
import com.jholok.share.model.FileCategory
import com.jholok.share.model.FileSortOrder
import com.jholok.share.model.PickableFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MediaRepository(private val context: Context) {

    suspend fun loadCategory(
        category: FileCategory,
        sortOrder: FileSortOrder = FileSortOrder.NEWEST,
        includeSystemApps: Boolean = false
    ): List<PickableFile> = withContext(Dispatchers.IO) {
        val raw = when (category) {
            FileCategory.PHOTOS -> loadMediaCollection(
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                category = FileCategory.PHOTOS,
                includeDuration = false,
                includeBucket = true,
                limit = 220
            )
            FileCategory.VIDEOS -> loadMediaCollection(
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                category = FileCategory.VIDEOS,
                includeDuration = true,
                includeBucket = true,
                limit = 140
            )
            FileCategory.AUDIO -> loadMediaCollection(
                collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                category = FileCategory.AUDIO,
                includeDuration = true,
                includeBucket = false,
                limit = 160
            )
            FileCategory.DOCS -> loadFilesByExtensions(FileCategory.DOCS, DOC_EXTENSIONS, limit = 160)
            FileCategory.ARCHIVES -> loadFilesByExtensions(FileCategory.ARCHIVES, ARCHIVE_EXTENSIONS, limit = 120)
            FileCategory.APPS -> loadInstalledApps(includeSystemApps)
        }

        when (sortOrder) {
            FileSortOrder.NEWEST -> raw.sortedByDescending { it.dateModifiedSec }
            FileSortOrder.LARGEST -> raw.sortedByDescending { it.sizeBytes }
            FileSortOrder.NAME_AZ -> raw.sortedBy { it.name.lowercase(Locale.US) }
        }
    }

    suspend fun computeStorageSummary(): DeviceStorageSummary = withContext(Dispatchers.IO) {
        runCatching {
            val statFs = StatFs(Environment.getDataDirectory().path)
            @Suppress("DEPRECATION")
            val jholokDownloads = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Jholok"
            )
            val receivedBytes = dirSize(jholokDownloads)
            DeviceStorageSummary(
                totalBytes = statFs.totalBytes,
                freeBytes = statFs.availableBytes,
                jholokReceivedBytes = receivedBytes
            )
        }.getOrDefault(DeviceStorageSummary())
    }

    fun resolvePickedUris(uris: List<Uri>): List<PickableFile> {
        val resolver = context.contentResolver
        val result = ArrayList<PickableFile>(uris.size)

        for (uri in uris) {
            var displayName: String? = null
            var sizeBytes = 0L

            runCatching {
                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }

            val resolvedName = displayName?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "file_${System.currentTimeMillis()}"

            val ext = resolvedName.substringAfterLast('.', "").lowercase(Locale.US)
            val mimeType = resolver.getType(uri)?.takeIf { it.isNotBlank() }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "application/octet-stream"

            result.add(
                PickableFile(
                    id = "picked_${uri.hashCode()}_$resolvedName",
                    uri = uri,
                    name = resolvedName,
                    sizeBytes = sizeBytes.coerceAtLeast(0L),
                    mimeType = mimeType,
                    category = FileCategory.from(mimeType, resolvedName),
                    dateModifiedSec = System.currentTimeMillis() / 1000L
                )
            )
        }
        return result
    }

    private fun loadMediaCollection(
        collection: Uri,
        category: FileCategory,
        includeDuration: Boolean,
        includeBucket: Boolean,
        limit: Int
    ): List<PickableFile> {
        val results = ArrayList<PickableFile>(limit)
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            if (includeDuration) add(MediaStore.MediaColumns.DURATION)
            if (includeBucket) add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
        }.toTypedArray()

        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        runCatching {
            context.contentResolver.query(collection, projection, null, null, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val durCol = if (includeDuration) cursor.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1
                val bucketCol = if (includeBucket) cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME) else -1

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val name = cursor.getString(nameCol) ?: "media_$id"
                    val mime = cursor.getString(mimeCol) ?: "*/*"
                    val modified = cursor.getLong(modCol)
                    val duration = if (durCol >= 0 && !cursor.isNull(durCol)) cursor.getLong(durCol) else 0L
                    val bucket = if (bucketCol >= 0 && !cursor.isNull(bucketCol)) cursor.getString(bucketCol) else null

                    results.add(
                        PickableFile(
                            id = "${category.name.lowercase()}_$id",
                            uri = ContentUris.withAppendedId(collection, id),
                            name = name,
                            sizeBytes = size,
                            mimeType = mime,
                            category = category,
                            dateModifiedSec = modified,
                            durationMs = duration.coerceAtLeast(0L),
                            bucketName = bucket
                        )
                    )
                }
            }
        }
        return results
    }

    private fun loadFilesByExtensions(
        category: FileCategory,
        extensions: Set<String>,
        limit: Int
    ): List<PickableFile> {
        val results = ArrayList<PickableFile>(limit)
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_MODIFIED
        )
        val selection = extensions.joinToString(separator = " OR ") {
            "LOWER(${MediaStore.Files.FileColumns.DISPLAY_NAME}) LIKE ?"
        }
        val selectionArgs = extensions.map { "%.$it" }.toTypedArray()
        val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

        runCatching {
            context.contentResolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val size = cursor.getLong(sizeCol)
                    if (size <= 0L) continue
                    val name = cursor.getString(nameCol) ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext !in extensions) continue

                    val mime = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() }
                        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                        ?: "application/octet-stream"

                    results.add(
                        PickableFile(
                            id = "${category.name.lowercase()}_$id",
                            uri = ContentUris.withAppendedId(collection, id),
                            name = name,
                            sizeBytes = size,
                            mimeType = mime,
                            category = category,
                            dateModifiedSec = cursor.getLong(modCol)
                        )
                    )
                }
            }
        }
        return results
    }

    private fun loadInstalledApps(includeSystemApps: Boolean): List<PickableFile> {
        val pm = context.packageManager
        val packages = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        }.getOrDefault(emptyList())

        val results = ArrayList<PickableFile>()
        for (pkgInfo in packages) {
            val appInfo = pkgInfo.applicationInfo ?: continue
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystem = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (!includeSystemApps && isSystem && !isUpdatedSystem) continue

            val apkPath = appInfo.publicSourceDir ?: appInfo.sourceDir ?: continue
            val apkFile = File(apkPath)
            if (!apkFile.exists() || !apkFile.canRead()) continue
            val sizeBytes = apkFile.length()
            if (sizeBytes <= 0L) continue

            val label = runCatching {
                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() } ?: pkgInfo.packageName
            }.getOrDefault(pkgInfo.packageName)

            results.add(
                PickableFile(
                    id = "app_${pkgInfo.packageName}",
                    uri = Uri.fromFile(apkFile),
                    name = "$label.apk",
                    sizeBytes = sizeBytes,
                    mimeType = APK_MIME_TYPE,
                    category = FileCategory.APPS,
                    dateModifiedSec = pkgInfo.lastUpdateTime / 1000L,
                    appPackageName = pkgInfo.packageName,
                    appVersionName = pkgInfo.versionName ?: "1.0",
                    apkPath = apkPath
                )
            )
        }
        return results
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        val DOC_EXTENSIONS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub", "md")
        val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "apk")
    }
}
