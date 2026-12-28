package com.jholok.share.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

class NetworkHelper(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager: WifiManager? =
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val locationManager: LocationManager? =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var localObserverCallback: ConnectivityManager.NetworkCallback? = null
    private var networkChangeDebounce: Runnable? = null

    fun isWifiSwitchOn(): Boolean {
        return runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
    }

    fun hasRadarPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun isLocationEnabled(): Boolean {
        val lm = locationManager ?: return true
        return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(true)
    }

    /**
     * On Android 8..12, Android's Wi-Fi Direct hardware scanner requires the system Location
     * switch to be ON to discover nearby peers.
     */
    fun needsLocationToggleForRadar(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !isLocationEnabled()
    }

    /**
     * Multi-layer local LAN IPv4 resolver that works reliably on Android 8..16
     * for Wi-Fi routers (even with ZERO internet!) and phone hotspots, while
     * intentionally excluding cellular, VPN, and Wi-Fi Direct p2p interfaces.
     */
    fun getLocalIpv4Address(): String? {
        getWifiIpFromConnectivityManager()?.let { return it }
        getIpFromNetworkInterfaces()?.let { return it }

        @Suppress("DEPRECATION")
        return try {
            val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}.${ipInt shr 24 and 0xff}"
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Returns the local IPv4 address bound to the active Wi-Fi Direct P2P interface
     * (e.g., p2p-wlan0-0 -> 192.168.49.x, or any non-cellular interface on the same /24
     * subnet as [groupOwnerIp]). Binding client TCP sockets to this address forces Linux
     * routing over Wi-Fi Direct even when 4G/5G Mobile Data is enabled!
     */
    fun getP2pLocalIpv4Address(groupOwnerIp: String? = null): String? {
        return try {
            val ownerPrefix = groupOwnerIp
                ?.takeIf { it.count { c -> c == '.' } == 3 }
                ?.substringBeforeLast('.')
                ?.plus(".")
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            var subnetMatch: String? = null
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") ||
                    name.startsWith("tun") || name.startsWith("ppp")
                ) {
                    continue
                }
                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (host == groupOwnerIp) continue
                        if (name.startsWith("p2p")) return host
                        if (ownerPrefix != null && host.startsWith(ownerPrefix) && subnetMatch == null) {
                            subnetMatch = host
                        }
                    }
                }
            }
            subnetMatch
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Finds the connected Wi-Fi (or Ethernet) Android [Network] even when the router has
     * NO internet connection. Using its [Network.socketFactory] ensures local LAN sockets
     * never get routed out over 4G/5G Mobile Data!
     */
    fun findLocalWifiNetwork(): Network? {
        val cm = connectivityManager ?: return null
        return try {
            val candidates = buildList {
                cm.activeNetwork?.let { add(it) }
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { if (it !in this) add(it) }
            }
            for (net in candidates) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                val isLocalTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLocalTransport) continue
                val linkProps = cm.getLinkProperties(net) ?: continue
                val hasValidV4 = linkProps.linkAddresses.any { la ->
                    val addr = la.address
                    addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress
                }
                if (hasValidV4) return net
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Returns the active Wi-Fi / LAN [NetworkInterface] for binding UDP multicast sockets
     * so multicast beacons stay on Wi-Fi instead of cellular interfaces.
     */
    fun getWifiNetworkInterface(): NetworkInterface? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            var fallback: NetworkInterface? = null
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback || !nif.supportsMulticast()) continue
                val name = nif.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") ||
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("p2p")
                ) {
                    continue
                }
                val hasV4 = Collections.list(nif.inetAddresses).any {
                    it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress
                }
                if (!hasV4) continue
                if (name.startsWith("wlan") || name.startsWith("wifi")) return nif
                if (fallback == null) fallback = nif
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    private fun getWifiIpFromConnectivityManager(): String? {
        val cm = connectivityManager ?: return null
        return try {
            val candidates = buildList {
                cm.activeNetwork?.let { add(it) }
                @Suppress("DEPRECATION")
                cm.allNetworks.forEach { if (it !in this) add(it) }
            }
            for (net in candidates) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                val isLocalTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLocalTransport) continue
                val linkProps = cm.getLinkProperties(net) ?: continue
                for (la in linkProps.linkAddresses) {
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress
                        if (!host.isNullOrBlank()) return host
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun getIpFromNetworkInterfaces(): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            var wifiIp: String? = null
            var apIp: String? = null
            var siteLocalFallback: String? = null

            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") ||
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("p2p")
                ) {
                    continue
                }
                val isApIf = name.startsWith("ap") ||
                    name.startsWith("swlan") ||
                    name.startsWith("softap") ||
                    name == "wlan1" ||
                    name == "wlan2"
                val isWifiIf = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("wifi")

                for (addr in Collections.list(nif.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (isWifiIf && !isApIf && wifiIp == null) wifiIp = host
                        if (isApIf && apIp == null) apIp = host
                        if (addr.isSiteLocalAddress && siteLocalFallback == null) siteLocalFallback = host
                    }
                }
            }
            wifiIp ?: apIp ?: siteLocalFallback
        } catch (_: Exception) {
            null
        }
    }

    fun startLocalNetworkObserver(onNetworkChanged: () -> Unit) {
        stopLocalNetworkObserver()
        val cm = connectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        fun scheduleNotify() {
            networkChangeDebounce?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable { onNetworkChanged() }
            networkChangeDebounce = r
            mainHandler.postDelayed(r, 320L)
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleNotify()

            override fun onLinkPropertiesChanged(
                network: Network,
                linkProperties: android.net.LinkProperties
            ) = scheduleNotify()

            override fun onLost(network: Network) = scheduleNotify()
        }
        localObserverCallback = callback
        runCatching {
            cm.registerNetworkCallback(request, callback)
        }
    }

    fun stopLocalNetworkObserver() {
        networkChangeDebounce?.let { mainHandler.removeCallbacks(it) }
        networkChangeDebounce = null
        val cb = localObserverCallback ?: return
        localObserverCallback = null
        runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
    }
}
