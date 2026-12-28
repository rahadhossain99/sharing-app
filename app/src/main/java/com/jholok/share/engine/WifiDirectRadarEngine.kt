package com.jholok.share.engine

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Looper
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.NearbyPeer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Next-Gen Zero-Router Offline Wi-Fi Direct Radar Engine (v4.3).
 *
 * Works completely offline in an open field with ONLY the Wi-Fi switch turned ON
 * (no router, no internet, no hotspot setup):
 *  1. Advertises a Jholok Wi-Fi Direct DNS-SD service (_jholok._tcp) carrying the user's
 *     exact Jholok device name & stable device ID over 802.11 P2P probe/GAS frames.
 *  2. Runs dual DNS-SD Service Discovery + standard Wi-Fi Direct Peer Discovery fallback.
 *  3. Automatically clears stale/orphaned Wi-Fi Direct groups on startup.
 *  4. Pauses discovery during active connection handshakes (prevents BUSY / dropped signals)
 *     and auto-retries once on BUSY + polls connectionInfo for OEMs that drop broadcasts.
 *  5. Emits UI-normalized peers only when the peer list genuinely changes (zero UI lag).
 */
class WifiDirectRadarEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val onWifiStateChanged: (Boolean) -> Unit,
    private val onGroupFormed: (isGroupOwner: Boolean, groupOwnerIp: String) -> Unit,
    private val onGroupDisconnected: () -> Unit
) {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    private data class JholokDnsSdRecord(
        val deviceName: String,
        val token: String,
        val macAddress: String,
        val lastSeenMs: Long
    )

    private val rawP2pDevices = ConcurrentHashMap<String, WifiP2pDevice>()
    private val jholokRecords = ConcurrentHashMap<String, JholokDnsSdRecord>()

    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val peers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    private val _isWifiEnabled = MutableStateFlow(isWifiSwitchOn())
    val isWifiEnabled: StateFlow<Boolean> = _isWifiEnabled.asStateFlow()

    private var receiverRegistered = false
    private var discoveryLoopJob: Job? = null
    private var connectionWatchJob: Job? = null
    private var restartDebounceJob: Job? = null

    @Volatile private var localDeviceName: String = Build.MODEL ?: "Android"
    @Volatile private var localDeviceId: String = ""
    @Volatile private var lastGroupFormed = false
    @Volatile private var isConnecting = false
    @Volatile private var isP2pDiscoveryActive = false
    @Volatile private var isStarted = false
    @Volatile private var dnsSdRegistered = false

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val p2pEnabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    val wifiOn = p2pEnabled || isWifiSwitchOn()
                    _isWifiEnabled.value = wifiOn
                    if (!p2pEnabled && !wifiOn) {
                        rawP2pDevices.clear()
                        jholokRecords.clear()
                        publishPeersIfChanged()
                    } else if (p2pEnabled && isStarted && !isConnecting && !lastGroupFormed) {
                        registerDnsSdAndDiscover()
                    }
                }

                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val wifiState = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    if (wifiState == WifiManager.WIFI_STATE_ENABLED || wifiState == WifiManager.WIFI_STATE_DISABLED) {
                        val on = wifiState == WifiManager.WIFI_STATE_ENABLED
                        _isWifiEnabled.value = on
                        if (!on) {
                            rawP2pDevices.clear()
                            jholokRecords.clear()
                            publishPeersIfChanged()
                        } else if (isStarted && !isConnecting && !lastGroupFormed) {
                            scope.launch {
                                delay(450L)
                                if (isStarted && !isConnecting && !lastGroupFormed) {
                                    registerDnsSdAndDiscover()
                                }
                            }
                        }
                        onWifiStateChanged(on)
                    }
                }

                WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(
                        WifiP2pManager.EXTRA_DISCOVERY_STATE,
                        WifiP2pManager.WIFI_P2P_DISCOVERY_STOPPED
                    )
                    isP2pDiscoveryActive = (state == WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED)
                    if (!isP2pDiscoveryActive && isStarted && !isConnecting && !lastGroupFormed && isWifiSwitchOn()) {
                        restartDebounceJob?.cancel()
                        restartDebounceJob = scope.launch {
                            delay(2_800L)
                            if (isStarted && !isConnecting && !lastGroupFormed && !isP2pDiscoveryActive && isWifiSwitchOn()) {
                                triggerDiscoveryCycle()
                            }
                        }
                    }
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    pollPeersNow()
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    checkConnectionInfoNow()
                }
            }
        }
    }

    fun isWifiSwitchOn(): Boolean {
        return runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
    }

    fun updateIdentity(deviceName: String, deviceId: String) {
        val cleanName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        val changed = cleanName != localDeviceName || (deviceId.isNotBlank() && deviceId != localDeviceId)
        localDeviceName = cleanName
        if (deviceId.isNotBlank()) localDeviceId = deviceId
        if (changed && isStarted && !isConnecting && !lastGroupFormed && isWifiSwitchOn()) {
            dnsSdRegistered = false
            registerDnsSdAndDiscover()
        }
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery(deviceName: String = localDeviceName, deviceId: String = localDeviceId) {
        localDeviceName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        if (deviceId.isNotBlank()) localDeviceId = deviceId
        isStarted = true
        isConnecting = false
        _isWifiEnabled.value = isWifiSwitchOn()

        val mgr = p2pManager ?: return
        ensureChannel(mgr)
        registerReceiverIfNeeded()

        val ch = channel ?: return
        // Clean up any stale orphaned Wi-Fi Direct group left behind from a previous session
        runCatching {
            mgr.requestGroupInfo(ch) { group ->
                if (group != null && !lastGroupFormed && !isConnecting) {
                    runCatching {
                        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                if (isStarted && !isConnecting && !lastGroupFormed) {
                                    registerDnsSdAndDiscover()
                                }
                            }
                            override fun onFailure(reason: Int) {
                                if (isStarted && !isConnecting && !lastGroupFormed) {
                                    registerDnsSdAndDiscover()
                                }
                            }
                        })
                    }
                } else {
                    registerDnsSdAndDiscover()
                }
            }
        }.onFailure {
            registerDnsSdAndDiscover()
        }

        // Gentle background keep-alive loop (16s) so discovery stays alive without interrupting P2P handshakes!
        discoveryLoopJob?.cancel()
        discoveryLoopJob = scope.launch {
            var tick = 0
            while (isActive && isStarted) {
                delay(5_500L)
                val wifiOn = isWifiSwitchOn()
                if (_isWifiEnabled.value != wifiOn) {
                    _isWifiEnabled.value = wifiOn
                }
                if (!wifiOn || lastGroupFormed || isConnecting) continue

                // Prune stale DNS-SD entries older than 35 seconds
                val now = System.currentTimeMillis()
                val pruned = jholokRecords.entries.removeIf { (_, rec) -> (now - rec.lastSeenMs) > 35_000L }
                if (pruned) publishPeersIfChanged()

                pollPeersNow()
                tick++
                if (!isP2pDiscoveryActive || tick % 3 == 0) {
                    triggerDiscoveryCycle()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureChannel(mgr: WifiP2pManager) {
        if (channel == null) {
            channel = runCatching {
                mgr.initialize(appContext, Looper.getMainLooper()) {
                    channel = null
                    dnsSdRegistered = false
                }
            }.getOrNull()
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerDnsSdAndDiscover() {
        val mgr = p2pManager ?: return
        ensureChannel(mgr)
        val ch = channel ?: return
        if (!isWifiSwitchOn() || lastGroupFormed || isConnecting) return

        // 1. Register DNS-SD listeners so we catch nearby Jholok apps immediately over Wi-Fi Direct
        runCatching {
            val txtListener = WifiP2pManager.DnsSdTxtRecordListener { fullDomainName, txtRecordMap, srcDevice ->
                if (!fullDomainName.contains(P2P_SERVICE_MARKER, ignoreCase = true)) return@DnsSdTxtRecordListener
                val mac = srcDevice?.deviceAddress?.takeIf { it.isNotBlank() } ?: return@DnsSdTxtRecordListener
                val tok = txtRecordMap["tok"].orEmpty().trim()
                if (tok.isNotBlank() && tok == localDeviceId) return@DnsSdTxtRecordListener

                val advName = txtRecordMap["name"]?.trim()?.takeIf { it.isNotBlank() }
                    ?: srcDevice.deviceName?.takeIf { it.isNotBlank() }
                    ?: "ঝলক ফোন"
                val key = mac.lowercase()
                jholokRecords[key] = JholokDnsSdRecord(
                    deviceName = advName,
                    token = tok.ifBlank { "p2p_$key" },
                    macAddress = mac,
                    lastSeenMs = System.currentTimeMillis()
                )
                rawP2pDevices[key] = srcDevice
                publishPeersIfChanged()
            }

            val servListener = WifiP2pManager.DnsSdServiceResponseListener { instanceName, registrationType, srcDevice ->
                if (!registrationType.contains(P2P_SERVICE_MARKER, ignoreCase = true) &&
                    !instanceName.startsWith("Jholok_", ignoreCase = true)
                ) return@DnsSdServiceResponseListener
                val mac = srcDevice?.deviceAddress?.takeIf { it.isNotBlank() } ?: return@DnsSdServiceResponseListener
                val key = mac.lowercase()
                rawP2pDevices[key] = srcDevice
                if (!jholokRecords.containsKey(key)) {
                    jholokRecords[key] = JholokDnsSdRecord(
                        deviceName = srcDevice.deviceName?.takeIf { it.isNotBlank() } ?: "ঝলক ফোন",
                        token = "p2p_$key",
                        macAddress = mac,
                        lastSeenMs = System.currentTimeMillis()
                    )
                }
                publishPeersIfChanged()
            }

            mgr.setDnsSdResponseListeners(ch, servListener, txtListener)
        }

        // 2. Advertise our own Jholok DNS-SD service record on Wi-Fi Direct
        val safeInstance = "Jholok_${localDeviceId.ifBlank { "node" }.take(6)}"
        val record = mapOf(
            "name" to localDeviceName.take(30),
            "tok" to localDeviceId.ifBlank { safeInstance },
            "v" to "4"
        )
        val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(safeInstance, P2P_SERVICE_TYPE, record)
        val serviceRequest = WifiP2pDnsSdServiceRequest.newInstance()

        runCatching {
            mgr.clearLocalServices(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runCatching {
                        mgr.addLocalService(ch, serviceInfo, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                dnsSdRegistered = true
                                addServiceRequestAndDiscover(mgr, ch, serviceRequest)
                            }
                            override fun onFailure(reason: Int) {
                                dnsSdRegistered = false
                                triggerPeerDiscoverFallback(mgr, ch)
                            }
                        })
                    }
                }

                override fun onFailure(reason: Int) {
                    dnsSdRegistered = false
                    triggerPeerDiscoverFallback(mgr, ch)
                }
            })
        }.onFailure {
            triggerPeerDiscoverFallback(mgr, ch)
        }
    }

    @SuppressLint("MissingPermission")
    private fun addServiceRequestAndDiscover(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        serviceRequest: WifiP2pDnsSdServiceRequest
    ) {
        if (!isStarted || isConnecting || lastGroupFormed) return
        runCatching {
            mgr.clearServiceRequests(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runCatching {
                        mgr.addServiceRequest(ch, serviceRequest, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                triggerDiscoveryCycle()
                            }
                            override fun onFailure(reason: Int) {
                                triggerPeerDiscoverFallback(mgr, ch)
                            }
                        })
                    }
                }
                override fun onFailure(reason: Int) {
                    triggerPeerDiscoverFallback(mgr, ch)
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun triggerDiscoveryCycle() {
        val mgr = p2pManager ?: return
        val ch = channel ?: return
        if (!isWifiSwitchOn() || lastGroupFormed || isConnecting) return

        if (dnsSdRegistered) {
            runCatching {
                mgr.discoverServices(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        pollPeersNow()
                    }
                    override fun onFailure(reason: Int) {
                        // Fallback to standard Wi-Fi Direct peer discovery if DNS-SD fails
                        triggerPeerDiscoverFallback(mgr, ch)
                    }
                })
            }.onFailure {
                triggerPeerDiscoverFallback(mgr, ch)
            }
        } else {
            triggerPeerDiscoverFallback(mgr, ch)
        }
    }

    @SuppressLint("MissingPermission")
    private fun triggerPeerDiscoverFallback(mgr: WifiP2pManager, ch: WifiP2pManager.Channel) {
        if (!isWifiSwitchOn() || lastGroupFormed || isConnecting) return
        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    pollPeersNow()
                }
                override fun onFailure(reason: Int) {
                    // Handled smoothly via permission/location UI checks
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun pollPeersNow() {
        val mgr = p2pManager ?: return
        val ch = channel ?: return
        if (!isWifiSwitchOn()) return
        runCatching {
            mgr.requestPeers(ch) { peerList ->
                val currentMacs = HashSet<String>()
                peerList.deviceList.forEach { device ->
                    val mac = device.deviceAddress?.takeIf { it.isNotBlank() } ?: return@forEach
                    // Skip printers (WPS primaryDeviceType category 3) so radar stays focused on phones/tablets
                    if (device.primaryDeviceType?.startsWith("3-") == true) return@forEach
                    val key = mac.lowercase()
                    currentMacs.add(key)
                    rawP2pDevices[key] = device
                }
                // Remove devices no longer reported by system peer list (unless freshly verified via DNS-SD <15s)
                val now = System.currentTimeMillis()
                rawP2pDevices.entries.removeIf { (key, _) ->
                    key !in currentMacs && (jholokRecords[key]?.let { (now - it.lastSeenMs) > 15_000L } ?: true)
                }
                publishPeersIfChanged()
            }
        }
    }

    private fun publishPeersIfChanged() {
        val merged = LinkedHashMap<String, NearbyPeer>()

        // 1. Add all DNS-SD verified Jholok peers first (carry exact Jholok name & deviceId!)
        jholokRecords.forEach { (key, rec) ->
            if (rec.token == localDeviceId) return@forEach
            merged[key] = NearbyPeer(
                token = rec.token,
                deviceName = rec.deviceName,
                ip = "",
                port = P2P_TCP_PORT,
                mode = ConnectionMode.WIFI_DIRECT,
                macAddress = rec.macAddress,
                isJholokVerified = true,
                lastSeenMs = 0L
            )
        }

        // 2. Add remaining discovered Wi-Fi Direct devices as fallback
        rawP2pDevices.forEach { (key, device) ->
            if (merged.containsKey(key)) return@forEach
            val mac = device.deviceAddress?.takeIf { it.isNotBlank() } ?: return@forEach
            merged[key] = NearbyPeer(
                token = "p2p_$key",
                deviceName = device.deviceName?.takeIf { it.isNotBlank() } ?: "অন্য Android ফোন",
                ip = "",
                port = P2P_TCP_PORT,
                mode = ConnectionMode.WIFI_DIRECT,
                macAddress = mac,
                isJholokVerified = false,
                lastSeenMs = 0L
            )
        }

        val nextList = merged.values.sortedWith(
            compareByDescending<NearbyPeer> { it.isJholokVerified }
                .thenBy { it.deviceName.lowercase() }
        )
        if (_peers.value != nextList) {
            _peers.value = nextList
        }
    }

    @SuppressLint("MissingPermission")
    private fun checkConnectionInfoNow() {
        val mgr = p2pManager ?: return
        val ch = channel ?: return
        runCatching {
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                if (info != null && info.groupFormed) {
                    val ownerIp = info.groupOwnerAddress?.hostAddress
                    if (!ownerIp.isNullOrBlank() && !lastGroupFormed) {
                        lastGroupFormed = true
                        isConnecting = false
                        connectionWatchJob?.cancel()
                        onGroupFormed(info.isGroupOwner, ownerIp)
                    }
                } else if (lastGroupFormed) {
                    lastGroupFormed = false
                    isConnecting = false
                    onGroupDisconnected()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(
        macAddress: String,
        onInitiated: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        val mgr = p2pManager
        if (mgr == null) {
            onFailed("এই ফোনে Wi-Fi Direct সাপোর্ট করে না।")
            return
        }
        ensureChannel(mgr)
        val ch = channel
        if (ch == null) {
            onFailed("এই ফোনে Wi-Fi Direct চালু করা যায়নি।")
            return
        }

        isConnecting = true
        restartDebounceJob?.cancel()

        // Pause discovery first so radio isn't BUSY when issuing connect()
        runCatching { mgr.stopPeerDiscovery(ch, null) }
        isP2pDiscoveryActive = false

        scope.launch {
            delay(180L)
            attemptP2pConnect(mgr, ch, macAddress, allowRetry = true, onInitiated = onInitiated, onFailed = onFailed)
        }
    }

    @SuppressLint("MissingPermission")
    private fun attemptP2pConnect(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        macAddress: String,
        allowRetry: Boolean,
        onInitiated: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        val config = WifiP2pConfig().apply {
            deviceAddress = macAddress
            wps.setup = WpsInfo.PBC
        }
        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    onInitiated()
                    startConnectionWatcher()
                }

                override fun onFailure(reason: Int) {
                    if (reason == WifiP2pManager.BUSY && allowRetry) {
                        runCatching { mgr.cancelConnect(ch, null) }
                        scope.launch {
                            delay(650L)
                            if (isConnecting && !lastGroupFormed) {
                                attemptP2pConnect(mgr, ch, macAddress, allowRetry = false, onInitiated = onInitiated, onFailed = onFailed)
                            }
                        }
                        return
                    }
                    isConnecting = false
                    val msg = when (reason) {
                        WifiP2pManager.BUSY -> "Wi-Fi Direct ব্যস্ত আছে, ২ সেকেন্ড পর আবার ট্যাপ করুন।"
                        WifiP2pManager.P2P_UNSUPPORTED -> "এই ডিভাইসে Wi-Fi Direct সাপোর্ট করে না।"
                        else -> "কানেকশন অনুরোধ পাঠানো যায়নি (কোড: $reason)। দুটো ফোনেই Wi-Fi ও লোকেশন অন আছে কিনা দেখুন।"
                    }
                    onFailed(msg)
                }
            })
        } catch (_: SecurityException) {
            isConnecting = false
            onFailed("রাডার কানেক্টের জন্য Nearby Wi-Fi / লোকেশন পারমিশন দিন।")
        } catch (e: Exception) {
            isConnecting = false
            onFailed("Wi-Fi Direct ত্রুটি: ${e.message ?: "অজানা সমস্যা"}")
        }
    }

    /**
     * Polls requestConnectionInfo while connecting so OEM ROMs that occasionally drop
     * WIFI_P2P_CONNECTION_CHANGED_ACTION still trigger tunnel creation immediately.
     */
    private fun startConnectionWatcher() {
        connectionWatchJob?.cancel()
        connectionWatchJob = scope.launch {
            repeat(22) {
                delay(1_200L)
                if (!isConnecting || lastGroupFormed) return@launch
                checkConnectionInfoNow()
            }
        }
    }

    fun stopDiscovery() {
        isStarted = false
        isP2pDiscoveryActive = false
        discoveryLoopJob?.cancel()
        discoveryLoopJob = null
        restartDebounceJob?.cancel()
        restartDebounceJob = null
        val mgr = p2pManager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.stopPeerDiscovery(ch, null) }
        }
    }

    fun disconnectGroup() {
        lastGroupFormed = false
        isConnecting = false
        connectionWatchJob?.cancel()
        connectionWatchJob = null
        val mgr = p2pManager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.cancelConnect(ch, null) }
            runCatching { mgr.removeGroup(ch, null) }
        }
    }

    fun release() {
        stopDiscovery()
        disconnectGroup()
        val mgr = p2pManager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.clearLocalServices(ch, null) }
            runCatching { mgr.clearServiceRequests(ch, null) }
        }
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(p2pReceiver) }
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
        channel = null
        dnsSdRegistered = false
        rawP2pDevices.clear()
        jholokRecords.clear()
        _peers.value = emptyList()
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(p2pReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(p2pReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    companion object {
        const val P2P_TCP_PORT = 49225
        private const val P2P_SERVICE_TYPE = "_jholok._tcp"
        private const val P2P_SERVICE_MARKER = "_jholok"
    }
}
