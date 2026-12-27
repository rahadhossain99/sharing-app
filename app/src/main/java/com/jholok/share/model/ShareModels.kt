package com.jholok.share.model

import android.net.Uri
import android.os.Build
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class AppTab { CONNECT, FILES, TRANSFERS, SETTINGS }

enum class FileCategory {
    PHOTOS,
    VIDEOS,
    AUDIO,
    DOCS,
    APPS,
    ARCHIVES;

    companion object {
        fun from(mimeType: String?, fileName: String): FileCategory {
            val mime = mimeType?.lowercase(Locale.US).orEmpty()
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            return when {
                mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif") -> PHOTOS
                mime.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "3gp") -> VIDEOS
                mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "flac", "wav", "ogg", "aac", "opus") -> AUDIO
                ext == "apk" || mime == "application/vnd.android.package-archive" -> APPS
                ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso") -> ARCHIVES
                else -> DOCS
            }
        }
    }
}

enum class FileSortOrder(val labelBn: String) {
    NEWEST("নতুন আগে"),
    LARGEST("বড় ফাইল আগে"),
    NAME_AZ("নাম (A–Z)")
}

enum class VaultFilter(val labelBn: String) {
    ALL("সব"),
    RECEIVED("রিসিভ করা"),
    SENT("পাঠানো"),
    PHOTOS("ছবি"),
    VIDEOS("ভিডিও"),
    AUDIO("অডিও"),
    DOCS("ডকুমেন্ট"),
    APPS("অ্যাপ/APK"),
    ARCHIVES("আর্কাইভ")
}

enum class ChunkSizeOption(val bytes: Int, val label: String) {
    KB_512(512 * 1024, "512 KB"),
    MB_1(1024 * 1024, "1 MB"),
    MB_2(2 * 1024 * 1024, "2 MB");

    companion object {
        fun fromBytes(bytes: Int): ChunkSizeOption =
            entries.firstOrNull { it.bytes == bytes } ?: MB_1
    }
}

enum class ConnectionMode { LAN, HOTSPOT, WIFI_DIRECT }

enum class ConnectionState {
    IDLE,
    STARTING_HOTSPOT,
    WAITING_FOR_SCAN,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class TransferDirection { SENDING, RECEIVING }

enum class TransferStatus { QUEUED, IN_PROGRESS, COMPLETED, FAILED, CANCELLED }

data class QrPayload(
    val version: Int = 2,
    val mode: ConnectionMode,
    val ssid: String = "",
    val passphrase: String = "",
    val ip: String,
    val port: Int,
    val token: String,
    val deviceName: String
) {
    fun toJsonString(): String {
        return JSONObject().apply {
            put("v", version)
            put("mode", mode.name)
            put("ssid", ssid)
            put("pass", passphrase)
            put("ip", ip)
            put("port", port)
            put("token", token)
            put("name", deviceName)
        }.toString()
    }

    companion object {
        fun fromJsonString(raw: String): QrPayload? {
            if (raw.isBlank()) return null
            return try {
                val obj = JSONObject(raw)
                val modeStr = obj.optString("mode", "")
                val mode = ConnectionMode.entries.firstOrNull {
                    it.name.equals(modeStr, ignoreCase = true)
                } ?: return null

                val ip = obj.optString("ip", "")
                val port = obj.optInt("port", -1)
                val token = obj.optString("token", "")
                if (ip.isBlank() || port !in 1..65535 || token.isBlank()) return null

                QrPayload(
                    version = obj.optInt("v", 1),
                    mode = mode,
                    ssid = obj.optString("ssid", ""),
                    passphrase = obj.optString("pass", ""),
                    ip = ip,
                    port = port,
                    token = token,
                    deviceName = obj.optString("name", "Android Device")
                )
            } catch (_: JSONException) {
                null
            }
        }
    }
}

data class NearbyPeer(
    val token: String,
    val deviceName: String,
    val ip: String,
    val port: Int,
    val mode: ConnectionMode,
    val macAddress: String? = null,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class TextDropMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val senderName: String,
    val isFromSelf: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

data class PickableFile(
    val id: String,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val category: FileCategory,
    val dateModifiedSec: Long = 0L,
    val durationMs: Long = 0L,
    val bucketName: String? = null,
    val appPackageName: String? = null,
    val appVersionName: String? = null,
    val apkPath: String? = null
)

data class TransferItem(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val direction: TransferDirection,
    val status: TransferStatus = TransferStatus.QUEUED,
    val category: FileCategory = FileCategory.from(mimeType, fileName),
    val peerName: String = "অন্য ফোন",
    val speedBytesPerSec: Long = 0L,
    val savedUri: Uri? = null,
    val savedPath: String? = null,
    val checksumCrc: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis(),
    val errorMessage: String? = null
)

data class IncomingConnectionRequest(
    val deviceName: String,
    val ipAddress: String,
    val mode: ConnectionMode
)

data class PeerInfo(
    val deviceName: String,
    val ipAddress: String,
    val mode: ConnectionMode,
    val connectedAtMs: Long = System.currentTimeMillis()
)

data class DeviceStorageSummary(
    val totalBytes: Long = 0L,
    val freeBytes: Long = 0L,
    val jholokReceivedBytes: Long = 0L
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
}

data class EngineSnapshot(
    val connectionState: ConnectionState = ConnectionState.IDLE,
    val localDeviceName: String = Build.MODEL ?: "Android",
    val localQrPayload: QrPayload? = null,
    val connectedPeer: PeerInfo? = null,
    val incomingRequest: IncomingConnectionRequest? = null,
    val nearbyPeers: List<NearbyPeer> = emptyList(),
    val isWifiEnabled: Boolean = true,
    val activeTransfers: List<TransferItem> = emptyList(),
    val historyTransfers: List<TransferItem> = emptyList(),
    val recentTextDrops: List<TextDropMessage> = emptyList(),
    val speedSamples: List<Long> = emptyList(),
    val currentSpeedBytesPerSec: Long = 0L,
    val totalBytesSent: Long = 0L,
    val totalBytesReceived: Long = 0L,
    val peakSpeedBytesPerSec: Long = 0L,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

data class UserPrefs(
    val paletteId: String = "turquoise",
    val darkMode: Boolean = false,
    val deviceName: String = Build.MODEL ?: "Android",
    val preferHotspotOffline: Boolean = false,
    val chunkSizeBytes: Int = ChunkSizeOption.MB_1.bytes,
    val hapticsEnabled: Boolean = true,
    val soundEffectsEnabled: Boolean = true,
    val soundVolume: Float = 0.7f,
    val autoSaveToGallery: Boolean = true,
    val keepScreenOn: Boolean = true,
    val includeSystemApps: Boolean = false
)
