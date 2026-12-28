package com.jholok.share.engine

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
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

/**
 * Pure Offline Wi-Fi Direct (Wi-Fi P2P) Radar Engine (v4.0 Fixed for Android 13-16).
 * Uses RECEIVER_EXPORTED for system Wi-Fi P2P broadcasts + 4.5s active peer polling.
 */
class WifiDirectRadarEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val onGroupFormed: (isGroupOwner: Boolean, groupOwnerIp: String) -> Unit,
    private val onGroupDisconnected: () -> Unit
) {
    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val p2pManager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val peers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    private val _isWifiEnabled = MutableStateFlow(isWifiSwitchOn())
    val isWifiEnabled: StateFlow<Boolean> = _isWifiEnabled.asStateFlow()

    private var receiverRegistered = false
    private var discoveryLoopJob: Job? = null
    @Volatile private var lastGroupFormed = false

    private val p2pReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    _isWifiEnabled.value = enabled || isWifiSwitchOn()
                    if (!enabled) {
                        _peers.value = emptyList()
                    } else {
                        triggerSingleDiscover()
                    }
                }

                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val on = isWifiSwitchOn()
                    _isWifiEnabled.value = on
                    if (on) triggerSingleDiscover()
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    pollPeersNow()
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val mgr = p2pManager ?: return
                    val ch = channel ?: return
                    runCatching {
                        mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                            if (info != null && info.groupFormed) {
                                val ownerIp = info.groupOwnerAddress?.hostAddress
                                if (!ownerIp.isNullOrBlank() && !lastGroupFormed) {
                                    lastGroupFormed = true
                                    onGroupFormed(info.isGroupOwner, ownerIp)
                                }
                            } else if (lastGroupFormed) {
                                lastGroupFormed = false
                                onGroupDisconnected()
                            }
                        }
                    }
                }
            }
        }
    }

    fun isWifiSwitchOn(): Boolean {
        return runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    private fun pollPeersNow() {
        val mgr = p2pManager ?: return
        val ch = channel ?: return
        runCatching {
            mgr.requestPeers(ch) { peerList ->
                val now = System.currentTimeMillis()
                val mapped = peerList.deviceList.mapNotNull { device ->
                    if (device.deviceAddress.isNullOrBlank()) return@mapNotNull null
                    NearbyPeer(
                        token = "p2p_${device.deviceAddress}",
                        deviceName = device.deviceName.ifBlank { "অন্য Android ফোন" },
                        ip = "",
                        port = P2P_TCP_PORT,
                        mode = ConnectionMode.WIFI_DIRECT,
                        macAddress = device.deviceAddress,
                        lastSeenMs = now
                    )
                }
                _peers.value = mapped
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun triggerSingleDiscover() {
        val mgr = p2pManager ?: return
        val ch = channel ?: return
        if (!_isWifiEnabled.value || lastGroupFormed) return
        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    pollPeersNow()
                }
                override fun onFailure(reason: Int) {}
            })
        }
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery() {
        _isWifiEnabled.value = isWifiSwitchOn()
        val mgr = p2pManager ?: return
        if (channel == null) {
            channel = runCatching {
                mgr.initialize(appContext, Looper.getMainLooper()) {
                    channel = null
                }
            }.getOrNull()
        }
        registerReceiverIfNeeded()

        discoveryLoopJob?.cancel()
        discoveryLoopJob = scope.launch {
            while (isActive) {
                _isWifiEnabled.value = isWifiSwitchOn()
                if (_isWifiEnabled.value && !lastGroupFormed) {
                    triggerSingleDiscover()
                    delay(1_200L)
                    pollPeersNow()
                }
                delay(4_500L)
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
        val ch = channel
        if (mgr == null || ch == null) {
            onFailed("এই ফোনে Wi-Fi Direct চালু করা যায়নি।")
            return
        }
        val config = WifiP2pConfig().apply {
            deviceAddress = macAddress
            wps.setup = WpsInfo.PBC
        }
        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    onInitiated()
                }

                override fun onFailure(reason: Int) {
                    val msg = when (reason) {
                        WifiP2pManager.BUSY -> "Wi-Fi Direct ব্যস্ত আছে, ২ সেকেন্ড পর আবার ট্যাপ করুন।"
                        WifiP2pManager.P2P_UNSUPPORTED -> "এই ডিভাইসে Wi-Fi Direct সাপোর্ট করে না।"
                        else -> "কানেকশন শুরু করা যায়নি (কোড: $reason)। Wi-Fi ও লোকেশন অন আছে কিনা দেখুন।"
                    }
                    onFailed(msg)
                }
            })
        } catch (_: SecurityException) {
            onFailed("রাডার কানেক্টের জন্য Nearby Wi-Fi ও লোকেশন পারমিশন দিন।")
        } catch (e: Exception) {
            onFailed("Wi-Fi Direct ত্রুটি: ${e.message ?: "অজানা সমস্যা"}")
        }
    }

    fun stopDiscovery() {
        discoveryLoopJob?.cancel()
        discoveryLoopJob = null
        val mgr = p2pManager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.stopPeerDiscovery(ch, null) }
        }
    }

    fun disconnectGroup() {
        lastGroupFormed = false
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
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(p2pReceiver) }
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
        channel = null
        _peers.value = emptyList()
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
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
    }
}
