package com.jholok.share.engine

import android.content.Context
import android.net.Uri
import com.jholok.share.model.FileCategory
import com.jholok.share.model.PickableFile
import com.jholok.share.model.TransferDirection
import com.jholok.share.model.TransferItem
import com.jholok.share.model.TransferStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class TransferHistoryStore(
    private val context: Context,
    private val fileName: String = "jholok_vault_v2.json"
) {
    private val mutex = Mutex()
    private val vaultFile: File get() = File(context.filesDir, fileName)
    private val tempFile: File get() = File(context.filesDir, "$fileName.tmp")

    private val _records = MutableStateFlow<List<TransferItem>>(emptyList())
    val records: StateFlow<List<TransferItem>> = _records.asStateFlow()

    suspend fun load(): List<TransferItem> = mutex.withLock {
        withContext(Dispatchers.IO) {
            val loaded = readFromDisk()
            _records.value = loaded
            loaded
        }
    }

    suspend fun addRecord(item: TransferItem) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = _records.value.ifEmpty { readFromDisk() }
            val updated = buildList {
                add(item)
                addAll(current.filterNot { it.id == item.id })
            }.take(MAX_RECORDS)
            writeToDiskAtomic(updated)
            _records.value = updated
        }
    }

    suspend fun removeRecord(id: String, deleteFileFromDevice: Boolean): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = _records.value.ifEmpty { readFromDisk() }
            val target = current.firstOrNull { it.id == id } ?: return@withContext false
            if (deleteFileFromDevice) {
                deleteBackingFile(target)
            }
            val updated = current.filterNot { it.id == id }
            writeToDiskAtomic(updated)
            _records.value = updated
            true
        }
    }

    suspend fun removeMultiple(ids: Set<String>, deleteFiles: Boolean): Int = mutex.withLock {
        if (ids.isEmpty()) return@withLock 0
        withContext(Dispatchers.IO) {
            val current = _records.value.ifEmpty { readFromDisk() }
            val (toRemove, toKeep) = current.partition { it.id in ids }
            if (deleteFiles) {
                toRemove.forEach { deleteBackingFile(it) }
            }
            writeToDiskAtomic(toKeep)
            _records.value = toKeep
            toRemove.size
        }
    }

    suspend fun clearAll(deleteFiles: Boolean = false) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (deleteFiles) {
                _records.value.forEach { deleteBackingFile(it) }
            }
            writeToDiskAtomic(emptyList())
            _records.value = emptyList()
        }
    }

    fun toPickableFile(item: TransferItem): PickableFile? {
        val uri = item.savedUri
        if (uri != null && isUriAccessible(uri)) {
            return PickableFile(
                id = "vault_${item.id}",
                uri = uri,
                name = item.fileName,
                sizeBytes = item.totalBytes,
                mimeType = item.mimeType,
                category = item.category,
                dateModifiedSec = item.timestampMs / 1000L,
                apkPath = item.savedPath
            )
        }
        val path = item.savedPath
        if (!path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists() && file.canRead() && file.isFile) {
                val contentUri = runCatching {
                    androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                }.getOrNull() ?: Uri.fromFile(file)
                return PickableFile(
                    id = "vault_${item.id}",
                    uri = contentUri,
                    name = item.fileName,
                    sizeBytes = file.length().takeIf { it > 0L } ?: item.totalBytes,
                    mimeType = item.mimeType,
                    category = item.category,
                    dateModifiedSec = file.lastModified() / 1000L,
                    apkPath = file.absolutePath
                )
            }
        }
        return null
    }

    private fun isUriAccessible(uri: Uri): Boolean = runCatching {
        when (uri.scheme) {
            "file" -> uri.path?.let { File(it).let { f -> f.exists() && f.canRead() } } ?: false
            "content" -> context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            else -> false
        }
    }.getOrDefault(false)

    private fun deleteBackingFile(item: TransferItem) {
        item.savedUri?.let { uri ->
            runCatching {
                when (uri.scheme) {
                    "content" -> context.contentResolver.delete(uri, null, null)
                    "file" -> uri.path?.let { File(it).delete() }
                }
            }
        }
        item.savedPath?.takeIf { it.isNotBlank() }?.let { path ->
            runCatching {
                val f = File(path)
                if (f.exists()) f.delete()
            }
        }
    }

    private fun readFromDisk(): List<TransferItem> {
        if (!vaultFile.exists()) return emptyList()
        return runCatching {
            val raw = vaultFile.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    add(arr.getJSONObject(i).toTransferItem())
                }
            }.sortedByDescending { it.timestampMs }
        }.getOrDefault(emptyList())
    }

    private fun writeToDiskAtomic(items: List<TransferItem>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            tempFile.writeText(arr.toString(), Charsets.UTF_8)
            if (!tempFile.renameTo(vaultFile)) {
                vaultFile.writeText(arr.toString(), Charsets.UTF_8)
                tempFile.delete()
            }
        }
    }

    private fun TransferItem.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("fileName", fileName)
        put("mimeType", mimeType)
        put("totalBytes", totalBytes)
        put("transferredBytes", transferredBytes)
        put("direction", direction.name)
        put("status", status.name)
        put("category", category.name)
        put("peerName", peerName)
        put("speedBytesPerSec", speedBytesPerSec)
        put("savedUri", savedUri?.toString() ?: JSONObject.NULL)
        put("savedPath", savedPath ?: JSONObject.NULL)
        put("checksumCrc", checksumCrc)
        put("timestampMs", timestampMs)
        put("errorMessage", errorMessage ?: JSONObject.NULL)
    }

    private fun JSONObject.toTransferItem(): TransferItem {
        val name = getString("fileName")
        val mime = optString("mimeType", "application/octet-stream")
        val uriStr = if (isNull("savedUri")) null else optString("savedUri").takeIf { it.isNotBlank() }
        return TransferItem(
            id = getString("id"),
            fileName = name,
            mimeType = mime,
            totalBytes = optLong("totalBytes", 0L),
            transferredBytes = optLong("transferredBytes", 0L),
            direction = runCatching { TransferDirection.valueOf(getString("direction")) }
                .getOrDefault(TransferDirection.RECEIVING),
            status = runCatching { TransferStatus.valueOf(getString("status")) }
                .getOrDefault(TransferStatus.COMPLETED),
            category = runCatching { FileCategory.valueOf(getString("category")) }
                .getOrElse { FileCategory.from(mime, name) },
            peerName = optString("peerName", "অন্য ফোন"),
            speedBytesPerSec = optLong("speedBytesPerSec", 0L),
            savedUri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() },
            savedPath = if (isNull("savedPath")) null else optString("savedPath"),
            checksumCrc = optLong("checksumCrc", 0L),
            timestampMs = optLong("timestampMs", System.currentTimeMillis()),
            errorMessage = if (isNull("errorMessage")) null else optString("errorMessage")
        )
    }

    private companion object {
        const val MAX_RECORDS = 500
    }
}
