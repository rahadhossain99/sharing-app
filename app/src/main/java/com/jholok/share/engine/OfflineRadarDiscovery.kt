package com.jholok.share.engine

import android.content.Context
import android.net.wifi.WifiManager
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.NearbyPeer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * High-frequency Offline UDP Broadcast + Multicast Radar (700ms pulse).
 */
class OfflineRadarDiscovery(
    private val context: Context,
    private val scope: CoroutineScope,
    private val port: Int = RADAR_UDP_PORT,
    private val beaconIntervalMs: Long = 700L,
    private val peerTtlMs: Long = 6_500L
) {
    private val peersMap = ConcurrentHashMap<String, NearbyPeer>()
    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val peers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    @Volatile private var advertisedState: AdvertisedBeacon? = null
    @Volatile private var running = false

    private var broadcastJob: Job? = null
    private var listenJob: Job? = null
    private var multicastListenJob: Job? = null
    private var pruneJob: Job? = null
    @Volatile private var listenSocket: DatagramSocket? = null
    @Volatile private var multicastSocket: MulticastSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    data class AdvertisedBeacon(
        val deviceName: String,
        val ip: String,
        val tcpPort: Int,
        val token: String,
        val mode: ConnectionMode
    )

    fun start(beacon: AdvertisedBeacon) {
        advertisedState = beacon
        if (running) return
        running = true
        acquireMulticastLock()

        listenJob = scope.launch(Dispatchers.IO) { runBroadcastListener() }
        multicastListenJob = scope.launch(Dispatchers.IO) { runMulticastListener() }
        broadcastJob = scope.launch(Dispatchers.IO) { runBroadcaster() }
        pruneJob = scope.launch(Dispatchers.Default) { runPruner() }
    }

    fun updateBeacon(beacon: AdvertisedBeacon) {
        advertisedState = beacon
    }

    fun stop() {
        running = false
        broadcastJob?.cancel()
        listenJob?.cancel()
        multicastListenJob?.cancel()
        pruneJob?.cancel()
        runCatching { listenSocket?.close() }
        runCatching { multicastSocket?.close() }
        listenSocket = null
        multicastSocket = null
        releaseMulticastLock()
        peersMap.clear()
        _peers.value = emptyList()
    }

    private suspend fun runBroadcaster() {
        val sendSocket = runCatching {
            DatagramSocket().apply {
                broadcast = true
                reuseAddress = true
            }
        }.getOrNull() ?: return

        val multicastGroup = runCatching { InetAddress.getByName(MULTICAST_GROUP_IP) }.getOrNull()

        try {
            while (scope.isActive && running) {
                val state = advertisedState
                if (state != null && state.ip.isNotBlank() && state.tcpPort > 0) {
                    val bytes = encodeBeacon(state)
                    for (addr in resolveBroadcastTargets()) {
                        runCatching {
                            sendSocket.send(DatagramPacket(bytes, bytes.size, addr, port))
                        }
                    }
                    if (multicastGroup != null) {
                        runCatching {
                            sendSocket.send(DatagramPacket(bytes, bytes.size, multicastGroup, MULTICAST_PORT))
                        }
                    }
                }
                delay(beaconIntervalMs)
            }
        } finally {
            runCatching { sendSocket.close() }
        }
    }

    private suspend fun runBroadcastListener() {
        val socket = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1_200
                bind(InetSocketAddress(port))
            }
        }.getOrNull() ?: return
        if (!running) {
            runCatching { socket.close() }
            return
        }
        listenSocket = socket

        val buffer = ByteArray(2048)
        try {
            while (scope.isActive && running) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    handleIncomingPacket(packet)
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        } finally {
            runCatching { socket.close() }
            if (listenSocket === socket) listenSocket = null
        }
    }

    private suspend fun runMulticastListener() {
        val group = runCatching { InetAddress.getByName(MULTICAST_GROUP_IP) }.getOrNull() ?: return
        val socket = runCatching {
            MulticastSocket(MULTICAST_PORT).apply {
                reuseAddress = true
                soTimeout = 1_200
                @Suppress("DEPRECATION")
                joinGroup(group)
            }
        }.getOrNull() ?: return
        if (!running) {
            runCatching {
                @Suppress("DEPRECATION")
                socket.leaveGroup(group)
            }
            runCatching { socket.close() }
            return
        }
        multicastSocket = socket

        val buffer = ByteArray(2048)
        try {
            while (scope.isActive && running) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                    handleIncomingPacket(packet)
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        } finally {
            runCatching {
                @Suppress("DEPRECATION")
                socket.leaveGroup(group)
            }
            runCatching { socket.close() }
            if (multicastSocket === socket) multicastSocket = null
        }
    }

    private fun handleIncomingPacket(packet: DatagramPacket) {
        val jsonStr = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
        val peer = decodeBeacon(jsonStr, packet.address?.hostAddress) ?: return
        val self = advertisedState
        if (peer.token == self?.token) return
        if (self != null && peer.ip == self.ip) return

        peersMap.entries.removeIf { (k, existing) -> k != peer.token && existing.ip == peer.ip }
        peersMap[peer.token] = peer
        publishPeers()
    }

    private suspend fun runPruner() {
        while (scope.isActive && running) {
            delay(2_000L)
            val now = System.currentTimeMillis()
            val removed = peersMap.entries.removeIf { (_, peer) ->
                (now - peer.lastSeenMs) > peerTtlMs
            }
            if (removed) publishPeers()
        }
    }

    private fun publishPeers() {
        _peers.value = peersMap.values.sortedByDescending { it.lastSeenMs }
    }

    private fun encodeBeacon(state: AdvertisedBeacon): ByteArray = JSONObject().apply {
        put("proto", "jholok_v2")
        put("name", state.deviceName)
        put("ip", state.ip)
        put("port", state.tcpPort)
        put("token", state.token)
        put("mode", state.mode.name)
    }.toString().toByteArray(Charsets.UTF_8)

    private fun decodeBeacon(raw: String, sourceIp: String?): NearbyPeer? = runCatching {
        val obj = JSONObject(raw)
        if (obj.optString("proto") != "jholok_v2") return@runCatching null
        val token = obj.optString("token").takeIf { it.isNotBlank() } ?: return@runCatching null
        val ip = obj.optString("ip").takeIf { it.isNotBlank() } ?: sourceIp ?: return@runCatching null
        val tcpPort = obj.optInt("port", -1)
        if (tcpPort !in 1..65535) return@runCatching null
        val name = obj.optString("name", "ঝলক ডিভাইস")
        val mode = runCatching { ConnectionMode.valueOf(obj.optString("mode")) }
            .getOrDefault(ConnectionMode.LAN)

        NearbyPeer(
            token = token,
            deviceName = name,
            ip = ip,
            port = tcpPort,
            mode = mode,
            lastSeenMs = System.currentTimeMillis()
        )
    }.getOrNull()

    private fun resolveBroadcastTargets(): Set<InetAddress> {
        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                for (ifaceAddr in nif.interfaceAddresses) {
                    if (ifaceAddr.address is Inet4Address) {
                        ifaceAddr.broadcast?.let { targets.add(it) }
                    }
                }
            }
        }
        return targets
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("jholok_radar_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    companion object {
        const val RADAR_UDP_PORT = 49221
        const val MULTICAST_PORT = 49222
        const val MULTICAST_GROUP_IP = "239.255.49.221"
    }
}
