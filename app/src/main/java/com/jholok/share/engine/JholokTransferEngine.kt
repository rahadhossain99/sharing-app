package com.jholok.share.engine

import android.content.ContentValues
import android.content.Context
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
import com.jholok.share.model.IncomingConnectionRequest
import com.jholok.share.model.NearbyPeer
import com.jholok.share.model.PeerInfo
import com.jholok.share.model.PickableFile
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
    private val radar = OfflineRadarDiscovery(appContext, networkHelper, scope)
    private val nsdRadar = NsdRadarDiscovery(appContext)
    private val wifiDirect = WifiDirectRadarEngine(
        context = appContext,
        scope = scope,
        onWifiStateChanged = { wifiOn ->
            val snap = _state.value
            if (snap.connectionState == ConnectionState.WAITING_FOR_SCAN ||
                snap.connectionState == ConnectionState.IDLE
            ) {
                if (wifiOn) {
                    ensureRadarActive(snap.localDeviceName)
                } else {
                    _state.update {
                        it.copy(
                            isWifiEnabled = false,
                            isLanReady = false,
                            hasRadarPermission = networkHelper.hasRadarPermission(),
                            needsLocationForRadar = networkHelper.needsLocationToggleForRadar()
                        )
                    }
                }
            }
        },
        onGroupFormed = { isGroupOwner, groupOwnerIp ->
            onWifiDirectGroupFormed(isGroupOwner, groupOwnerIp)
        },
        onGroupDisconnected = {
            if (_state.value.connectedPeer?.mode == ConnectionMode.WIFI_DIRECT) {
                handleConnectionLost("Wi-Fi Direct সংযোগ বিচ্ছিন্ন হয়েছে")
            }
        }
    )

    private val _state = MutableStateFlow(
        EngineSnapshot(
            isWifiEnabled = networkHelper.isWifiSwitchOn(),
            hasRadarPermission = networkHelper.hasRadarPermission(),
            needsLocationForRadar = networkHelper.needsLocationToggleForRadar()
        )
    )
    val state: StateFlow<EngineSnapshot> = _state.asStateFlow()

    private val writeMutex = Mutex()
    private val sessionMutex = Mutex()
    private val bytesInSecond = AtomicLong(0L)
    private val connectAttemptId = AtomicLong(0L)
    private val speedRing = ArrayDeque<Long>(SPEED_RING_CAPACITY)
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    @Volatile private var localDeviceId: String = generateToken(10)
    @Volatile private var activeLocalIp: String? = null
    @Volatile private var activeLocalPort: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var pendingConnectSocket: Socket? = null
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeOut: DataOutputStream? = null
    @Volatile private var activeIn: DataInputStream? = null
    @Volatile private var currentMode: ConnectionMode = ConnectionMode.LAN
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
        // Collect & strictly deduplicate NSD + UDP LAN + Wi-Fi Direct DNS-SD peers (1 card per physical phone!)
        scope.launch {
            combine(
                nsdRadar.peers,
                radar.peers,
                wifiDirect.peers,
                wifiDirect.isWifiEnabled
            ) { nsdPeers, udpPeers, p2pPeers, wifiOn ->
                val selfId = localDeviceId
                val selfIp = activeLocalIp

                // Step 1: Merge NSD + UDP keeping one entry per token
                val byToken = LinkedHashMap<String, NearbyPeer>()
                (nsdPeers + udpPeers).forEach { peer ->
                    if (peer.token == selfId) return@forEach
                    if (!selfIp.isNullOrBlank() && peer.ip == selfIp) return@forEach
                    byToken[peer.token] = peer.forUi()
                }

                // Step 2: Further deduplicate LAN peers by IP
                val byIp = LinkedHashMap<String, NearbyPeer>()
                byToken.values.forEach { peer ->
                    val key = peer.ip.ifBlank { peer.token }
                    if (!byIp.containsKey(key)) {
                        byIp[key] = peer
                    }
                }

                // Step 3: Add Wi-Fi Direct peers only if not already visible over LAN (by token or name)
                val lanTokens = byIp.values.map { it.token }.toSet()
                val lanNames = byIp.values.map { it.deviceName.trim().lowercase() }.toSet()
                val seenP2pKeys = HashSet<String>()
                val uniqueP2p = p2pPeers.map { it.forUi() }.filter { peer ->
                    if (peer.token == selfId || peer.token in lanTokens) return@filter false
                    val normName = peer.deviceName.trim().lowercase()
                    if (normName in lanNames) return@filter false
                    val macKey = peer.macAddress?.lowercase().orEmpty().ifBlank { normName }
                    seenP2pKeys.add(macKey)
                }

                // Stable sort: LAN first -> Verified Jholok Wi-Fi Direct -> Other Wi-Fi Direct -> Name
                val merged = (byIp.values + uniqueP2p).sortedWith(
                    compareBy<NearbyPeer> { it.mode != ConnectionMode.LAN }
                        .thenByDescending { it.isJholokVerified }
                        .thenBy { it.deviceName.lowercase() }
                )
                merged to wifiOn
            }.collect { (merged, wifiOn) ->
                val snap = _state.value
                if (snap.nearbyPeers != merged || snap.isWifiEnabled != wifiOn) {
                    _state.update { it.copy(nearbyPeers = merged, isWifiEnabled = wifiOn) }
                }
            }
        }
        // 1-second speed ring sampler — runs ZERO state updates while idle to keep UI buttery 120fps!
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(1_000L)
                val snap = _state.value
                val delta = bytesInSecond.getAndSet(0L)
                if (delta == 0L && snap.activeTransfers.isEmpty() && snap.currentSpeedBytesPerSec == 0L) {
                    continue
                }
                val samples = synchronized(speedRing) {
                    if (speedRing.size >= SPEED_RING_CAPACITY) speedRing.removeFirst()
                    speedRing.addLast(delta)
                    speedRing.toList()
                }
                _state.update { current ->
                    current.copy(
                        speedSamples = samples,
                        currentSpeedBytesPerSec = delta,
                        peakSpeedBytesPerSec = maxOf(current.peakSpeedBytesPerSec, delta)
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
        if (clean.isNotEmpty()) {
            localDeviceId = clean
            wifiDirect.updateIdentity(_state.value.localDeviceName, clean)
        }
    }

    fun updateDeviceName(name: String) {
        val safeName = name.trim().ifEmpty { Build.MODEL ?: "Android" }
        _state.update { snapshot ->
            val ip = activeLocalIp
            val port = activeLocalPort
            if (!ip.isNullOrBlank() && port > 0) {
                radar.updateBeacon(
                    OfflineRadarDiscovery.AdvertisedBeacon(
                        deviceName = safeName,
                        ip = ip,
                        tcpPort = port,
                        token = localDeviceId,
                        mode = ConnectionMode.LAN
                    )
                )
                nsdRadar.start(safeName, port, localDeviceId)
            }
            wifiDirect.updateIdentity(safeName, localDeviceId)
            snapshot.copy(localDeviceName = safeName)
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
     * Only starts/restarts radar if needed (runs IP check off main thread and avoids churning live sockets).
     * Also restarts Wi-Fi Direct discovery if it stopped (e.g. after a failed connect or enabling Location).
     */
    fun ensureRadarActive(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        scope.launch {
            sessionMutex.withLock {
                val snap = _state.value
                if (snap.connectionState == ConnectionState.CONNECTED ||
                    snap.connectionState == ConnectionState.CONNECTING
                ) return@withLock

                val wifiOn = wifiDirect.isWifiSwitchOn()
                val hasPerm = networkHelper.hasRadarPermission()
                val needsLoc = networkHelper.needsLocationToggleForRadar()
                val localIp = networkHelper.getLocalIpv4Address()
                val currentServer = serverSocket
                val lanMatches = if (!localIp.isNullOrBlank()) {
                    currentServer != null && !currentServer.isClosed && localIp == activeLocalIp
                } else {
                    currentServer == null && activeLocalIp == null
                }

                if (snap.connectionState == ConnectionState.WAITING_FOR_SCAN && lanMatches) {
                    val isLanReady = !localIp.isNullOrBlank()
                    if (snap.isWifiEnabled != wifiOn ||
                        snap.isLanReady != isLanReady ||
                        snap.hasRadarPermission != hasPerm ||
                        snap.needsLocationForRadar != needsLoc
                    ) {
                        _state.update {
                            it.copy(
                                isWifiEnabled = wifiOn,
                                isLanReady = isLanReady,
                                hasRadarPermission = hasPerm,
                                needsLocationForRadar = needsLoc
                            )
                        }
                    }
                    // Always ensure Wi-Fi Direct discovery is running (fixes dead scan after error or Location ON!)
                    if (wifiOn && hasPerm && !needsLoc) {
                        if (!wifiDirect.isDiscoveryHealthy()) {
                            wifiDirect.ensureDiscoveryRunning(safeName, localDeviceId)
                        } else {
                            wifiDirect.updateIdentity(safeName, localDeviceId)
                        }
                    }
                    return@withLock
                }
                teardownLocked(sendDisconnectFrame = false)
                startPureRadarLocked(safeName, preserveError = false)
            }
        }
    }

    /**
     * Instant, non-blocking cancellation of any outgoing LAN or Wi-Fi Direct connection request!
     *  1. Bumps connectAttemptId immediately so no stale callback or retry can ghost-connect.
     *  2. Closes pendingConnectSocket right away (unblocks Java Socket I/O & sends TCP FIN to receiver).
     *  3. Cancels Wi-Fi Direct invite/group and immediately restores UI to WAITING_FOR_SCAN.
     *  4. Keeps already-running LAN radar intact instead of wiping peers!
     */
    fun cancelOutgoingConnect(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectAttemptId.incrementAndGet()
        val pending = pendingConnectSocket
        pendingConnectSocket = null
        connectJob?.cancel()
        connectJob = null
        wifiDirect.cancelPendingConnect()

        // Close blocking socket immediately on IO so connect()/readInt() unblocks in <10ms
        if (pending != null) {
            scope.launch(Dispatchers.IO) { safeCloseSocket(pending) }
        }

        // Instant UI feedback — zero waiting on sessionMutex!
        _state.update { snap ->
            if (snap.connectionState == ConnectionState.CONNECTED) {
                snap
            } else {
                snap.copy(
                    connectionState = ConnectionState.WAITING_FOR_SCAN,
                    statusMessage = "কানেকশন অনুরোধ বাতিল করা হয়েছে",
                    errorMessage = null
                )
            }
        }

        // Ensure radar is healthy in the background (without needlessly wiping active LAN peers)
        scope.launch {
            sessionMutex.withLock {
                val snap = _state.value
                if (snap.connectionState == ConnectionState.CONNECTED ||
                    snap.connectionState == ConnectionState.CONNECTING
                ) return@withLock

                val localIp = networkHelper.getLocalIpv4Address()
                val lanAlreadyHealthy = if (!localIp.isNullOrBlank()) {
                    val srv = serverSocket
                    srv != null && !srv.isClosed && activeLocalIp == localIp
                } else {
                    serverSocket == null
                }

                if (lanAlreadyHealthy) {
                    wifiDirect.ensureDiscoveryRunning(safeName, localDeviceId)
                } else {
                    teardownLocked(sendDisconnectFrame = false)
                    startPureRadarLocked(safeName, preserveError = false)
                }
            }
        }
    }

    fun startPureRadar(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectAttemptId.incrementAndGet()
        val pending = pendingConnectSocket
        pendingConnectSocket = null
        connectJob?.cancel()
        connectJob = null
        if (pending != null) {
            scope.launch(Dispatchers.IO) { safeCloseSocket(pending) }
        }
        wifiDirect.cancelPendingConnect()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = false)
                startPureRadarLocked(safeName, preserveError = false)
            }
        }
    }

    private fun startPureRadarLocked(safeName: String, preserveError: Boolean = false) {
        val wifiOn = wifiDirect.isWifiSwitchOn()
        val hasPerm = networkHelper.hasRadarPermission()
        val needsLoc = networkHelper.needsLocationToggleForRadar()
        val localIp = if (wifiOn) networkHelper.getLocalIpv4Address() else null
        var lanBound = false

        // Always start Wi-Fi Direct Radar (works in an open field with ONLY Wi-Fi ON!)
        wifiDirect.startDiscovery(safeName, localDeviceId)

        // Also start fast LAN TCP + UDP/mDNS Radar if connected to any Wi-Fi/Hotspot (internet NOT required!)
        if (!localIp.isNullOrBlank()) {
            try {
                val server = openPreferredLanServer()
                serverSocket = server
                val port = server.localPort
                val token = localDeviceId
                activeLocalIp = localIp
                activeLocalPort = port
                currentMode = ConnectionMode.LAN
                lanBound = true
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

        _state.update {
            it.copy(
                localDeviceName = safeName,
                connectionState = ConnectionState.WAITING_FOR_SCAN,
                connectedPeer = null,
                isWifiEnabled = wifiOn,
                isLanReady = lanBound,
                hasRadarPermission = hasPerm,
                needsLocationForRadar = needsLoc,
                statusMessage = if (wifiOn) {
                    if (lanBound) "একই Wi-Fi + অফলাইন ডাইরেক্ট রাডার চালু আছে…"
                    else "অফলাইন ডাইরেক্ট রাডার চালু আছে (রাউটার ছাড়াই কাজ করবে)…"
                } else null,
                errorMessage = if (preserveError) it.errorMessage else null
            )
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
            val attemptId = connectAttemptId.incrementAndGet()
            connectJob?.cancel()
            currentMode = ConnectionMode.WIFI_DIRECT
            _state.update {
                it.copy(
                    localDeviceName = safeName,
                    connectionState = ConnectionState.CONNECTING,
                    statusMessage = "${peer.deviceName}-এ অফলাইন সিগন্যাল পাঠানো হচ্ছে… অন্য ফোনে এক্সেপ্ট করুন",
                    errorMessage = null
                )
            }
            wifiDirect.connectToPeer(
                macAddress = peer.macAddress,
                peerNameHint = peer.deviceName,
                onInitiated = {
                    if (attemptId != connectAttemptId.get()) return@connectToPeer
                    _state.update {
                        it.copy(statusMessage = "${peer.deviceName}-এ এক্সেপ্ট করার জন্য অপেক্ষা করছে…")
                    }
                    connectJob?.cancel()
                    connectJob = scope.launch {
                        delay(26_000L)
                        if (attemptId == connectAttemptId.get() &&
                            _state.value.connectionState == ConnectionState.CONNECTING &&
                            currentMode == ConnectionMode.WIFI_DIRECT
                        ) {
                            wifiDirect.cancelPendingConnect()
                            _state.update {
                                it.copy(
                                    connectionState = ConnectionState.WAITING_FOR_SCAN,
                                    errorMessage = "${peer.deviceName} থেকে সময়মতো সাড়া পাওয়া যায়নি। অন্য ফোনে ঝলক খোলা রেখে আবার ট্যাপ করুন।",
                                    statusMessage = null
                                )
                            }
                            ensureRadarActive(safeName)
                        }
                    }
                },
                onFailed = { err ->
                    if (attemptId != connectAttemptId.get()) return@connectToPeer
                    connectJob?.cancel()
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.WAITING_FOR_SCAN,
                            errorMessage = err,
                            statusMessage = null
                        )
                    }
                    ensureRadarActive(safeName)
                }
            )
            return
        }

        connectToLanPeer(peer, safeName)
    }

    private fun onWifiDirectGroupFormed(isGroupOwner: Boolean, groupOwnerIp: String) {
        val localName = _state.value.localDeviceName.ifBlank { Build.MODEL ?: "Android" }
        val attemptId = connectAttemptId.incrementAndGet()
        connectJob?.cancel()
        connectJob = scope.launch {
            if (_state.value.connectionState == ConnectionState.CONNECTED) return@launch

            // Briefly lock ONLY to stop LAN listeners and prepare P2P tunnel (NEVER hold mutex over I/O!)
            val goServer: ServerSocket? = sessionMutex.withLock {
                if (_state.value.connectionState == ConnectionState.CONNECTED ||
                    attemptId != connectAttemptId.get()
                ) return@launch
                radar.stop()
                nsdRadar.stop()
                safeCloseServer(serverSocket)
                serverSocket = null
                activeLocalIp = null
                activeLocalPort = 0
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
                        ServerSocket().apply {
                            reuseAddress = true
                            receiveBufferSize = SOCKET_BUFFER_BYTES
                            bind(InetSocketAddress(WifiDirectRadarEngine.P2P_TCP_PORT))
                        }.also { srv ->
                            serverSocket = srv
                            launchAcceptLoop(srv, localName, P2P_SHARED_TOKEN, ConnectionMode.WIFI_DIRECT)
                        }
                    } catch (e: Exception) {
                        wifiDirect.disconnectGroup()
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                errorMessage = "Wi-Fi Direct সার্ভার চালু হয়নি: ${e.message}"
                            )
                        }
                        startPureRadarLocked(localName, preserveError = true)
                        return@launch
                    }
                } else {
                    null
                }
            }

            if (isGroupOwner) {
                if (goServer == null) return@launch
                // Safety timeout if remote peer never opens TCP socket
                delay(18_000L)
                if (attemptId == connectAttemptId.get() &&
                    _state.value.connectionState == ConnectionState.CONNECTING &&
                    currentMode == ConnectionMode.WIFI_DIRECT
                ) {
                    sessionMutex.withLock {
                        if (_state.value.connectionState == ConnectionState.CONNECTED ||
                            attemptId != connectAttemptId.get()
                        ) return@withLock
                        teardownLocked(sendDisconnectFrame = false)
                        _state.update {
                            it.copy(
                                errorMessage = "অন্য ফোনে ঝলক খোলা না থাকায় টানেল সম্পূর্ণ হয়নি। আবার চেষ্টা করুন।"
                            )
                        }
                        startPureRadarLocked(localName, preserveError = true)
                    }
                }
                return@launch
            }

            // Client side: run retries + handshake COMPLETELY OUTSIDE sessionMutex so Cancel is instant!
            var socket: Socket? = null
            var activated = false
            try {
                for (attempt in 1..22) {
                    if (!isActive || attemptId != connectAttemptId.get()) return@launch
                    delay(400L)
                    if (!isActive || attemptId != connectAttemptId.get()) return@launch
                    try {
                        socket = openP2pClientSocket(groupOwnerIp, WifiDirectRadarEngine.P2P_TCP_PORT, attemptId)
                        break
                    } catch (_: Exception) {
                    }
                }
                val connected = socket
                if (connected == null) {
                    if (attemptId != connectAttemptId.get()) return@launch
                    sessionMutex.withLock {
                        if (attemptId != connectAttemptId.get() ||
                            _state.value.connectionState == ConnectionState.CONNECTED
                        ) return@withLock
                        wifiDirect.disconnectGroup()
                        _state.update {
                            it.copy(
                                connectionState = ConnectionState.WAITING_FOR_SCAN,
                                errorMessage = "অন্য ফোনের সাথে Wi-Fi Direct টানেল যুক্ত হয়নি। অন্য ফোনে ঝলক খোলা আছে কিনা দেখে আবার ট্যাপ করুন।"
                            )
                        }
                        startPureRadarLocked(localName, preserveError = true)
                    }
                    return@launch
                }

                configureSocket(connected)
                runCatching { connected.soTimeout = HANDSHAKE_TIMEOUT_MS }
                val outStream = DataOutputStream(BufferedOutputStream(connected.getOutputStream(), STREAM_BUFFER_BYTES))
                val inStream = DataInputStream(BufferedInputStream(connected.getInputStream(), STREAM_BUFFER_BYTES))
                writeHelloFrame(outStream, P2P_SHARED_TOKEN, localName)
                val magic = inStream.readInt()
                val frameType = inStream.readByte().toInt()
                val accepted = magic == PROTOCOL_MAGIC && frameType == FRAME_HELLO_ACK && inStream.readBoolean()
                val peerName = if (accepted) inStream.readUTF() else ""

                if (!accepted || !isActive || attemptId != connectAttemptId.get()) {
                    safeCloseSocket(connected)
                    if (attemptId == connectAttemptId.get()) {
                        sessionMutex.withLock {
                            if (attemptId != connectAttemptId.get()) return@withLock
                            wifiDirect.disconnectGroup()
                            startPureRadarLocked(localName, preserveError = false)
                        }
                    }
                    return@launch
                }
                runCatching { connected.soTimeout = 0 }
                val peer = PeerInfo(
                    deviceName = peerName.ifBlank { "অন্য Android ফোন" },
                    ipAddress = groupOwnerIp,
                    mode = ConnectionMode.WIFI_DIRECT
                )
                sessionMutex.withLock {
                    if (_state.value.connectionState == ConnectionState.CONNECTED ||
                        attemptId != connectAttemptId.get()
                    ) {
                        safeCloseSocket(connected)
                        return@withLock
                    }
                    pendingConnectSocket = null
                    activated = true
                    activateConnectedSessionLocked(connected, inStream, outStream, peer)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (attemptId != connectAttemptId.get() || _state.value.connectionState == ConnectionState.CONNECTED) {
                    return@launch
                }
                sessionMutex.withLock {
                    if (attemptId != connectAttemptId.get() ||
                        _state.value.connectionState == ConnectionState.CONNECTED
                    ) return@withLock
                    wifiDirect.disconnectGroup()
                    _state.update {
                        it.copy(
                            connectionState = ConnectionState.WAITING_FOR_SCAN,
                            errorMessage = "সংযোগ ত্রুটি: ${e.message ?: "আবার চেষ্টা করুন"}"
                        )
                    }
                    startPureRadarLocked(localName, preserveError = true)
                }
            } finally {
                if (!activated) {
                    val s = socket
                    if (s != null) {
                        if (pendingConnectSocket === s) pendingConnectSocket = null
                        safeCloseSocket(s)
                    }
                }
            }
        }
    }

    private fun connectToLanPeer(peer: NearbyPeer, safeName: String) {
        val attemptId = connectAttemptId.incrementAndGet()
        connectJob?.cancel()
        connectJob = scope.launch {
            if (_state.value.connectionState == ConnectionState.CONNECTED) return@launch
            currentMode = ConnectionMode.LAN
            _state.update {
                it.copy(
                    localDeviceName = safeName,
                    connectionState = ConnectionState.CONNECTING,
                    connectedPeer = null,
                    statusMessage = "${peer.deviceName}-এ কানেকশন অনুরোধ পাঠানো হয়েছে — ওই ফোনে গ্রহণ করুন",
                    errorMessage = null
                )
            }

            var socket: Socket? = null
            var activated = false
            try {
                socket = openLanClientSocket(peer.ip, peer.port, attemptId)
                if (!isActive || attemptId != connectAttemptId.get()) return@launch
                configureSocket(socket)
                runCatching { socket.soTimeout = CONNECT_WAIT_APPROVAL_MS }

                val outStream = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), STREAM_BUFFER_BYTES))
                val inStream = DataInputStream(BufferedInputStream(socket.getInputStream(), STREAM_BUFFER_BYTES))

                writeHelloFrame(outStream, peer.token, safeName)

                val magic = inStream.readInt()
                val frameType = inStream.readByte().toInt()
                if (!isActive || attemptId != connectAttemptId.get()) return@launch
                if (magic != PROTOCOL_MAGIC || frameType != FRAME_HELLO_ACK) {
                    throw IOException("ডিভাইস ভেরিফিকেশন ব্যর্থ হয়েছে। আবার চেষ্টা করুন।")
                }
                val accepted = inStream.readBoolean()
                val remoteName = inStream.readUTF()
                if (!isActive || attemptId != connectAttemptId.get()) return@launch
                if (!accepted) {
                    throw IOException("অন্য ফোন কানেকশন অনুরোধটি গ্রহণ করেনি বা সময় শেষ হয়েছে।")
                }
                runCatching { socket.soTimeout = 0 }

                val connectedPeer = PeerInfo(
                    deviceName = remoteName.ifBlank { peer.deviceName },
                    ipAddress = peer.ip,
                    mode = ConnectionMode.LAN
                )
                sessionMutex.withLock {
                    if (_state.value.connectionState == ConnectionState.CONNECTED ||
                        attemptId != connectAttemptId.get()
                    ) {
                        return@withLock
                    }
                    pendingConnectSocket = null
                    activated = true
                    radar.stop()
                    nsdRadar.stop()
                    safeCloseServer(serverSocket)
                    serverSocket = null
                    activeLocalIp = null
                    activeLocalPort = 0
                    activateConnectedSessionLocked(socket, inStream, outStream, connectedPeer)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!isActive || attemptId != connectAttemptId.get() ||
                    _state.value.connectionState == ConnectionState.CONNECTED
                ) {
                    return@launch
                }
                val friendlyError = when (e) {
                    is java.net.SocketTimeoutException -> "অন্য ফোন থেকে কোনো সাড়া পাওয়া যায়নি। ওই ফোনে ঝলক খোলা আছে কিনা দেখুন।"
                    is java.net.ConnectException -> "${peer.deviceName}-এ কানেক্ট করা যায়নি। রাডার রিফ্রেশ করে আবার চেষ্টা করুন।"
                    else -> e.message ?: "সংযোগ স্থাপন করা যায়নি। আবার চেষ্টা করুন।"
                }
                sessionMutex.withLock {
                    if (attemptId != connectAttemptId.get() ||
                        _state.value.connectionState == ConnectionState.CONNECTED
                    ) return@withLock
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
            } finally {
                if (!activated) {
                    val s = socket
                    if (s != null) {
                        if (pendingConnectSocket === s) pendingConnectSocket = null
                        safeCloseSocket(s)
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
        connectAttemptId.incrementAndGet()
        safeCloseSocket(pendingConnectSocket)
        pendingConnectSocket = null
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = true)
                _state.update {
                    it.copy(
                        connectionState = ConnectionState.IDLE,
                        connectedPeer = null,
                        statusMessage = "সংযোগ বিচ্ছিন্ন করা হয়েছে",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun disconnectAndRestartRadar(deviceName: String) {
        val safeName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        connectAttemptId.incrementAndGet()
        safeCloseSocket(pendingConnectSocket)
        pendingConnectSocket = null
        connectJob?.cancel()
        scope.launch {
            sessionMutex.withLock {
                teardownLocked(sendDisconnectFrame = true)
                startPureRadarLocked(safeName)
            }
        }
    }

    fun release() {
        connectAttemptId.incrementAndGet()
        connectJob?.cancel()
        acceptJob?.cancel()
        readerJob?.cancel()
        writerJob?.cancel()
        radar.stop()
        nsdRadar.release()
        safeCloseSocket(pendingConnectSocket)
        pendingConnectSocket = null
        safeCloseSocket(activeSocket)
        activeSocket = null
        activeIn = null
        activeOut = null
        safeCloseServer(serverSocket)
        serverSocket = null
        sendChannel?.close()
        sendChannel = null
        networkHelper.stopLocalNetworkObserver()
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

                    // On Wi-Fi Direct, the user ALREADY accepted Android's P2P invitation to form the group!
                    // On LAN, wait for approval while polling socket EOF every 180ms so if the sender
                    // taps "Cancel", the receiver's popup dismisses IMMEDIATELY!
                    var senderDisconnected = false
                    val approved = if (mode == ConnectionMode.WIFI_DIRECT) {
                        clientToken == expectedToken
                    } else if (clientToken.isBlank()) {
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

                        runCatching { client.soTimeout = 180 }
                        val deadlineMs = System.currentTimeMillis() + 35_000L
                        while (!deferred.isCompleted && System.currentTimeMillis() < deadlineMs && isActive) {
                            try {
                                val nextByte = inStream.read()
                                if (nextByte == -1) {
                                    // Sender closed the socket (tapped Cancel!) — dismiss popup immediately!
                                    senderDisconnected = true
                                    deferred.complete(false)
                                    break
                                }
                            } catch (_: java.net.SocketTimeoutException) {
                                // Normal 180ms slice — loop and re-check deferred
                            } catch (_: Exception) {
                                senderDisconnected = true
                                deferred.complete(false)
                                break
                            }
                        }
                        if (!deferred.isCompleted) deferred.complete(false)
                        val decision = runCatching { deferred.await() }.getOrDefault(false)
                        if (pendingApproval === deferred) pendingApproval = null
                        _state.update { it.copy(incomingRequest = null) }
                        decision
                    }

                    if (senderDisconnected) {
                        safeCloseSocket(client)
                        continue
                    }

                    // Guard HELLO_ACK write so a broken pipe NEVER kills the accept loop!
                    val ackWritten = runCatching {
                        client.soTimeout = HANDSHAKE_TIMEOUT_MS
                        outStream.writeInt(PROTOCOL_MAGIC)
                        outStream.writeByte(FRAME_HELLO_ACK)
                        outStream.writeBoolean(approved)
                        outStream.writeUTF(localName)
                        outStream.flush()
                        true
                    }.getOrDefault(false)

                    if (!ackWritten || !approved) {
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
                        connectAttemptId.incrementAndGet()
                        connectJob?.cancel()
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
                    val localName = _state.value.localDeviceName.ifBlank { Build.MODEL ?: "Android" }
                    teardownLocked(sendDisconnectFrame = false)
                    startPureRadarLocked(localName, preserveError = false)
                    _state.update { it.copy(statusMessage = reason) }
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

        safeCloseSocket(pendingConnectSocket)
        pendingConnectSocket = null
        safeCloseSocket(activeSocket)
        activeSocket = null
        activeIn = null
        activeOut = null

        pendingApproval?.complete(false)
        pendingApproval = null
        if (_state.value.incomingRequest != null) {
            _state.update { it.copy(incomingRequest = null) }
        }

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

        wifiDirect.disconnectGroup()
        TransferForegroundService.stop(appContext)
    }

    /**
     * Connects to a LAN peer strictly over the Wi-Fi Network/interface when available,
     * tracking every Socket in [pendingConnectSocket] BEFORE connect() so Cancel unblocks it in <10ms!
     */
    private fun openLanClientSocket(ip: String, port: Int, attemptId: Long): Socket {
        val target = InetSocketAddress(ip, port)

        fun tryConnect(factory: () -> Socket): Socket? {
            if (attemptId != connectAttemptId.get()) throw CancellationException("Connect cancelled")
            val s = factory()
            pendingConnectSocket = s
            return try {
                s.connect(target, CONNECT_TIMEOUT_MS)
                if (attemptId != connectAttemptId.get()) {
                    safeCloseSocket(s)
                    throw CancellationException("Connect cancelled")
                }
                s
            } catch (ce: CancellationException) {
                if (pendingConnectSocket === s) pendingConnectSocket = null
                safeCloseSocket(s)
                throw ce
            } catch (_: Exception) {
                if (pendingConnectSocket === s) pendingConnectSocket = null
                safeCloseSocket(s)
                null
            }
        }

        val wifiNet = networkHelper.findLocalWifiNetwork()
        if (wifiNet != null) {
            tryConnect { wifiNet.socketFactory.createSocket() }?.let { return it }
        }
        val localIp = activeLocalIp ?: networkHelper.getLocalIpv4Address()
        if (!localIp.isNullOrBlank()) {
            tryConnect { Socket().apply { bind(InetSocketAddress(localIp, 0)) } }?.let { return it }
        }
        if (attemptId != connectAttemptId.get()) throw CancellationException("Connect cancelled")
        val fallback = Socket()
        pendingConnectSocket = fallback
        try {
            fallback.connect(target, CONNECT_TIMEOUT_MS)
            if (attemptId != connectAttemptId.get()) {
                safeCloseSocket(fallback)
                throw CancellationException("Connect cancelled")
            }
            return fallback
        } catch (e: Exception) {
            if (pendingConnectSocket === fallback) pendingConnectSocket = null
            safeCloseSocket(fallback)
            throw e
        }
    }

    /**
     * Connects to the Wi-Fi Direct Group Owner strictly bound to the local p2p interface IP
     * (matching p2p* or the groupOwnerIp /24 subnet), tracked in [pendingConnectSocket] for instant Cancel.
     */
    private fun openP2pClientSocket(groupOwnerIp: String, port: Int, attemptId: Long): Socket {
        if (attemptId != connectAttemptId.get()) throw CancellationException("Connect cancelled")
        val target = InetSocketAddress(groupOwnerIp, port)
        val localP2pIp = networkHelper.getP2pLocalIpv4Address(groupOwnerIp)
        if (!localP2pIp.isNullOrBlank()) {
            val s = Socket()
            pendingConnectSocket = s
            try {
                s.bind(InetSocketAddress(localP2pIp, 0))
                s.connect(target, 2_500)
                if (attemptId != connectAttemptId.get()) {
                    safeCloseSocket(s)
                    throw CancellationException("Connect cancelled")
                }
                return s
            } catch (ce: CancellationException) {
                if (pendingConnectSocket === s) pendingConnectSocket = null
                safeCloseSocket(s)
                throw ce
            } catch (_: Exception) {
                if (pendingConnectSocket === s) pendingConnectSocket = null
                safeCloseSocket(s)
            }
        }
        if (attemptId != connectAttemptId.get()) throw CancellationException("Connect cancelled")
        val fallback = Socket()
        pendingConnectSocket = fallback
        try {
            fallback.connect(target, 2_500)
            if (attemptId != connectAttemptId.get()) {
                safeCloseSocket(fallback)
                throw CancellationException("Connect cancelled")
            }
            return fallback
        } catch (e: Exception) {
            if (pendingConnectSocket === fallback) pendingConnectSocket = null
            safeCloseSocket(fallback)
            throw e
        }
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
