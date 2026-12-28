package com.jholok.share.engine

import android.content.ContentValues
import android.content.Context
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.jholok.share.model.ChunkSizeOption
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.ConnectionState
import com.jholok.share.model.EngineSnapshot
import com.jholok.share.model.FileCategory
import com.jholok.share.model.NearbyPeer
import com.jholok.share.model.IncomingConnectionRequest
import com.jholok.share.model.PeerInfo
import com.jholok.share.model.PickableFile
import com.jholok.share.model.QrPayload
import com.jholok.share.model.TextDropMessage
import com.jholok.share.model.TransferDirection
import com.jholok.share.model.TransferItem
import com.jholok.share.model.TransferStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class JholokTransferEngine(
    context: Context,
    private val onConnectedSound: () -> Unit = {},
    private val onTransferCompleteSound: () -> Unit = {},
    private val onIncomingRequestSound: () -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val networkHelper = NetworkHelper(appContext)
    val vault = TransferHistoryStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val radar = OfflineRadarDiscovery(appContext, scope)
    private val nsdRadar = NsdRadarDiscovery(appContext)
    private val wifiDirect = WifiDirectRadarEngine(
        context = appContext,
        scope = scope,
        onGroupFormed = { isGroupOwner, groupOwnerIp ->
            onWifiDirectGroupFormed(isGroupOwner, groupOwnerIp)
        },
        onGroupDisconnected = {
            if (_state.value.connectedPeer?.mode == ConnectionMode.WIFI_DIRECT) {
                disconnect()
            }
        }
    )

    private val _state = MutableStateFlow(EngineSnapshot())
    val state: StateFlow<EngineSnapshot> = _state.asStateFlow()

    private val writeMutex = Mutex()
    private val sessionMutex = Mutex()
    private val bytesInSecond = AtomicLong(0L)
    private val speedRing = ArrayDeque<Long>(SPEED_RING_CAPACITY)
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    @Volatile private var localDeviceId: String = generateToken(10)
    @Volatile private var activeLocalIp: String? = null
    @Volatile private var activeLocalPort: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeOut: DataOutputStream? = null
    @Volatile private var activeIn: DataInputStream? = null
    @Volatile private var currentMode: ConnectionMode = ConnectionMode.HOTSPOT
    @Volatile private var autoSaveToGallery: Boolean = true
    @Volatile private var chunkSizeBytes: Int = ChunkSizeOption.MB_1.bytes

    private var acceptJob: Job? = null
    private var readerJob: Job? = null
    private var writerJob: Job? = null
    private var connectJob: Job? = null
    @Volatile private var pendingApproval: CompletableDeferred<Boolean>? = null
    private var sendChannel: Channel<PickableFile>? = null

    init {
        // Load persisted vault history on startup
        scope.launch {
            vault.load()
            vault.records.collect { records ->
                _state.update { it.copy(historyTransfers = records) }
            }
        }
        // Collect & strictly deduplicate NSD + UDP LAN + Wi-Fi Direct peers (one row per physical phone!)
        scope.launch {
            combine(
                nsdRadar.peers,
                radar.peers,
                wifiDirect.peers,
                wifiDirect.isWifiEnabled
            ) { nsdPeers, udpPeers, p2pPeers, wifiOn ->
                val selfId = localDeviceId
                val selfIp = activeLocalIp

                // Step 1: Merge NSD + UDP keeping freshest entry per token (deviceId)
                val byToken = LinkedHashMap<String, NearbyPeer>()
                (nsdPeers + udpPeers).forEach { peer ->
                    if (peer.token == selfId) return@forEach
                    if (!selfIp.isNullOrBlank() && peer.ip == selfIp) return@forEach
                    val existing = byToken[peer.token]
                    if (existing == null || peer.lastSeenMs >= existing.lastSeenMs) {
                        byToken[peer.token] = peer
                    }
                }

                // Step 2: Further deduplicate LAN peers by IP keeping freshest entry
                // (prevents duplicate cards if a peer runs an older build or rotates its token!)
                val byIp = LinkedHashMap<String, NearbyPeer>()
                byToken.values.forEach { peer ->
                    val key = peer.ip.ifBlank { peer.token }
                    val existing = byIp[key]
                    if (existing == null || peer.lastSeenMs >= existing.lastSeenMs) {
                        byIp[key] = peer
                    }
                }

                // Step 3: Add Wi-Fi Direct peers only if not already seen on LAN or duplicate MAC/name
                val lanNames = byIp.values.map { it.deviceName.trim().lowercase() }.toSet()
                val seenP2p = HashSet<String>()
                val uniqueP2p = p2pPeers.filter { peer ->
                    val normName = peer.deviceName.trim().lowercase()
                    val macKey = peer.macAddress?.lowercase().orEmpty().ifBlank { normName }
                    if (normName in lanNames) return@filter false
                    if (!seenP2p.add(macKey)) return@filter false
                    true
                }

                // Stable sort by display name so rows don't jump around while tapping
                val merged = (byIp.values + uniqueP2p)
                    .sortedWith(compareBy<NearbyPeer> { it.mode != ConnectionMode.LAN }.thenBy { it.deviceName.lowercase() })
                merged to wifiOn
            }.collect { (merged, wifiOn) ->
                _state.update { it.copy(nearbyPeers = merged, isWifiEnabled = wifiOn) }
            }
        }
        // 1-second speed ring sampler for live Sparkline graph
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(1_000L)
                val delta = bytesInSecond.getAndSet(0L)
                val samples = synchronized(speedRing) {
                    if (speedRing.size >= SPEED_RING_CAPACITY) speedRing.removeFirst()
                    speedRing.addLast(delta)
                    speedRing.toList()
                }
                _state.update { snap ->
                    snap.copy(
                        speedSamples = samples,
                        currentSpeedBytesPerSec = delta,
                        peakSpeedBytesPerSec = maxOf(snap.peakSpeedBytesPerSec, delta)
                    )
                }
            }
        }
        // Automatically start/recover LAN radar as soon as Wi-Fi connects & obtains an IPv4 address
        networkHelper.startLocalNetworkObserver {
            val snap = _state.value
            if (snap.connectionState == ConnectionState.WAITING_FOR_SCAN ||
                snap.connectionState == ConnectionState.IDLE
            ) {
                ensureRadarActive(snap.localDeviceName)
            }
        }
    }

    fun setAutoSaveToGallery(enabled: Boolean) {
        autoSaveToGallery = enabled
    }

    fun setChunkSizeBytes(bytes: Int) {
        chunkSizeBytes = bytes.coerceIn(256 * 1024, 2 * 1024 * 1024)
    }

    fun setLocalDeviceId(id: String) {
        val clean = id.trim()
        if (clean.isNotEmpty()) localDeviceId = clean
    }

    fun updateDeviceName(name: String) {
        val safeName = name.trim().ifEmpty { Build.MODEL ?: "Android" }
        _state.update { snapshot ->
            val updatedQr = snapshot.localQrPayload?.copy(deviceName = safeName)
            val ip = updatedQr?.ip ?: activeLocalIp
            val port = updatedQr?.port ?: activeLocalPort
            val token = updatedQr?.token ?: localDeviceId
            val mode = updatedQr?.mode ?: ConnectionMode.LAN
            if (!ip.isNullOrBlank() && port > 0) {
                radar.updateBeacon(
                    OfflineRadarDiscovery.AdvertisedBeacon(
                        deviceName = safeName,
                        ip = ip,
                        tcpPort = port,
                        token = token,
                        mode = mode
                    )
                )
            }
            snapshot.copy(localDeviceName = safeName, localQrPayload = updatedQr)
        }
    }

    fun removeVaultRecord(id: String, deleteFile: Boolean) {
        scope.launch { vault.removeRecord(id, deleteFile) }
    }

    fun removeVaultRecords(ids: Set<String>, deleteFiles: Boolean) {
        scope.launch { vault.removeMultiple(ids, deleteFiles) }
    }

    fun clearHistory(deleteFiles: Boolean = false) {
        scope.launch { vault.clearAll(deleteFiles) }
    }

    fun cancelTransfer(transferId: String) {
        cancelFlags[transferId]?.set(true)
        scope.launch {
            // For receiver-initiated cancel, notify the sender.
            // Outgoing sends ("tx_*") emit FRAME_CANCEL synchronously inside sendSingleFile() under writeMutex.
            if (!transferId.startsWith("tx_")) {
                activeOut?.let { out ->
                    runCatching {
                        withTimeoutOrNull(800L) {
                            writeMutex.withLock {
                                out.writeInt(PROTOCOL_MAGIC)
                                out.writeByte(FRAME_CANCEL)
                                out.writeUTF(transferId)
                                out.flush()
                            }
                        }
                    }
                }
            }
            _state.update { snap ->
                val target = snap.activeTransfers.firstOrNull { it.id == transferId }
                val remaining = snap.activeTransfers.filterNot { it.id == transferId }
                if (target != null) {
                    val cancelled = target.copy(status = TransferStatus.CANCELLED)
                    scope.launch { vault.addRecord(cancelled) }
                }
                snap.copy(activeTransfers = remaining)
            }
        }
    }

    fun sendTextDrop(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (clean.toByteArray(Charsets.UTF_8).size > MAX_UTF8_FRAME_BYTES) return
        val out = activeOut ?: return
        if (_state.value.connectionState != ConnectionState.CONNECTED) return

        val sender = _state.value.localDeviceName
        if (sender.toByteArray(Charsets.UTF_8).size > MAX_UTF8_FRAME_BYTES) return
        scope.launch {
            runCatching {
                writeMutex.withLock {
                    out.writeInt(PROTOCOL_MAGIC)
                    out.writeByte(FRAME_TEXT_DROP)
                    out.writeUTF(sender)
                    out.writeUTF(clean)
                    out.flush()
                }
                val item = TextDropMessage(
                    text = clean,
                    senderName = sender,
                    isFromSelf = true
                )
                _state.update { snap ->
                    snap.copy(recentTextDrops = (listOf(item) + snap.recentTextDrops).take(MAX_TEXT_DROPS))
                }
            }
        }
    }

    /**
     * Only starts radar if it is not already healthy (runs IP check off main thread and avoids churning tokens/sockets).
     */
    fun ensureRadarActive(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        scope.launch {
            sessionMutex.withLock {
                val snap = _state.value
                if (snap.connectionState == ConnectionState.CONNECTED ||
                    snap.connectionState == ConnectionState.CONNECTING
                ) return@withLock
                val currentServer = serverSocket
                val localIp = networkHelper.getLocalIpv4Address()
                val lanHealthy = currentServer != null && !currentServer.isClosed && localIp == activeLocalIp
                val wifiOn = wifiDirect.isWifiSwitchOn()
                if (snap.connectionState == ConnectionState.WAITING_FOR_SCAN && lanHealthy) {
                    if (snap.isWifiEnabled != wifiOn) {
                        _state.update { it.copy(isWifiEnabled = wifiOn) }
                    }
                    return@withLock
                }
                teardownLocked(sendDisconnectFrame = false)
                startPureRadarLocked(safeName, preserveError = false)
            }
        }
    }

    fun cancelOutgoingConnect(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = false)
                startPureRadarLocked(safeName, preserveError = false)
            }
        }
    }

    fun startPureRadar(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = false)
                startPureRadarLocked(safeName, preserveError = false)
            }
        }
    }

    private fun startPureRadarLocked(safeName: String, preserveError: Boolean = false) {
        val wifiOn = wifiDirect.isWifiSwitchOn()
        _state.update {
            it.copy(
                localDeviceName = safeName,
                connectionState = ConnectionState.WAITING_FOR_SCAN,
                localQrPayload = null,
                connectedPeer = null,
                isWifiEnabled = wifiOn,
                statusMessage = if (wifiOn) "অটো অফলাইন রাডার চালু আছে…" else null,
                errorMessage = if (preserveError) it.errorMessage else null
            )
        }

        // Always start Wi-Fi Direct Radar (works even without any Wi-Fi router!)
        wifiDirect.startDiscovery()

        // Also start fast LAN TCP + UDP/mDNS Radar if a local Wi-Fi/Hotspot IP is present
        val localIp = networkHelper.getLocalIpv4Address()
        if (!localIp.isNullOrBlank()) {
            try {
                val server = openPreferredLanServer()
                serverSocket = server
                val port = server.localPort
                val token = localDeviceId
                activeLocalIp = localIp
                activeLocalPort = port
                currentMode = ConnectionMode.LAN
                radar.start(
                    OfflineRadarDiscovery.AdvertisedBeacon(
                        deviceName = safeName,
                        ip = localIp,
                        tcpPort = port,
                        token = token,
                        mode = ConnectionMode.LAN
                    )
                )
                nsdRadar.start(safeName, port, token)
                launchAcceptLoop(server, safeName, token, ConnectionMode.LAN)
            } catch (_: Exception) {
                activeLocalIp = null
                activeLocalPort = 0
                // Wi-Fi Direct radar remains active even if LAN socket bind fails
            }
        } else {
            activeLocalIp = null
            activeLocalPort = 0
        }
    }

    private fun openPreferredLanServer(): ServerSocket {
        return try {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(PREFERRED_LAN_PORT))
            }
        } catch (_: Exception) {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(0))
            }
        }
    }

    fun connectToNearbyPeer(peer: NearbyPeer, localDeviceName: String) {
        val safeName = localDeviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        if (peer.mode == ConnectionMode.WIFI_DIRECT && !peer.macAddress.isNullOrBlank()) {
            _state.update {
                it.copy(
                    localDeviceName = safeName,
                    connectionState = ConnectionState.CONNECTING,
                    statusMessage = "${peer.deviceName}-এ কানেকশন অনুরোধ পাঠানো হয়েছে… অন্য ফোনে এক্সেপ্ট করুন",
                    errorMessage = null
                )
            }
            wifiDirect.connectToPeer(
                macAddress = peer.macAddress,
                onInitiated = {
                    _state.update {
                        it.copy(statusMessage = "${peer.deviceName}-এ এক্সেপ্ট করার জন্য অপেক্ষা করছে…")
                    }
                    connectJob?.cancel()
                    connectJob = scope.launch {
                        delay(25_000L)
                        if (_state.value.connectionState == ConnectionState.CONNECTING &&
                            currentMode != ConnectionMode.LAN
                        ) {
                            wifiDirect.disconnectGroup()
                            _state.update {
                                it.copy(
                                    connectionState = ConnectionState.WAITING_FOR_SCAN,
                                    errorMessage = "${peer.deviceName} থেকে সময়মতো সাড়া পাওয়া যায়নি। আবার চেষ্টা করুন।",
                                    statusMessage = null
                                )
                            }
                            ensureRadarActive(safeName)
                        }
                    }
                },
                onFailed = { err ->
                    connectJob?.cancel()
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.WAITING_FOR_SCAN,
                            errorMessage = err,
                            statusMessage = null
                        )
                    }
                }
            )
            return
        }

        val payload = QrPayload(
            version = 2,
            mode = ConnectionMode.LAN,
            ip = peer.ip,
            port = peer.port,
            token = peer.token,
            deviceName = peer.deviceName
        )
        connectToPeer(payload, safeName)
    }

    private fun onWifiDirectGroupFormed(isGroupOwner: Boolean, groupOwnerIp: String) {
        val localName = _state.value.localDeviceName.ifBlank { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        scope.launch {
            if (_state.value.connectionState == ConnectionState.CONNECTED) return@launch
            sessionMutex.withLock {
                if (_state.value.connectionState == ConnectionState.CONNECTED) return@withLock
                radar.stop()
                nsdRadar.stop()
                safeCloseServer(serverSocket)
                serverSocket = null
                currentMode = ConnectionMode.WIFI_DIRECT
                _state.update {
                    it.copy(
                        connectionState = ConnectionState.CONNECTING,
                        statusMessage = "Wi-Fi Direct সুপার টানেল তৈরি হচ্ছে…",
                        errorMessage = null
                    )
                }

                if (isGroupOwner) {
                    try {
                        val server = ServerSocket().apply {
                            reuseAddress = true
                            receiveBufferSize = SOCKET_BUFFER_BYTES
                            bind(InetSocketAddress(WifiDirectRadarEngine.P2P_TCP_PORT))
                        }
                        serverSocket = server
                        launchAcceptLoop(server, localName, P2P_SHARED_TOKEN, ConnectionMode.WIFI_DIRECT)
                    } catch (e: Exception) {
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                errorMessage = "Wi-Fi Direct সার্ভার চালু হয়নি: ${e.message}"
                            )
                        }
                    }
                } else {
                    var connectedSocket: Socket? = null
                    for (attempt in 1..17) {
                        delay(500L)
                        try {
                            val s = Socket()
                            s.connect(InetSocketAddress(groupOwnerIp, WifiDirectRadarEngine.P2P_TCP_PORT), 3_000)
                            connectedSocket = s
                            break
                        } catch (_: Exception) {
                        }
                    }
                    val socket = connectedSocket
                    if (socket == null) {
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                errorMessage = "অন্য ফোনের সাথে Wi-Fi Direct টানেল যুক্ত হয়নি। আবার ট্যাপ করুন।"
                            )
                        }
                        return@withLock
                    }
                    try {
                        configureSocket(socket)
                        val outStream = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), STREAM_BUFFER_BYTES))
                        val inStream = DataInputStream(BufferedInputStream(socket.getInputStream(), STREAM_BUFFER_BYTES))
                        writeHelloFrame(outStream, P2P_SHARED_TOKEN, localName)
                        val magic = inStream.readInt()
                        val frameType = inStream.readByte().toInt()
                        val accepted = magic == PROTOCOL_MAGIC && frameType == FRAME_HELLO_ACK && inStream.readBoolean()
                        val peerName = if (accepted) inStream.readUTF() else ""
                        if (!accepted) {
                            safeCloseSocket(socket)
                            return@withLock
                        }
                        val peer = PeerInfo(
                            deviceName = peerName.ifBlank { "অন্য Android ফোন" },
                            ipAddress = groupOwnerIp,
                            mode = ConnectionMode.WIFI_DIRECT
                        )
                        activateConnectedSessionLocked(socket, inStream, outStream, peer)
                    } catch (e: Exception) {
                        safeCloseSocket(socket)
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                errorMessage = "সংযোগ ত্রুটি: ${e.message}"
                            )
                        }
                    }
                }
            }
        }
    }

    fun startHosting(deviceName: String, useHotspot: Boolean) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = false)
                _state.update {
                    it.copy(
                        localDeviceName = safeName,
                        connectionState = if (useHotspot) ConnectionState.STARTING_HOTSPOT else ConnectionState.WAITING_FOR_SCAN,
                        localQrPayload = null,
                        connectedPeer = null,
                        statusMessage = if (useHotspot) "অফলাইন হটস্পট চালু হচ্ছে…" else "লোকাল Wi-Fi সেশন তৈরি হচ্ছে…",
                        errorMessage = null
                    )
                }

                try {
                    val server = ServerSocket().apply {
                        reuseAddress = true
                        receiveBufferSize = SOCKET_BUFFER_BYTES
                        bind(InetSocketAddress(0))
                    }
                    serverSocket = server
                    val port = server.localPort
                    val token = generateToken(TOKEN_LENGTH)
                    currentMode = if (useHotspot) ConnectionMode.HOTSPOT else ConnectionMode.LAN

                    if (useHotspot) {
                        networkHelper.startLocalOnlyHotspot(
                            onStarted = { ssid, passphrase, ip ->
                                if (serverSocket !== server || server.isClosed) return@startLocalOnlyHotspot
                                val payload = QrPayload(
                                    version = 2,
                                    mode = ConnectionMode.HOTSPOT,
                                    ssid = ssid,
                                    passphrase = passphrase,
                                    ip = ip,
                                    port = port,
                                    token = token,
                                    deviceName = safeName
                                )
                                radar.start(
                                    OfflineRadarDiscovery.AdvertisedBeacon(
                                        deviceName = safeName,
                                        ip = ip,
                                        tcpPort = port,
                                        token = token,
                                        mode = ConnectionMode.HOTSPOT
                                    )
                                )
                                _state.update {
                                    it.copy(
                                        connectionState = ConnectionState.WAITING_FOR_SCAN,
                                        localQrPayload = payload,
                                        statusMessage = "অন্য ফোন দিয়ে এই QR স্ক্যান করুন (১০০% অফলাইন)",
                                        errorMessage = null
                                    )
                                }
                                launchAcceptLoop(server, safeName, token, ConnectionMode.HOTSPOT)
                            },
                            onFailed = { error ->
                                safeCloseServer(server)
                                if (serverSocket === server) serverSocket = null
                                _state.update {
                                    it.copy(
                                        connectionState = ConnectionState.ERROR,
                                        localQrPayload = null,
                                        errorMessage = error,
                                        statusMessage = null
                                    )
                                }
                            }
                        )
                    } else {
                        val ip = networkHelper.getLocalIpv4Address()
                        if (ip.isNullOrBlank()) {
                            safeCloseServer(server)
                            serverSocket = null
                            _state.update {
                                it.copy(
                                    connectionState = ConnectionState.ERROR,
                                    localQrPayload = null,
                                    errorMessage = "কোনো Wi-Fi বা হটস্পট চালু নেই। উপরে Wi-Fi অন করুন অথবা 'নতুন হটস্পট বানান' চাপুন।",
                                    statusMessage = null
                                )
                            }
                            return@withLock
                        }

                        val payload = QrPayload(
                            version = 2,
                            mode = ConnectionMode.LAN,
                            ip = ip,
                            port = port,
                            token = token,
                            deviceName = safeName
                        )
                        radar.start(
                            OfflineRadarDiscovery.AdvertisedBeacon(
                                deviceName = safeName,
                                ip = ip,
                                tcpPort = port,
                                token = token,
                                mode = ConnectionMode.LAN
                            )
                        )
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                localQrPayload = payload,
                                statusMessage = "একই Wi-Fi-তে QR স্ক্যান করুন বা নিচে রাডার থেকে ট্যাপ করুন",
                                errorMessage = null
                            )
                        }
                        launchAcceptLoop(server, safeName, token, ConnectionMode.LAN)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.ERROR,
                            localQrPayload = null,
                            errorMessage = "সার্ভার শুরু করা যায়নি: ${e.message ?: "অজানা ত্রুটি"}",
                            statusMessage = null
                        )
                    }
                }
            }
        }
    }

    fun connectToPeer(payload: QrPayload, localDeviceName: String) {
        val safeName = localDeviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        connectJob = scope.launch {
            if (_state.value.connectionState == ConnectionState.CONNECTED) return@launch
            if (payload.mode == ConnectionMode.HOTSPOT) {
                sessionMutex.withLock {
                    teardownLocked(sendDisconnectFrame = false)
                }
            }
            currentMode = payload.mode
            _state.update {
                it.copy(
                    localDeviceName = safeName,
                    connectionState = ConnectionState.CONNECTING,
                    connectedPeer = null,
                    statusMessage = if (payload.mode == ConnectionMode.HOTSPOT) {
                        "${payload.deviceName}-এর অফলাইন হটস্পটে যুক্ত হচ্ছে…"
                    } else {
                        "${payload.deviceName}-এ কানেকশন রিকোয়েস্ট পাঠানো হয়েছে — ওই ফোনে গ্রহণ করুন"
                    },
                    errorMessage = null
                )
            }

            try {
                val network: Network? = if (payload.mode == ConnectionMode.HOTSPOT) {
                    awaitHotspotNetwork(payload.ssid, payload.passphrase)
                } else {
                    null
                }
                if (network != null) delay(420L)

                val socket = openClientSocket(payload.ip, payload.port, network)
                configureSocket(socket)
                runCatching { socket.soTimeout = CONNECT_WAIT_APPROVAL_MS }

                val outStream = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), STREAM_BUFFER_BYTES))
                val inStream = DataInputStream(BufferedInputStream(socket.getInputStream(), STREAM_BUFFER_BYTES))

                writeHelloFrame(outStream, payload.token, safeName)

                val magic = inStream.readInt()
                val frameType = inStream.readByte().toInt()
                if (magic != PROTOCOL_MAGIC || frameType != FRAME_HELLO_ACK) {
                    safeCloseSocket(socket)
                    throw IOException("ডিভাইস ভেরিফিকেশন ব্যর্থ হয়েছে। আবার চেষ্টা করুন।")
                }
                val accepted = inStream.readBoolean()
                val peerName = inStream.readUTF()
                if (!accepted) {
                    safeCloseSocket(socket)
                    throw IOException("অন্য ফোন কানেকশন অনুরোধটি গ্রহণ করেনি বা সময় শেষ হয়েছে।")
                }
                runCatching { socket.soTimeout = 0 }

                val peer = PeerInfo(
                    deviceName = peerName.ifBlank { payload.deviceName },
                    ipAddress = payload.ip,
                    mode = payload.mode
                )
                sessionMutex.withLock {
                    if (_state.value.connectionState == ConnectionState.CONNECTED) {
                        safeCloseSocket(socket)
                        return@withLock
                    }
                    radar.stop()
                    nsdRadar.stop()
                    safeCloseServer(serverSocket)
                    serverSocket = null
                    activeLocalIp = null
                    activeLocalPort = 0
                    activateConnectedSessionLocked(socket, inStream, outStream, peer)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (_state.value.connectionState == ConnectionState.CONNECTED) return@launch
                networkHelper.disconnectHotspotClient()
                val friendlyError = when {
                    e is java.net.SocketTimeoutException -> "অন্য ফোন থেকে কোনো সাড়া পাওয়া যায়নি। ওই ফোনে ঝলক খোলা আছে কিনা দেখুন।"
                    e is java.net.ConnectException -> "${payload.deviceName}-এ কানেক্ট করা যায়নি। রাডার রিফ্রেশ করে আবার চেষ্টা করুন।"
                    else -> e.message ?: "সংযোগ স্থাপন করা যায়নি। আবার চেষ্টা করুন।"
                }
                sessionMutex.withLock {
                    if (_state.value.connectionState == ConnectionState.CONNECTED) return@withLock
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.WAITING_FOR_SCAN,
                            connectedPeer = null,
                            errorMessage = friendlyError,
                            statusMessage = null
                        )
                    }
                    val currentServer = serverSocket
                    if (currentServer == null || currentServer.isClosed) {
                        startPureRadarLocked(safeName, preserveError = true)
                    }
                }
            }
        }
    }

    fun sendFiles(files: List<PickableFile>) {
        if (files.isEmpty()) return
        val channel = sendChannel ?: return
        if (_state.value.connectionState != ConnectionState.CONNECTED) return
        val peerName = _state.value.connectedPeer?.deviceName ?: "অন্য ফোন"

        scope.launch {
            for (file in files) {
                val itemId = "tx_${UUID.randomUUID().toString().take(8)}"
                cancelFlags[itemId] = AtomicBoolean(false)
                val queued = TransferItem(
                    id = itemId,
                    fileName = file.name,
                    mimeType = file.mimeType,
                    totalBytes = file.sizeBytes,
                    direction = TransferDirection.SENDING,
                    status = TransferStatus.QUEUED,
                    category = file.category,
                    peerName = peerName,
                    savedUri = file.uri,
                    savedPath = file.apkPath
                )
                _state.update { it.copy(activeTransfers = it.activeTransfers + queued) }
                channel.send(file.copy(id = itemId))
            }
        }
    }

    fun acceptIncomingConnection() {
        pendingApproval?.complete(true)
        pendingApproval = null
        _state.update { it.copy(incomingRequest = null) }
    }

    fun rejectIncomingConnection() {
        pendingApproval?.complete(false)
        pendingApproval = null
        _state.update { it.copy(incomingRequest = null) }
    }

    fun disconnect() {
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = true)
                _state.update {
                    it.copy(
                        connectionState = ConnectionState.IDLE,
                        connectedPeer = null,
                        localQrPayload = null,
                        statusMessage = "সংযোগ বিচ্ছিন্ন করা হয়েছে",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun disconnectAndRestartRadar(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = true)
                startPureRadarLocked(safeName)
            }
        }
    }

    fun release() {
        connectJob?.cancel()
        acceptJob?.cancel()
        readerJob?.cancel()
        writerJob?.cancel()
        radar.stop()
        nsdRadar.release()
        safeCloseSocket(activeSocket)
        activeSocket = null
        activeIn = null
        activeOut = null
        safeCloseServer(serverSocket)
        serverSocket = null
        sendChannel?.close()
        sendChannel = null
        networkHelper.stopLocalNetworkObserver()
        networkHelper.stopLocalOnlyHotspot()
        networkHelper.disconnectHotspotClient()
        wifiDirect.release()
        TransferForegroundService.stop(appContext)
        scope.cancel()
    }

    private fun launchAcceptLoop(
        server: ServerSocket,
        localName: String,
        expectedToken: String,
        mode: ConnectionMode
    ) {
        acceptJob?.cancel()
        acceptJob = scope.launch {
            try {
                while (isActive && !server.isClosed) {
                    val client = server.accept()
                    configureSocket(client)
                    runCatching { client.soTimeout = HANDSHAKE_TIMEOUT_MS }

                    val inStream = DataInputStream(BufferedInputStream(client.getInputStream(), STREAM_BUFFER_BYTES))
                    val outStream = DataOutputStream(BufferedOutputStream(client.getOutputStream(), STREAM_BUFFER_BYTES))

                    val magic: Int
                    val frameType: Int
                    val clientToken: String
                    val peerName: String
                    try {
                        magic = inStream.readInt()
                        frameType = inStream.readByte().toInt()
                        if (magic != PROTOCOL_MAGIC || frameType != FRAME_HELLO) {
                            safeCloseSocket(client)
                            continue
                        }
                        clientToken = inStream.readUTF()
                        peerName = inStream.readUTF()
                    } catch (_: Exception) {
                        safeCloseSocket(client)
                        continue
                    }

                    val peerIp = client.inetAddress?.hostAddress ?: "Peer"
                    val tokenValid = clientToken == expectedToken

                    val approved = if (mode == ConnectionMode.LAN || mode == ConnectionMode.WIFI_DIRECT) {
                        if (clientToken.isBlank()) {
                            false
                        } else {
                            val deferred = CompletableDeferred<Boolean>()
                            pendingApproval?.complete(false)
                            pendingApproval = deferred
                            _state.update {
                                it.copy(
                                    incomingRequest = IncomingConnectionRequest(
                                        deviceName = peerName.ifBlank { "অন্য ফোন" },
                                        ipAddress = peerIp,
                                        mode = mode
                                    )
                                )
                            }
                            onIncomingRequestSound()
                            val decision = withTimeoutOrNull(35_000L) { deferred.await() } ?: false
                            pendingApproval = null
                            _state.update { it.copy(incomingRequest = null) }
                            decision
                        }
                    } else if (!tokenValid) {
                        false
                    } else {
                        true
                    }

                    outStream.writeInt(PROTOCOL_MAGIC)
                    outStream.writeByte(FRAME_HELLO_ACK)
                    outStream.writeBoolean(approved)
                    outStream.writeUTF(localName)
                    outStream.flush()

                    if (!approved) {
                        safeCloseSocket(client)
                        continue
                    }
                    runCatching { client.soTimeout = 0 }
                    val peer = PeerInfo(
                        deviceName = peerName.ifBlank { "অন্য ফোন" },
                        ipAddress = peerIp,
                        mode = mode
                    )

                    sessionMutex.withLock {
                        safeCloseServer(server)
                        if (serverSocket === server) serverSocket = null
                        radar.stop()
                        nsdRadar.stop()
                        activateConnectedSessionLocked(client, inStream, outStream, peer)
                    }
                    break
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
        }
    }

    private fun activateConnectedSessionLocked(
        socket: Socket,
        inStream: DataInputStream,
        outStream: DataOutputStream,
        peer: PeerInfo
    ) {
        wifiDirect.stopDiscovery()
        activeSocket = socket
        activeIn = inStream
        activeOut = outStream

        val channel = Channel<PickableFile>(Channel.UNLIMITED)
        sendChannel = channel

        _state.update {
            it.copy(
                connectionState = ConnectionState.CONNECTED,
                connectedPeer = peer,
                statusMessage = "${peer.deviceName}-এর সাথে সংযুক্ত",
                errorMessage = null
            )
        }

        onConnectedSound()

        TransferForegroundService.start(
            appContext,
            title = "ঝলক সংযুক্ত · ${peer.deviceName}",
            text = "হাইপার-অফলাইন ফাইল শেয়ারিং প্রস্তুত"
        )

        readerJob = scope.launch { runReaderLoop(inStream, peer) }
        writerJob = scope.launch { runWriterLoop(channel, outStream) }
    }

    private suspend fun runWriterLoop(
        channel: Channel<PickableFile>,
        outStream: DataOutputStream
    ) {
        try {
            for (file in channel) {
                val bufSize = chunkSizeBytes.coerceIn(256 * 1024, 2 * 1024 * 1024)
                val buffer = ByteArray(bufSize)
                sendSingleFile(file, outStream, buffer)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            handleConnectionLost("পাঠানোর সময় সংযোগ বিচ্ছিন্ন হয়েছে: ${e.message ?: ""}")
        }
    }

    private suspend fun sendSingleFile(
        file: PickableFile,
        outStream: DataOutputStream,
        buffer: ByteArray
    ) {
        val itemId = file.id
        val cancelled = cancelFlags[itemId] ?: AtomicBoolean(false)
        if (cancelled.get()) return

        var inputStream: InputStream? = null
        try {
            inputStream = openPickableInputStream(file)
                ?: throw IOException("ফাইলটি পড়া যাচ্ছে না: ${file.name}")

            val totalSize = resolveActualSize(file)
            updateActiveTransfer(itemId) {
                it.copy(totalBytes = totalSize, status = TransferStatus.IN_PROGRESS)
            }

            TransferForegroundService.start(
                appContext,
                title = "পাঠানো হচ্ছে: ${file.name}",
                text = "হাইপার-স্পিড অফলাইন স্ট্রিমিং চলছে…"
            )

            writeMutex.withLock {
                outStream.writeInt(PROTOCOL_MAGIC)
                outStream.writeByte(FRAME_FILE_HEADER)
                outStream.writeUTF(itemId)
                outStream.writeUTF(file.name)
                outStream.writeUTF(file.mimeType.ifBlank { "application/octet-stream" })
                outStream.writeLong(totalSize)
                outStream.flush()
            }

            val crc = CRC32()
            var sentBytes = 0L
            val startTimeNs = System.nanoTime()
            var lastUiTimeNs = startTimeNs
            var windowBytes = 0L

            while (true) {
                if (cancelled.get()) {
                    runCatching {
                        writeMutex.withLock {
                            outStream.writeInt(PROTOCOL_MAGIC)
                            outStream.writeByte(FRAME_CANCEL)
                            outStream.writeUTF(itemId)
                            outStream.flush()
                        }
                    }
                    return
                }
                val read = inputStream.read(buffer)
                if (read <= 0) break

                crc.update(buffer, 0, read)
                writeMutex.withLock {
                    outStream.writeInt(PROTOCOL_MAGIC)
                    outStream.writeByte(FRAME_FILE_CHUNK)
                    outStream.writeInt(read)
                    outStream.write(buffer, 0, read)
                }

                sentBytes += read
                windowBytes += read
                bytesInSecond.addAndGet(read.toLong())

                val nowNs = System.nanoTime()
                val deltaNs = nowNs - lastUiTimeNs
                if (deltaNs >= PROGRESS_THROTTLE_NS) {
                    val speed = ((windowBytes.toDouble() * 1_000_000_000.0) / deltaNs.coerceAtLeast(1L).toDouble())
                        .toLong().coerceAtLeast(0L)
                    lastUiTimeNs = nowNs
                    windowBytes = 0L
                    updateActiveTransfer(itemId) {
                        it.copy(transferredBytes = sentBytes, speedBytesPerSec = speed)
                    }
                    _state.update { snap ->
                        snap.copy(peakSpeedBytesPerSec = maxOf(snap.peakSpeedBytesPerSec, speed))
                    }
                }
            }

            writeMutex.withLock {
                outStream.writeInt(PROTOCOL_MAGIC)
                outStream.writeByte(FRAME_FILE_END)
                outStream.writeLong(crc.value)
                outStream.flush()
            }

            val elapsedNs = (System.nanoTime() - startTimeNs).coerceAtLeast(1L)
            val avgSpeed = ((sentBytes.toDouble() * 1_000_000_000.0) / elapsedNs.toDouble())
                .toLong().coerceAtLeast(0L)
            completeTransfer(
                itemId = itemId,
                transferred = sentBytes,
                speed = avgSpeed,
                savedUri = file.uri,
                savedPath = file.apkPath,
                checksumCrc = crc.value,
                isSending = true
            )
            onTransferCompleteSound()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (!cancelled.get()) {
                failTransfer(itemId, e.message ?: "পাঠানো ব্যর্থ হয়েছে")
            }
            if (e is IOException) throw e
        } finally {
            cancelFlags.remove(itemId)
            runCatching { inputStream?.close() }
        }
    }

    private suspend fun runReaderLoop(inStream: DataInputStream, peer: PeerInfo) {
        var currentItemId: String? = null
        var currentFileName = ""
        var currentMime = "application/octet-stream"
        var currentTotalBytes = 0L
        var currentReceivedBytes = 0L
        var currentOutput: OutputStream? = null
        var currentTarget: SavedFileTarget? = null
        var currentCrc: CRC32? = null
        var currentAborted = false
        var startTimeNs = 0L
        var lastUiTimeNs = 0L
        var windowBytes = 0L
        var chunkBuf = ByteArray(ChunkSizeOption.MB_1.bytes)

        try {
            while (scope.isActive) {
                val magic = inStream.readInt()
                if (magic != PROTOCOL_MAGIC) {
                    throw IOException("প্রোটোকল ফ্রেম মেলেনি")
                }
                when (val frameType = inStream.readByte().toInt()) {
                    FRAME_FILE_HEADER -> {
                        // Clean up any unfinished previous file before starting a new one
                        if (currentOutput != null || currentTarget != null) {
                            runCatching { currentOutput?.close() }
                            currentOutput = null
                            currentTarget?.let { deleteIncompleteTarget(it) }
                            currentTarget = null
                            currentItemId?.let { oldId ->
                                cancelFlags.remove(oldId)
                                failTransfer(oldId, "পূর্ববর্তী ফাইল অসম্পূর্ণ ছিল")
                            }
                            currentItemId = null
                        }

                        val remoteId = inStream.readUTF()
                        currentFileName = inStream.readUTF()
                        currentMime = inStream.readUTF()
                        currentTotalBytes = inStream.readLong()
                        if (currentTotalBytes < 0L) {
                            throw IOException("অবৈধ ফাইল সাইজ: $currentTotalBytes")
                        }
                        currentReceivedBytes = 0L
                        currentAborted = false
                        currentCrc = CRC32()
                        startTimeNs = System.nanoTime()
                        lastUiTimeNs = startTimeNs
                        windowBytes = 0L

                        val localId = "rx_${remoteId}_${System.currentTimeMillis() % 10000}"
                        currentItemId = localId
                        cancelFlags[localId] = AtomicBoolean(false)

                        val target = createDestinationOutput(currentFileName, currentMime)
                        currentTarget = target
                        currentOutput = BufferedOutputStream(target.outputStream, STREAM_BUFFER_BYTES)

                        val rxItem = TransferItem(
                            id = localId,
                            fileName = currentFileName,
                            mimeType = currentMime,
                            totalBytes = currentTotalBytes,
                            direction = TransferDirection.RECEIVING,
                            status = TransferStatus.IN_PROGRESS,
                            category = FileCategory.from(currentMime, currentFileName),
                            peerName = peer.deviceName
                        )
                        _state.update { it.copy(activeTransfers = it.activeTransfers + rxItem) }
                        TransferForegroundService.start(
                            appContext,
                            title = "রিসিভ হচ্ছে: $currentFileName",
                            text = "${peer.deviceName} থেকে ফাইল আসছে…"
                        )
                    }

                    FRAME_FILE_CHUNK -> {
                        val length = inStream.readInt()
                        if (length < 0 || length > MAX_CHUNK_BYTES) {
                            throw IOException("অবৈধ চাঙ্ক সাইজ: $length")
                        }
                        if (chunkBuf.size < length) {
                            chunkBuf = ByteArray(length)
                        }
                        inStream.readFully(chunkBuf, 0, length)

                        val itemId = currentItemId
                        if (itemId != null && cancelFlags[itemId]?.get() == true) {
                            if (!currentAborted) {
                                currentAborted = true
                                runCatching { currentOutput?.close() }
                                currentOutput = null
                                currentTarget?.let { deleteIncompleteTarget(it) }
                                currentTarget = null
                            }
                            continue
                        }
                        if (currentAborted) continue

                        currentOutput?.write(chunkBuf, 0, length)
                        currentCrc?.update(chunkBuf, 0, length)
                        currentReceivedBytes += length
                        windowBytes += length
                        bytesInSecond.addAndGet(length.toLong())

                        val nowNs = System.nanoTime()
                        val deltaNs = nowNs - lastUiTimeNs
                        if (itemId != null && deltaNs >= PROGRESS_THROTTLE_NS) {
                            val speed = ((windowBytes.toDouble() * 1_000_000_000.0) / deltaNs.coerceAtLeast(1L).toDouble())
                                .toLong().coerceAtLeast(0L)
                            lastUiTimeNs = nowNs
                            windowBytes = 0L
                            updateActiveTransfer(itemId) {
                                it.copy(transferredBytes = currentReceivedBytes, speedBytesPerSec = speed)
                            }
                            _state.update { snap ->
                                snap.copy(peakSpeedBytesPerSec = maxOf(snap.peakSpeedBytesPerSec, speed))
                            }
                        }
                    }

                    FRAME_FILE_END -> {
                        val expectedCrc = inStream.readLong()
                        runCatching { currentOutput?.flush() }
                        runCatching { currentOutput?.close() }
                        currentOutput = null

                        val actualCrc = currentCrc?.value ?: 0L
                        val target = currentTarget
                        currentTarget = null
                        val itemId = currentItemId
                        currentItemId = null
                        val wasAborted = currentAborted
                        currentAborted = false

                        if (itemId != null) {
                            val cancelledLocally = wasAborted || cancelFlags[itemId]?.get() == true
                            cancelFlags.remove(itemId)
                            if (cancelledLocally) {
                                target?.let { deleteIncompleteTarget(it) }
                            } else if (actualCrc == expectedCrc || currentTotalBytes == 0L) {
                                if (target != null) {
                                    finalizeDestinationOutput(target)
                                }
                                val elapsedNs = (System.nanoTime() - startTimeNs).coerceAtLeast(1L)
                                val avgSpeed = ((currentReceivedBytes.toDouble() * 1_000_000_000.0) / elapsedNs.toDouble())
                                    .toLong().coerceAtLeast(0L)
                                completeTransfer(
                                    itemId = itemId,
                                    transferred = currentReceivedBytes,
                                    speed = avgSpeed,
                                    savedUri = target?.uri,
                                    savedPath = target?.localPath,
                                    checksumCrc = actualCrc,
                                    isSending = false
                                )
                                onTransferCompleteSound()
                            } else {
                                target?.let { deleteIncompleteTarget(it) }
                                failTransfer(itemId, "ফাইল চেকসাম মেলেনি")
                            }
                        } else {
                            target?.let { deleteIncompleteTarget(it) }
                        }
                    }

                    FRAME_CANCEL -> {
                        val remoteCancelledId = inStream.readUTF()
                        // If this device is the sender, abort matching outgoing transfer
                        cancelFlags[remoteCancelledId]?.set(true)
                        // If this device is the receiver, abort and delete incomplete target
                        val itemId = currentItemId
                        if (itemId != null && itemId.contains(remoteCancelledId)) {
                            runCatching { currentOutput?.close() }
                            currentOutput = null
                            currentTarget?.let { deleteIncompleteTarget(it) }
                            currentTarget = null
                            currentItemId = null
                            currentAborted = false
                            cancelFlags.remove(itemId)
                            _state.update { snap ->
                                snap.copy(activeTransfers = snap.activeTransfers.filterNot { it.id == itemId })
                            }
                        }
                    }

                    FRAME_TEXT_DROP -> {
                        val senderName = inStream.readUTF()
                        val droppedText = inStream.readUTF()
                        val msg = TextDropMessage(
                            text = droppedText,
                            senderName = senderName.ifBlank { peer.deviceName },
                            isFromSelf = false
                        )
                        _state.update { snap ->
                            snap.copy(recentTextDrops = (listOf(msg) + snap.recentTextDrops).take(MAX_TEXT_DROPS))
                        }
                        onTransferCompleteSound()
                    }

                    FRAME_DISCONNECT -> {
                        handleConnectionLost("${peer.deviceName} সংযোগ বিচ্ছিন্ন করেছে")
                        break
                    }

                    FRAME_PING -> Unit

                    else -> throw IOException("অজানা ফ্রেম টাইপ: $frameType")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: EOFException) {
            runCatching { currentOutput?.close() }
            currentOutput = null
            currentTarget?.let { deleteIncompleteTarget(it) }
            currentTarget = null
            currentItemId?.let { itemId ->
                cancelFlags.remove(itemId)
                failTransfer(itemId, "রিসিভ অসম্পূর্ণ: সংযোগ শেষ হয়েছে")
            }
            currentItemId = null
            handleConnectionLost("${peer.deviceName}-এর সাথে সংযোগ শেষ হয়েছে")
        } catch (e: Exception) {
            runCatching { currentOutput?.close() }
            currentOutput = null
            currentTarget?.let { deleteIncompleteTarget(it) }
            currentTarget = null
            val itemId = currentItemId
            if (itemId != null) {
                cancelFlags.remove(itemId)
                failTransfer(itemId, "রিসিভ অসম্পূর্ণ: ${e.message ?: ""}")
            }
            currentItemId = null
            handleConnectionLost("সংযোগ বিচ্ছিন্ন হয়েছে")
        } finally {
            runCatching { currentOutput?.close() }
            currentTarget?.let { deleteIncompleteTarget(it) }
        }
    }

    private fun handleConnectionLost(reason: String) {
        scope.launch {
            sessionMutex.withLock {
                if (_state.value.connectionState == ConnectionState.CONNECTED) {
                    teardownLocked(sendDisconnectFrame = false)
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.IDLE,
                            connectedPeer = null,
                            statusMessage = reason
                        )
                    }
                }
            }
        }
    }

    private suspend fun teardownLocked(sendDisconnectFrame: Boolean) {
        if (sendDisconnectFrame) {
            runCatching {
                activeOut?.let { out ->
                    withTimeoutOrNull(800L) {
                        writeMutex.withLock {
                            out.writeInt(PROTOCOL_MAGIC)
                            out.writeByte(FRAME_DISCONNECT)
                            out.flush()
                        }
                    }
                }
            }
        }

        radar.stop()
        nsdRadar.stop()
        wifiDirect.stopDiscovery()
        acceptJob?.cancel()
        acceptJob = null
        readerJob?.cancel()
        readerJob = null
        writerJob?.cancel()
        writerJob = null

        sendChannel?.close()
        sendChannel = null

        safeCloseSocket(activeSocket)
        activeSocket = null
        activeIn = null
        activeOut = null

        safeCloseServer(serverSocket)
        serverSocket = null
        activeLocalIp = null
        activeLocalPort = 0

        val leftover = _state.value.activeTransfers
        if (leftover.isNotEmpty()) {
            val now = System.currentTimeMillis()
            _state.update { it.copy(activeTransfers = emptyList()) }
            leftover.forEach { item ->
                val cancelled = item.copy(
                    status = TransferStatus.CANCELLED,
                    errorMessage = "সংযোগ বিচ্ছিন্ন হয়েছে",
                    timestampMs = now
                )
                scope.launch { vault.addRecord(cancelled) }
            }
        }
        cancelFlags.clear()

        networkHelper.stopLocalOnlyHotspot()
        wifiDirect.disconnectGroup()
        networkHelper.disconnectHotspotClient()
        TransferForegroundService.stop(appContext)
    }

    private suspend fun awaitHotspotNetwork(ssid: String, passphrase: String): Network =
        suspendCancellableCoroutine { cont ->
            networkHelper.connectToHotspot(
                ssid = ssid,
                passphrase = passphrase,
                onConnected = { net -> if (cont.isActive) cont.resume(net) },
                onFailed = { err -> if (cont.isActive) cont.resumeWithException(IOException(err)) }
            )
            cont.invokeOnCancellation { networkHelper.disconnectHotspotClient() }
        }

    private fun openClientSocket(ip: String, port: Int, network: Network?): Socket {
        val socket = network?.socketFactory?.createSocket() ?: Socket()
        socket.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)
        return socket
    }

    private fun configureSocket(socket: Socket) {
        runCatching {
            socket.tcpNoDelay = true
            socket.sendBufferSize = SOCKET_BUFFER_BYTES
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
            socket.trafficClass = TRAFFIC_CLASS_LOW_DELAY
            socket.keepAlive = true
        }
    }

    private fun writeHelloFrame(out: DataOutputStream, token: String, deviceName: String) {
        out.writeInt(PROTOCOL_MAGIC)
        out.writeByte(FRAME_HELLO)
        out.writeUTF(token)
        out.writeUTF(deviceName)
        out.flush()
    }

    private fun openPickableInputStream(file: PickableFile): InputStream? {
        if (!file.apkPath.isNullOrBlank()) {
            val f = File(file.apkPath)
            if (f.exists() && f.canRead()) {
                return BufferedInputStream(FileInputStream(f), STREAM_BUFFER_BYTES)
            }
        }
        val raw = appContext.contentResolver.openInputStream(file.uri) ?: return null
        return BufferedInputStream(raw, STREAM_BUFFER_BYTES)
    }

    private fun resolveActualSize(file: PickableFile): Long {
        if (file.sizeBytes > 0L) return file.sizeBytes
        if (!file.apkPath.isNullOrBlank()) {
            val f = File(file.apkPath)
            if (f.exists()) return f.length()
        }
        return runCatching {
            appContext.contentResolver.openAssetFileDescriptor(file.uri, "r")?.use { it.length }
                ?.takeIf { it > 0L } ?: 0L
        }.getOrDefault(0L)
    }

    private data class SavedFileTarget(
        val uri: Uri,
        val outputStream: OutputStream,
        val isMediaStorePending: Boolean,
        val localPath: String? = null
    )

    private fun sanitizeFileName(rawName: String): String {
        var name = rawName
            .replace(Regex("""[\u0000-\u001F\u007F]"""), "")
            .replace(Regex("""[/\\:*?"<>|]"""), "_")
            .trim()
            .trimStart('.')
        if (name.isBlank() || name == "." || name == "..") {
            return "jholok_${System.currentTimeMillis()}"
        }
        val bytes = name.toByteArray(Charsets.UTF_8)
        if (bytes.size > 200) {
            val dot = name.lastIndexOf('.')
            val ext = if (dot > 0 && dot >= name.length - 16) name.substring(dot) else ""
            val extBytes = ext.toByteArray(Charsets.UTF_8).size
            val budget = (200 - extBytes).coerceAtLeast(16)
            val base = if (dot > 0 && ext.isNotEmpty()) name.substring(0, dot) else name
            val sb = StringBuilder()
            var used = 0
            for (ch in base) {
                val len = ch.toString().toByteArray(Charsets.UTF_8).size
                if (used + len > budget) break
                sb.append(ch)
                used += len
            }
            name = sb.toString().ifBlank { "jholok_${System.currentTimeMillis()}" } + ext
        }
        return name
    }

    private fun createDestinationOutput(fileName: String, mimeType: String): SavedFileTarget {
        val cleanName = sanitizeFileName(fileName)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val lowerMime = mimeType.lowercase()
            val (collection, relPath) = when {
                autoSaveToGallery && lowerMime.startsWith("image/") ->
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_PICTURES}/Jholok"
                autoSaveToGallery && lowerMime.startsWith("video/") ->
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MOVIES}/Jholok"
                autoSaveToGallery && lowerMime.startsWith("audio/") ->
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_MUSIC}/Jholok"
                else ->
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/Jholok"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(collection, values)
                ?: throw IOException("ফাইল সেভ করার জায়গা তৈরি করা যায়নি")
            val os = resolver.openOutputStream(uri)
                ?: run {
                    runCatching { resolver.delete(uri, null, null) }
                    throw IOException("ফাইল লেখার স্ট্রিম খোলা যায়নি")
                }
            return SavedFileTarget(uri = uri, outputStream = os, isMediaStorePending = true)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Jholok"
            )
            if (!dir.exists()) dir.mkdirs()
            val outFile = uniqueFile(dir, cleanName)
            val dirPrefix = dir.canonicalPath + File.separator
            if (!outFile.canonicalPath.startsWith(dirPrefix)) {
                throw IOException("অবৈধ ফাইল পাথ শনাক্ত হয়েছে")
            }
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                outFile
            )
            return SavedFileTarget(
                uri = uri,
                outputStream = FileOutputStream(outFile),
                isMediaStorePending = false,
                localPath = outFile.absolutePath
            )
        }
    }

    private fun deleteIncompleteTarget(target: SavedFileTarget) {
        if (target.isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { appContext.contentResolver.delete(target.uri, null, null) }
        } else {
            target.localPath?.let { path ->
                runCatching { File(path).delete() }
            }
        }
    }

    private fun finalizeDestinationOutput(target: SavedFileTarget) {
        if (target.isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                appContext.contentResolver.update(target.uri, values, null, null)
            }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$idx$ext")
            idx++
        }
        return candidate
    }

    private fun updateActiveTransfer(itemId: String, transform: (TransferItem) -> TransferItem) {
        _state.update { snap ->
            snap.copy(
                activeTransfers = snap.activeTransfers.map { item ->
                    if (item.id == itemId) transform(item) else item
                }
            )
        }
    }

    private fun completeTransfer(
        itemId: String,
        transferred: Long,
        speed: Long,
        savedUri: Uri?,
        savedPath: String?,
        checksumCrc: Long,
        isSending: Boolean
    ) {
        val current = _state.value.activeTransfers.firstOrNull { it.id == itemId }
        val finished = current?.copy(
            transferredBytes = transferred,
            totalBytes = maxOf(current.totalBytes, transferred),
            speedBytesPerSec = speed,
            status = TransferStatus.COMPLETED,
            savedUri = savedUri ?: current.savedUri,
            savedPath = savedPath ?: current.savedPath,
            checksumCrc = checksumCrc,
            timestampMs = System.currentTimeMillis()
        )

        _state.update { snap ->
            snap.copy(
                activeTransfers = snap.activeTransfers.filterNot { it.id == itemId },
                totalBytesSent = if (isSending) snap.totalBytesSent + transferred else snap.totalBytesSent,
                totalBytesReceived = if (!isSending) snap.totalBytesReceived + transferred else snap.totalBytesReceived,
                peakSpeedBytesPerSec = maxOf(snap.peakSpeedBytesPerSec, speed)
            )
        }

        if (finished != null) {
            scope.launch { vault.addRecord(finished) }
        }
    }

    private fun failTransfer(itemId: String, error: String) {
        val current = _state.value.activeTransfers.firstOrNull { it.id == itemId }
        val failed = current?.copy(
            status = TransferStatus.FAILED,
            errorMessage = error,
            timestampMs = System.currentTimeMillis()
        )
        _state.update { snap ->
            snap.copy(activeTransfers = snap.activeTransfers.filterNot { it.id == itemId })
        }
        if (failed != null) {
            scope.launch { vault.addRecord(failed) }
        }
    }

    private fun safeCloseSocket(socket: Socket?) {
        runCatching { socket?.close() }
    }

    private fun safeCloseServer(server: ServerSocket?) {
        runCatching { server?.close() }
    }

    private fun generateToken(length: Int): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = SecureRandom()
        return buildString(length) { repeat(length) { append(chars[rnd.nextInt(chars.length)]) } }
    }

    companion object {
        private const val PROTOCOL_MAGIC = 0x4A484C4B // "JHLK"
        private const val FRAME_HELLO = 1
        private const val FRAME_HELLO_ACK = 2
        private const val FRAME_FILE_HEADER = 3
        private const val FRAME_FILE_CHUNK = 4
        private const val FRAME_FILE_END = 5
        private const val FRAME_DISCONNECT = 6
        private const val FRAME_PING = 7
        private const val FRAME_CANCEL = 8
        private const val FRAME_TEXT_DROP = 9

        private const val SOCKET_BUFFER_BYTES = 8 * 1024 * 1024 // 8 MB TCP socket buffer
        private const val STREAM_BUFFER_BYTES = 1024 * 1024     // 1 MB buffered stream
        private const val MAX_CHUNK_BYTES = 4 * 1024 * 1024
        private const val MAX_UTF8_FRAME_BYTES = 65_535
        private const val TRAFFIC_CLASS_LOW_DELAY = 0x10
        private const val PREFERRED_LAN_PORT = 49224
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val CONNECT_WAIT_APPROVAL_MS = 40_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val PROGRESS_THROTTLE_NS = 100_000_000L
        private const val SPEED_RING_CAPACITY = 28
        private const val MAX_TEXT_DROPS = 40
        private const val TOKEN_LENGTH = 8
        private const val P2P_SHARED_TOKEN = "jholok-p2p-v1"
    }
}
