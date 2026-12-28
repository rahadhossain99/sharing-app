package com.jholok.share.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Bulletproof Zero-Router Offline Wi-Fi Direct Radar Engine (v4.3.1).
 *
 * Key reliability guarantees (fixed for MediaTek/Unisoc/Motorola/Walton/Android 8..16):
 *  1. ALL WifiP2pManager IPC calls are serialized onto Main Looper (matching Channel's Looper).
 *  2. NEVER calls stopPeerDiscovery() before connect() — AOSP WifiP2pServiceImpl flushes mPeers
 *     when discovery stops, which caused ERROR (0) ("peer not found").
 *  3. Only publishes LIVE peers currently present in requestPeers() (mPeers), rejecting stale MACs,
 *     "02:00:00:00:00:00", and UNAVAILABLE/FAILED entries.
 *  4. Uses discoverPeers() as primary engine + optional scoped "_jholok._tcp" DNS-SD overlay
 *     (never wildcard DNS-SD, never skips discoverPeers()).
 *  5. Auto-recovers from BOTH ERROR (0) and BUSY (2) by clearing stale groups/invites, running
 *     a fresh discoverPeers(), resolving rotated MACs by name, and retrying once automatically.
 *  6. Instant, race-free cancellation via connectAttemptId generation token & cancelPendingConnect().
 */
class WifiDirectRadarEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val onWifiStateChanged: (Boolean) -> Unit,
    private val onGroupFormed: (isGroupOwner: Boolean, groupOwnerIp: String) -> Unit,
    private val onGroupDisconnected: () -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    @Volatile private var channel: WifiP2pManager.Channel? = null

    private data class JholokDnsSdRecord(
        val deviceName: String,
        val token: String,
        val lastSeenMs: Long
    )

    private val liveP2pDevices = ConcurrentHashMap<String, WifiP2pDevice>()
    private val jholokRecords = ConcurrentHashMap<String, JholokDnsSdRecord>()

    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val peers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    private val _isWifiEnabled = MutableStateFlow(isWifiSwitchOn())
    val isWifiEnabled: StateFlow<Boolean> = _isWifiEnabled.asStateFlow()

    private val connectAttemptId = AtomicLong(0L)
    private val startSequenceInFlight = AtomicBoolean(false)

    private var receiverRegistered = false
    private var discoveryLoopJob: Job? = null
    private var connectionWatchJob: Job? = null
    private var connectRetryJob: Job? = null
    private var restartDebounceJob: Job? = null

    @Volatile private var localDeviceName: String = Build.MODEL ?: "Android"
    @Volatile private var localDeviceId: String = ""
    @Volatile private var isP2pEnabled = false
    @Volatile private var lastGroupFormed = false
    @Volatile private var isConnecting = false
    @Volatile private var isP2pDiscoveryActive = false
    @Volatile private var isStarted = false
    @Volatile private var dnsSdSetupDone = false

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val p2pOn = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    isP2pEnabled = p2pOn
                    val wifiOn = p2pOn || isWifiSwitchOn()
                    _isWifiEnabled.value = wifiOn
                    if (!p2pOn && !wifiOn) {
                        liveP2pDevices.clear()
                        jholokRecords.clear()
                        publishPeersIfChanged()
                    } else if (p2pOn && isStarted && !isConnecting && !lastGroupFormed && !isP2pDiscoveryActive) {
                        scheduleGentleDiscoveryRestart(350L)
                    }
                }

                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val wifiState = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    if (wifiState == WifiManager.WIFI_STATE_ENABLED || wifiState == WifiManager.WIFI_STATE_DISABLED) {
                        val on = wifiState == WifiManager.WIFI_STATE_ENABLED
                        _isWifiEnabled.value = on
                        if (!on) {
                            isP2pEnabled = false
                            liveP2pDevices.clear()
                            jholokRecords.clear()
                            publishPeersIfChanged()
                        } else if (isStarted && !isConnecting && !lastGroupFormed) {
                            scheduleGentleDiscoveryRestart(600L)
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
                        scheduleGentleDiscoveryRestart(3_000L)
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

    fun hasP2pPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun isDiscoveryHealthy(): Boolean {
        return isStarted && isP2pDiscoveryActive && channel != null && hasP2pPermission()
    }

    fun updateIdentity(deviceName: String, deviceId: String) {
        val cleanName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        val changed = cleanName != localDeviceName || (deviceId.isNotBlank() && deviceId != localDeviceId)
        localDeviceName = cleanName
        if (deviceId.isNotBlank()) localDeviceId = deviceId
        if (changed && isStarted && !isConnecting && !lastGroupFormed && isWifiSwitchOn()) {
            dnsSdSetupDone = false
            runOnMain { registerScopedDnsSdOverlay() }
        }
    }

    fun ensureDiscoveryRunning(deviceName: String = localDeviceName, deviceId: String = localDeviceId) {
        localDeviceName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        if (deviceId.isNotBlank()) localDeviceId = deviceId
        if (!isStarted) {
            startDiscovery(localDeviceName, localDeviceId)
            return
        }
        if (!isP2pDiscoveryActive && !isConnecting && !lastGroupFormed && isWifiSwitchOn() && hasP2pPermission()) {
            runOnMain { triggerPrimaryPeerDiscover() }
        }
    }

    fun startDiscovery(deviceName: String = localDeviceName, deviceId: String = localDeviceId) {
        localDeviceName = deviceName.trim().ifEmpty { Build.MODEL ?: "Android" }
        if (deviceId.isNotBlank()) localDeviceId = deviceId
        isStarted = true
        isConnecting = false
        _isWifiEnabled.value = isWifiSwitchOn()

        runOnMain {
            val mgr = p2pManager ?: return@runOnMain
            ensureChannelOnMain(mgr)
            registerReceiverIfNeeded()
            if (!isWifiSwitchOn() || !hasP2pPermission()) return@runOnMain
            beginCleanDiscoverySequenceOnMain()
        }

        // Gentle keep-alive loop: refreshes peers and restarts discovery only if it stopped
        discoveryLoopJob?.cancel()
        discoveryLoopJob = scope.launch {
            var tick = 0
            while (isActive && isStarted) {
                delay(6_000L)
                val wifiOn = isWifiSwitchOn()
                if (_isWifiEnabled.value != wifiOn) {
                    _isWifiEnabled.value = wifiOn
                }
                if (!wifiOn || lastGroupFormed || isConnecting || !hasP2pPermission()) continue

                val now = System.currentTimeMillis()
                jholokRecords.entries.removeIf { (_, rec) -> (now - rec.lastSeenMs) > 45_000L }

                runOnMain { pollPeersNow() }
                tick++
                if (!isP2pDiscoveryActive || tick % 4 == 0) {
                    runOnMain { triggerPrimaryPeerDiscover() }
                }
            }
        }
    }

    private fun scheduleGentleDiscoveryRestart(delayMs: Long) {
        restartDebounceJob?.cancel()
        restartDebounceJob = scope.launch {
            delay(delayMs)
            if (isStarted && !isConnecting && !lastGroupFormed && !isP2pDiscoveryActive && isWifiSwitchOn() && hasP2pPermission()) {
                runOnMain { triggerPrimaryPeerDiscover() }
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    @SuppressLint("MissingPermission")
    private fun ensureChannelOnMain(mgr: WifiP2pManager): WifiP2pManager.Channel? {
        val existing = channel
        if (existing != null) return existing
        val created = runCatching {
            mgr.initialize(appContext, Looper.getMainLooper()) {
                channel = null
                dnsSdSetupDone = false
                isP2pDiscoveryActive = false
            }
        }.getOrNull()
        channel = created
        return created
    }

    @SuppressLint("MissingPermission")
    private fun beginCleanDiscoverySequenceOnMain() {
        val mgr = p2pManager ?: return
        val ch = ensureChannelOnMain(mgr) ?: return
        if (!hasP2pPermission() || !isWifiSwitchOn() || lastGroupFormed || isConnecting) return
        if (!startSequenceInFlight.compareAndSet(false, true)) return

        fun finishAndDiscover() {
            startSequenceInFlight.set(false)
            if (!isStarted || isConnecting || lastGroupFormed || !isWifiSwitchOn()) return
            triggerPrimaryPeerDiscover()
            if (!dnsSdSetupDone) {
                registerScopedDnsSdOverlay()
            }
        }

        // Clean any stale orphaned Wi-Fi Direct group left from an earlier crash/session
        runCatching {
            mgr.requestGroupInfo(ch) { group ->
                if (group != null && !lastGroupFormed && !isConnecting) {
                    runCatching {
                        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() = finishAndDiscover()
                            override fun onFailure(reason: Int) = finishAndDiscover()
                        })
                    }.onFailure { finishAndDiscover() }
                } else {
                    finishAndDiscover()
                }
            }
        }.onFailure {
            finishAndDiscover()
        }
    }

    /**
     * PRIMARY discovery engine: discoverPeers() reliably populates wpa_supplicant mPeers
     * AND WPS config methods on all Android 8..16 / MediaTek / Unisoc / Qualcomm devices.
     */
    @SuppressLint("MissingPermission")
    private fun triggerPrimaryPeerDiscover() {
        val mgr = p2pManager ?: return
        val ch = ensureChannelOnMain(mgr) ?: return
        if (!hasP2pPermission() || !isWifiSwitchOn() || lastGroupFormed || isConnecting) return

        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    isP2pDiscoveryActive = true
                    pollPeersNow()
                }
                override fun onFailure(reason: Int) {
                    isP2pDiscoveryActive = false
                }
            })
        }
    }

    /**
     * Optional secondary overlay: registers a SCOPED "_jholok._tcp" local service and
     * scoped DNS-SD request to enrich live peers with exact Jholok names without ever
     * replacing discoverPeers() or causing wildcard GAS frame floods.
     */
    @SuppressLint("MissingPermission")
    private fun registerScopedDnsSdOverlay() {
        val mgr = p2pManager ?: return
        val ch = ensureChannelOnMain(mgr) ?: return
        if (!hasP2pPermission() || !isWifiSwitchOn() || lastGroupFormed || isConnecting) return

        runCatching {
            val txtListener = WifiP2pManager.DnsSdTxtRecordListener { fullDomainName, txtRecordMap, srcDevice ->
                if (!fullDomainName.contains(P2P_SERVICE_MARKER, ignoreCase = true)) return@DnsSdTxtRecordListener
                val mac = srcDevice?.deviceAddress?.takeIf { isValidPeerMac(it) } ?: return@DnsSdTxtRecordListener
                val tok = txtRecordMap["tok"].orEmpty().trim()
                if (tok.isNotBlank() && tok == localDeviceId) return@DnsSdTxtRecordListener
                val advName = txtRecordMap["name"]?.trim()?.takeIf { it.isNotBlank() } ?: return@DnsSdTxtRecordListener
                jholokRecords[mac.lowercase()] = JholokDnsSdRecord(
                    deviceName = advName,
                    token = tok.ifBlank { "p2p_${mac.lowercase()}" },
                    lastSeenMs = System.currentTimeMillis()
                )
                publishPeersIfChanged()
            }

            val servListener = WifiP2pManager.DnsSdServiceResponseListener { instanceName, registrationType, srcDevice ->
                if (!registrationType.contains(P2P_SERVICE_MARKER, ignoreCase = true) &&
                    !instanceName.startsWith("Jholok_", ignoreCase = true)
                ) return@DnsSdServiceResponseListener
                val mac = srcDevice?.deviceAddress?.takeIf { isValidPeerMac(it) } ?: return@DnsSdServiceResponseListener
                val key = mac.lowercase()
                if (!jholokRecords.containsKey(key)) {
                    jholokRecords[key] = JholokDnsSdRecord(
                        deviceName = srcDevice.deviceName?.takeIf { it.isNotBlank() } ?: "ঝলক ফোন",
                        token = "p2p_$key",
                        lastSeenMs = System.currentTimeMillis()
                    )
                    publishPeersIfChanged()
                }
            }

            mgr.setDnsSdResponseListeners(ch, servListener, txtListener)

            val safeInstance = "Jholok_${localDeviceId.ifBlank { "node" }.take(6)}"
            val record = mapOf(
                "name" to localDeviceName.take(28),
                "tok" to localDeviceId.ifBlank { safeInstance },
                "v" to "4"
            )
            val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(safeInstance, P2P_SERVICE_TYPE, record)
            val scopedRequest = WifiP2pDnsSdServiceRequest.newInstance(P2P_SERVICE_TYPE)

            mgr.clearLocalServices(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runCatching {
                        mgr.addLocalService(ch, serviceInfo, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                dnsSdSetupDone = true
                                runCatching {
                                    mgr.clearServiceRequests(ch, object : WifiP2pManager.ActionListener {
                                        override fun onSuccess() {
                                            runCatching {
                                                mgr.addServiceRequest(ch, scopedRequest, null)
                                            }
                                        }
                                        override fun onFailure(reason: Int) {}
                                    })
                                }
                            }
                            override fun onFailure(reason: Int) {
                                // Some Android 13 ROMs return 0 on addLocalService (Google Issue #260059409) —
                                // discoverPeers() stays active and completely unaffected!
                                dnsSdSetupDone = false
                            }
                        })
                    }
                }
                override fun onFailure(reason: Int) {
                    dnsSdSetupDone = false
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    private fun pollPeersNow() {
        val mgr = p2pManager ?: return
        val ch = ensureChannelOnMain(mgr) ?: return
        if (!hasP2pPermission() || !isWifiSwitchOn()) return

        runCatching {
            mgr.requestPeers(ch) { peerList ->
                val fresh = HashMap<String, WifiP2pDevice>()
                peerList.deviceList.forEach { device ->
                    val mac = device.deviceAddress ?: return@forEach
                    if (!isValidPeerMac(mac)) return@forEach
                    // Filter out printers and dead/unavailable devices
                    if (device.primaryDeviceType?.startsWith("3-") == true) return@forEach
                    if (device.status == WifiP2pDevice.UNAVAILABLE || device.status == WifiP2pDevice.FAILED) {
                        return@forEach
                    }
                    fresh[mac.lowercase()] = device
                }
                liveP2pDevices.clear()
                liveP2pDevices.putAll(fresh)
                publishPeersIfChanged()
            }
        }
    }

    private fun publishPeersIfChanged() {
        // ONLY emit peers that are ACTUALLY live in requestPeers() (mPeers) — eliminates ERROR (0) from stale MACs!
        val nextList = liveP2pDevices.entries.mapNotNull { (key, device) ->
            val mac = device.deviceAddress?.takeIf { isValidPeerMac(it) } ?: return@mapNotNull null
            val rec = jholokRecords[key]
            if (rec != null && rec.token == localDeviceId) return@mapNotNull null

            val displayName = rec?.deviceName?.takeIf { it.isNotBlank() }
                ?: device.deviceName?.takeIf { it.isNotBlank() }
                ?: "অন্য Android ফোন"

            NearbyPeer(
                token = rec?.token ?: "p2p_$key",
                deviceName = displayName,
                ip = "",
                port = P2P_TCP_PORT,
                mode = ConnectionMode.WIFI_DIRECT,
                macAddress = mac,
                isJholokVerified = rec != null,
                lastSeenMs = 0L
            )
        }.sortedWith(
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
        val ch = ensureChannelOnMain(mgr) ?: return
        if (!hasP2pPermission()) return

        runCatching {
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                if (info != null && info.groupFormed) {
                    val ownerIp = info.groupOwnerAddress?.hostAddress
                    if (!ownerIp.isNullOrBlank() && !lastGroupFormed) {
                        lastGroupFormed = true
                        isConnecting = false
                        connectionWatchJob?.cancel()
                        connectRetryJob?.cancel()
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

    /**
     * Connects to a Wi-Fi Direct peer WITHOUT calling stopPeerDiscovery() first!
     * Handles live MAC verification, stale INVITED/CONNECTED states, and automatic
     * 1-time recovery retry on ERROR (0) or BUSY (2).
     */
    @SuppressLint("MissingPermission")
    fun connectToPeer(
        macAddress: String,
        peerNameHint: String = "",
        onInitiated: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        val attemptId = connectAttemptId.incrementAndGet()
        connectRetryJob?.cancel()
        connectionWatchJob?.cancel()
        restartDebounceJob?.cancel()

        runOnMain {
            val mgr = p2pManager
            if (mgr == null) {
                onFailed("এই ফোনে Wi-Fi Direct সাপোর্ট করে না।")
                return@runOnMain
            }
            if (!hasP2pPermission()) {
                onFailed("রাডার কানেক্টের জন্য Nearby Wi-Fi / লোকেশন পারমিশন দিন।")
                return@runOnMain
            }
            if (!isWifiSwitchOn()) {
                onFailed("কানেক্ট করতে আগে ফোনের Wi-Fi অন করুন।")
                return@runOnMain
            }
            val ch = ensureChannelOnMain(mgr)
            if (ch == null) {
                onFailed("এই ফোনে Wi-Fi Direct চালু করা যায়নি।")
                return@runOnMain
            }

            isConnecting = true

            // Check live device status in mPeers first!
            val liveDev = liveP2pDevices[macAddress.lowercase()]
            if (liveDev != null && liveDev.status == WifiP2pDevice.CONNECTED) {
                // Already in a P2P group with this device — inspect connection info immediately!
                checkConnectionInfoNow()
                onInitiated()
                startConnectionWatcher(attemptId)
                return@runOnMain
            }

            if (liveDev != null && liveDev.status == WifiP2pDevice.INVITED) {
                // Clear stale pending invite before sending fresh connect
                runCatching {
                    mgr.cancelConnect(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            if (attemptId == connectAttemptId.get() && isConnecting) {
                                issueDirectConnectOnMain(mgr, ch, macAddress, peerNameHint, attemptId, allowRetry = true, onInitiated, onFailed)
                            }
                        }
                        override fun onFailure(reason: Int) {
                            if (attemptId == connectAttemptId.get() && isConnecting) {
                                issueDirectConnectOnMain(mgr, ch, macAddress, peerNameHint, attemptId, allowRetry = true, onInitiated, onFailed)
                            }
                        }
                    })
                }.onFailure {
                    issueDirectConnectOnMain(mgr, ch, macAddress, peerNameHint, attemptId, allowRetry = true, onInitiated, onFailed)
                }
                return@runOnMain
            }

            // IMPORTANT: Do NOT call stopPeerDiscovery() here — AOSP connect() stops discovery
            // internally AFTER looking up the peer in mPeers!
            issueDirectConnectOnMain(mgr, ch, macAddress, peerNameHint, attemptId, allowRetry = true, onInitiated, onFailed)
        }
    }

    @SuppressLint("MissingPermission")
    private fun issueDirectConnectOnMain(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        macAddress: String,
        peerNameHint: String,
        attemptId: Long,
        allowRetry: Boolean,
        onInitiated: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return

        val config = WifiP2pConfig().apply {
            deviceAddress = macAddress
            wps.setup = WpsInfo.PBC
        }

        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return
                    onInitiated()
                    startConnectionWatcher(attemptId)
                }

                override fun onFailure(reason: Int) {
                    if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return

                    // Auto-recover ONCE on BOTH ERROR (0) and BUSY (2)!
                    if (allowRetry && (reason == WifiP2pManager.ERROR || reason == WifiP2pManager.BUSY)) {
                        recoverAndRetryConnectOnMain(mgr, ch, macAddress, peerNameHint, attemptId, onInitiated, onFailed)
                        return
                    }

                    isConnecting = false
                    // Always resume discovery after a failure so the next tap has fresh mPeers
                    triggerPrimaryPeerDiscover()
                    val msg = when (reason) {
                        WifiP2pManager.BUSY -> "Wi-Fi Direct ব্যস্ত আছে, ২ সেকেন্ড পর আবার ট্যাপ করুন।"
                        WifiP2pManager.P2P_UNSUPPORTED -> "এই ডিভাইসে Wi-Fi Direct সাপোর্ট করে না।"
                        else -> "অন্য ফোনে সিগন্যাল যায়নি (কোড: $reason)। দুটো ফোনেই Wi-Fi ও লোকেশন অন আছে কিনা দেখে রিফ্রেশ করে আবার চেষ্টা করুন।"
                    }
                    onFailed(msg)
                }
            })
        } catch (_: SecurityException) {
            if (attemptId != connectAttemptId.get()) return
            isConnecting = false
            onFailed("রাডার কানেক্টের জন্য Nearby Wi-Fi / লোকেশন পারমিশন দিন।")
        } catch (e: Exception) {
            if (attemptId != connectAttemptId.get()) return
            isConnecting = false
            triggerPrimaryPeerDiscover()
            onFailed("Wi-Fi Direct ত্রুটি: ${e.message ?: "অজানা সমস্যা"}")
        }
    }

    /**
     * Automatic ERROR (0) / BUSY (2) recovery:
     *  1. Remove any stale orphaned P2P group + cancel any stuck invite.
     *  2. Run a fresh discoverPeers() to repopulate AOSP mPeers & refresh rotated MACs.
     *  3. Resolve the peer's freshest MAC (by MAC or normalized deviceName) and retry connect() ONCE.
     */
    @SuppressLint("MissingPermission")
    private fun recoverAndRetryConnectOnMain(
        mgr: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        originalMac: String,
        peerNameHint: String,
        attemptId: Long,
        onInitiated: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        runCatching { mgr.cancelConnect(ch, null) }

        fun refreshPeersAndRetry() {
            if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return
            runCatching {
                mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        isP2pDiscoveryActive = true
                    }
                    override fun onFailure(reason: Int) {}
                })
            }
            connectRetryJob?.cancel()
            connectRetryJob = scope.launch {
                delay(1_400L)
                if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return@launch
                runOnMain {
                    if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return@runOnMain
                    runCatching {
                        mgr.requestPeers(ch) { peerList ->
                            if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return@requestPeers
                            val devices = peerList.deviceList.filter { isValidPeerMac(it.deviceAddress) }
                            val normHint = peerNameHint.trim().lowercase()
                            val refreshedMac = devices.firstOrNull {
                                it.deviceAddress.equals(originalMac, ignoreCase = true)
                            }?.deviceAddress ?: if (normHint.isNotBlank()) {
                                devices.firstOrNull {
                                    it.deviceName?.trim()?.lowercase() == normHint
                                }?.deviceAddress
                            } else {
                                null
                            } ?: originalMac

                            issueDirectConnectOnMain(
                                mgr = mgr,
                                ch = ch,
                                macAddress = refreshedMac,
                                peerNameHint = peerNameHint,
                                attemptId = attemptId,
                                allowRetry = false,
                                onInitiated = onInitiated,
                                onFailed = onFailed
                            )
                        }
                    }.onFailure {
                        issueDirectConnectOnMain(
                            mgr = mgr,
                            ch = ch,
                            macAddress = originalMac,
                            peerNameHint = peerNameHint,
                            attemptId = attemptId,
                            allowRetry = false,
                            onInitiated = onInitiated,
                            onFailed = onFailed
                        )
                    }
                }
            }
        }

        runCatching {
            mgr.requestGroupInfo(ch) { group ->
                if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return@requestGroupInfo
                if (group != null) {
                    runCatching {
                        mgr.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() = refreshPeersAndRetry()
                            override fun onFailure(reason: Int) = refreshPeersAndRetry()
                        })
                    }.onFailure { refreshPeersAndRetry() }
                } else {
                    refreshPeersAndRetry()
                }
            }
        }.onFailure {
            refreshPeersAndRetry()
        }
    }

    private fun startConnectionWatcher(attemptId: Long) {
        connectionWatchJob?.cancel()
        connectionWatchJob = scope.launch {
            repeat(22) {
                delay(1_150L)
                if (attemptId != connectAttemptId.get() || !isConnecting || lastGroupFormed) return@launch
                runOnMain { checkConnectionInfoNow() }
            }
        }
    }

    /**
     * Immediately cancels any in-flight Wi-Fi Direct connection request/retry and resumes discovery.
     * Safe to call synchronously from UI cancel button!
     */
    fun cancelPendingConnect() {
        connectAttemptId.incrementAndGet()
        isConnecting = false
        connectRetryJob?.cancel()
        connectRetryJob = null
        connectionWatchJob?.cancel()
        connectionWatchJob = null
        runOnMain {
            val mgr = p2pManager ?: return@runOnMain
            val ch = channel ?: return@runOnMain
            runCatching {
                mgr.cancelConnect(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (isStarted && !isConnecting && !lastGroupFormed) triggerPrimaryPeerDiscover()
                    }
                    override fun onFailure(reason: Int) {
                        if (isStarted && !isConnecting && !lastGroupFormed) triggerPrimaryPeerDiscover()
                    }
                })
            }
            if (lastGroupFormed) {
                lastGroupFormed = false
                runCatching { mgr.removeGroup(ch, null) }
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
        runOnMain {
            val mgr = p2pManager
            val ch = channel
            if (mgr != null && ch != null) {
                runCatching { mgr.stopPeerDiscovery(ch, null) }
            }
        }
    }

    fun disconnectGroup() {
        connectAttemptId.incrementAndGet()
        lastGroupFormed = false
        isConnecting = false
        connectRetryJob?.cancel()
        connectRetryJob = null
        connectionWatchJob?.cancel()
        connectionWatchJob = null
        runOnMain {
            val mgr = p2pManager
            val ch = channel
            if (mgr != null && ch != null) {
                runCatching { mgr.cancelConnect(ch, null) }
                runCatching { mgr.removeGroup(ch, null) }
            }
        }
    }

    fun release() {
        stopDiscovery()
        disconnectGroup()
        runOnMain {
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
            dnsSdSetupDone = false
        }
        liveP2pDevices.clear()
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

    private fun isValidPeerMac(mac: String?): Boolean {
        if (mac.isNullOrBlank()) return false
        return mac != "02:00:00:00:00:00" && mac != "00:00:00:00:00:00"
    }

    companion object {
        const val P2P_TCP_PORT = 49225
        private const val P2P_SERVICE_TYPE = "_jholok._tcp"
        private const val P2P_SERVICE_MARKER = "_jholok"
    }
}
