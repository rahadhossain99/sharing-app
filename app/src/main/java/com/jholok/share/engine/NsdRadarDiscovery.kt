package com.jholok.share.engine

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.jholok.share.model.ConnectionMode
import com.jholok.share.model.NearbyPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Android Native mDNS / NSD (_jholok._tcp.) Radar Discovery.
 * Finds nearby phones in <200ms even on Wi-Fi routers that block raw UDP broadcasts!
 */
class NsdRadarDiscovery(context: Context) {

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val resolveExecutor = Executors.newSingleThreadExecutor()

    private val peersMap = ConcurrentHashMap<String, NearbyPeer>()
    private val _peers = MutableStateFlow<List<NearbyPeer>>(emptyList())
    val peers: StateFlow<List<NearbyPeer>> = _peers.asStateFlow()

    @Volatile private var registeredServiceName: String? = null
    @Volatile private var selfToken: String = ""
    @Volatile private var isDiscovering = false

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val activeServiceCallbacks = HashSet<Any>()

    private val serviceNameToToken = ConcurrentHashMap<String, String>()

    fun start(deviceName: String, tcpPort: Int, token: String) {
        stop()
        val mgr = nsdManager ?: return
        selfToken = token

        // 1. Register our own Jholok service on local mDNS with stable name per device
        val safeServiceName = "Jholok_${token.take(8)}"
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = safeServiceName
            serviceType = SERVICE_TYPE
            port = tcpPort
            setAttribute("name", deviceName.take(36))
            setAttribute("tok", token)
        }

        val regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {
                registeredServiceName = null
            }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = regListener
        runCatching {
            mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
        }

        // 2. Discover nearby Jholok phones via mDNS
        val discListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                isDiscovering = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_jholok")) return
                if (service.serviceName == registeredServiceName || service.serviceName == safeServiceName) return
                resolveServiceCompat(mgr, service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val mappedTok = serviceNameToToken.remove(service.serviceName)
                val removed = if (mappedTok != null) {
                    peersMap.remove(mappedTok) != null
                } else {
                    peersMap.remove(service.serviceName) != null
                }
                if (removed) {
                    publishPeers()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                isDiscovering = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering = false
            }
        }
        discoveryListener = discListener
        runCatching {
            mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        }
    }

    private fun resolveServiceCompat(mgr: NsdManager, service: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val callback = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                        synchronized(activeServiceCallbacks) {
                            activeServiceCallbacks.remove(this)
                        }
                    }
                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        handleResolvedService(info)
                        synchronized(activeServiceCallbacks) {
                            activeServiceCallbacks.remove(this)
                        }
                        runCatching { mgr.unregisterServiceInfoCallback(this) }
                    }
                    override fun onServiceLost() {}
                    override fun onServiceInfoCallbackUnregistered() {
                        synchronized(activeServiceCallbacks) {
                            activeServiceCallbacks.remove(this)
                        }
                    }
                }
                synchronized(activeServiceCallbacks) {
                    activeServiceCallbacks.add(callback)
                }
                mgr.registerServiceInfoCallback(
                    service,
                    resolveExecutor,
                    callback
                )
            }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                mgr.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        handleResolvedService(info)
                    }
                })
            }
        }
    }

    private fun handleResolvedService(info: NsdServiceInfo) {
        val tokBytes = info.attributes["tok"]
        val token = tokBytes?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() } ?: return
        if (token == selfToken) return

        val nameBytes = info.attributes["name"]
        val deviceName = nameBytes?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
            ?: info.serviceName

        val ip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        } else {
            @Suppress("DEPRECATION")
            info.host?.hostAddress
        } ?: return

        if (info.port !in 1..65535) return

        val now = System.currentTimeMillis()
        // Remove any older duplicate entry with the same IP (e.g., stale mDNS registration)
        peersMap.entries.removeIf { (k, existing) -> k != token && existing.ip == ip }
        serviceNameToToken[info.serviceName] = token
        peersMap[token] = NearbyPeer(
            token = token,
            deviceName = deviceName,
            ip = ip,
            port = info.port,
            mode = ConnectionMode.LAN,
            isJholokVerified = true,
            lastSeenMs = now
        )
        publishPeers()
    }

    fun stop() {
        val mgr = nsdManager
        if (mgr != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = synchronized(activeServiceCallbacks) {
                    activeServiceCallbacks.toList().also { activeServiceCallbacks.clear() }
                }
                pending.forEach { cb ->
                    if (cb is NsdManager.ServiceInfoCallback) {
                        runCatching { mgr.unregisterServiceInfoCallback(cb) }
                    }
                }
            }
            discoveryListener?.let { listener ->
                runCatching { mgr.stopServiceDiscovery(listener) }
            }
            registrationListener?.let { listener ->
                runCatching { mgr.unregisterService(listener) }
            }
        }
        isDiscovering = false
        discoveryListener = null
        registrationListener = null
        registeredServiceName = null
        serviceNameToToken.clear()
        peersMap.clear()
        if (_peers.value.isNotEmpty()) {
            _peers.value = emptyList()
        }
    }

    fun release() {
        stop()
        runCatching { resolveExecutor.shutdownNow() }
    }

    private fun publishPeers() {
        val next = peersMap.values
            .map { it.forUi() }
            .sortedBy { it.deviceName.lowercase() }
        if (_peers.value != next) {
            _peers.value = next
        }
    }

    companion object {
        private const val SERVICE_TYPE = "_jholok._tcp."
    }
}
