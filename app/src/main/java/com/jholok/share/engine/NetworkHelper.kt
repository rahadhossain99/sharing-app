package com.jholok.share.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

class NetworkHelper(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager: WifiManager =
        appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivityManager: ConnectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile private var pendingHotspotRunnable: Runnable? = null
    private var clientNetworkCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Multi-layer local IPv4 resolver that works reliably on Android 8..16
     * (including Moto, Samsung, Xiaomi, Pixel) for BOTH Wi-Fi and System Hotspot.
     */
    fun getLocalIpv4Address(): String? {
        // Layer 1: ConnectivityManager LinkProperties (most reliable on Android 11-16)
        getWifiIpFromConnectivityManager()?.let { return it }

        // Layer 2: NetworkInterface scan (covers manual System Hotspot: ap0, swlan0, wlan1, softap, rndis)
        getIpFromNetworkInterfaces(preferHotspotInterface = false)?.let { return it }

        // Layer 3: Legacy WifiManager fallback
        @Suppress("DEPRECATION")
        return try {
            val ipInt = wifiManager.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}.${ipInt shr 24 and 0xff}"
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun getWifiIpFromConnectivityManager(): String? {
        return try {
            val candidates = buildList {
                connectivityManager.activeNetwork?.let { add(it) }
                @Suppress("DEPRECATION")
                connectivityManager.allNetworks.forEach { if (it !in this) add(it) }
            }
            for (net in candidates) {
                val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
                val isLocalTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLocalTransport) continue
                val linkProps = connectivityManager.getLinkProperties(net) ?: continue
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

    private fun getIpFromNetworkInterfaces(preferHotspotInterface: Boolean): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            var hotspotIp: String? = null
            var wifiIp: String? = null
            var siteLocalFallback: String? = null

            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp")) {
                    continue // Skip cellular/VPN interfaces
                }
                val isHotspotIf = name.startsWith("ap") ||
                    name.startsWith("swlan") ||
                    name.startsWith("softap") ||
                    name == "wlan1" ||
                    name == "wlan2"
                val isWifiIf = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("wifi")

                val addresses = Collections.list(nif.inetAddresses)
                for (addr in addresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (isHotspotIf && hotspotIp == null) hotspotIp = host
                        if (isWifiIf && wifiIp == null) wifiIp = host
                        if (addr.isSiteLocalAddress && siteLocalFallback == null) siteLocalFallback = host
                    }
                }
            }
            if (preferHotspotInterface) {
                hotspotIp ?: wifiIp ?: siteLocalFallback
            } else {
                wifiIp ?: hotspotIp ?: siteLocalFallback
            }
        } catch (_: Exception) {
            null
        }
    }

    fun startLocalOnlyHotspot(
        onStarted: (ssid: String, passphrase: String, ip: String) -> Unit,
        onFailed: (String) -> Unit
    ) {
        stopLocalOnlyHotspot()

        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        hotspotReservation = reservation
                        val credentials = extractHotspotCredentials(reservation)
                        if (credentials == null) {
                            stopLocalOnlyHotspot()
                            onFailed("হটস্পটের তথ্য পাওয়া যায়নি। আবার চেষ্টা করুন।")
                            return
                        }
                        val (ssid, passphrase) = credentials
                        // Give the SoftAP interface ~250ms to bind its IPv4 address cleanly
                        val runnable = Runnable {
                            if (hotspotReservation !== reservation) return@Runnable
                            Thread {
                                val ip = resolveHotspotIp()
                                if (hotspotReservation === reservation) {
                                    onStarted(ssid, passphrase, ip)
                                }
                            }.start()
                        }
                        pendingHotspotRunnable = runnable
                        mainHandler.postDelayed(runnable, 250L)
                    }

                    override fun onStopped() {
                        pendingHotspotRunnable?.let { mainHandler.removeCallbacks(it) }
                        pendingHotspotRunnable = null
                        hotspotReservation = null
                    }

                    override fun onFailed(reason: Int) {
                        pendingHotspotRunnable?.let { mainHandler.removeCallbacks(it) }
                        pendingHotspotRunnable = null
                        hotspotReservation = null
                        val message = when (reason) {
                            ERROR_NO_CHANNEL -> "হটস্পট চালু করার মতো Wi-Fi চ্যানেল পাওয়া যায়নি।"
                            ERROR_GENERIC -> "অফলাইন হটস্পট চালু করা যায়নি। Wi-Fi ও লোকেশন চালু আছে কিনা দেখুন।"
                            ERROR_INCOMPATIBLE_MODE -> "ফোনের সিস্টেম হটস্পট ইতিমধ্যেই চালু আছে। 'অটো Wi-Fi / হটস্পট' মোড ব্যবহার করুন।"
                            ERROR_TETHERING_DISALLOWED -> "এই ডিভাইসে হটস্পট চালু করার অনুমতি নেই।"
                            else -> "হটস্পট চালু হয়নি (কোড: $reason)।"
                        }
                        onFailed(message)
                    }
                },
                mainHandler
            )
        } catch (se: SecurityException) {
            onFailed("অফলাইন হটস্পটের জন্য Nearby Wi-Fi / লোকেশন পারমিশন দিন।")
        } catch (ise: IllegalStateException) {
            onFailed("এই মুহূর্তে হটস্পট চালু করা যাচ্ছে না: ${ise.message}")
        } catch (e: Exception) {
            onFailed("হটস্পট ত্রুটি: ${e.message ?: "অজানা সমস্যা"}")
        }
    }

    fun stopLocalOnlyHotspot() {
        pendingHotspotRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingHotspotRunnable = null
        try {
            hotspotReservation?.close()
        } catch (_: Exception) {
            // Safe ignore on teardown
        } finally {
            hotspotReservation = null
        }
    }

    fun connectToHotspot(
        ssid: String,
        passphrase: String,
        onConnected: (Network) -> Unit,
        onFailed: (String) -> Unit
    ) {
        disconnectHotspotClient()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onFailed("অটো-হটস্পট কানেক্ট Android 10 বা তার উপরের ফোনে কাজ করে।")
            return
        }

        if (ssid.isBlank()) {
            onFailed("হটস্পট SSID খালি।")
            return
        }

        val delivered = AtomicBoolean(false)

        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
        if (passphrase.isNotBlank()) {
            specifierBuilder.setWpa2Passphrase(passphrase)
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (delivered.compareAndSet(false, true)) {
                    onConnected(network)
                }
            }

            override fun onUnavailable() {
                if (delivered.compareAndSet(false, true)) {
                    disconnectHotspotClient()
                    onFailed("হটস্পট '$ssid'-এ কানেক্ট করা যায়নি বা বাতিল করা হয়েছে।")
                }
            }

            override fun onLost(network: Network) {
                // Transfer engine handles active socket EOF/IOException
            }
        }

        clientNetworkCallback = callback
        try {
            connectivityManager.requestNetwork(request, callback)
        } catch (se: SecurityException) {
            clientNetworkCallback = null
            if (delivered.compareAndSet(false, true)) {
                onFailed("Wi-Fi হটস্পটে কানেক্ট করার পারমিশন নেই।")
            }
        } catch (e: Exception) {
            clientNetworkCallback = null
            if (delivered.compareAndSet(false, true)) {
                onFailed("নেটওয়ার্ক কানেক্ট ত্রুটি: ${e.message ?: "অজানা সমস্যা"}")
            }
        }
    }

    private var localObserverCallback: ConnectivityManager.NetworkCallback? = null
    private var networkChangeDebounce: Runnable? = null

    fun startLocalNetworkObserver(onNetworkChanged: () -> Unit) {
        stopLocalNetworkObserver()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        fun scheduleNotify() {
            networkChangeDebounce?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable { onNetworkChanged() }
            networkChangeDebounce = r
            mainHandler.postDelayed(r, 350L)
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scheduleNotify()
            }

            override fun onLinkPropertiesChanged(
                network: Network,
                linkProperties: android.net.LinkProperties
            ) {
                scheduleNotify()
            }

            override fun onLost(network: Network) {
                scheduleNotify()
            }
        }
        localObserverCallback = callback
        runCatching {
            connectivityManager.registerNetworkCallback(request, callback)
        }
    }

    fun stopLocalNetworkObserver() {
        networkChangeDebounce?.let { mainHandler.removeCallbacks(it) }
        networkChangeDebounce = null
        val cb = localObserverCallback ?: return
        localObserverCallback = null
        runCatching { connectivityManager.unregisterNetworkCallback(cb) }
    }

    fun disconnectHotspotClient() {
        val cb = clientNetworkCallback ?: return
        clientNetworkCallback = null
        try {
            connectivityManager.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
            // Already unregistered
        }
    }

    private fun extractHotspotCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation
    ): Pair<String, String>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = reservation.softApConfiguration
            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.bytes?.toString(Charsets.UTF_8)
                    ?: @Suppress("DEPRECATION") config.ssid
            } else {
                @Suppress("DEPRECATION") config.ssid
            }
            val ssid = rawSsid?.trim('"').orEmpty()
            val passphrase = config.passphrase.orEmpty()
            if (ssid.isBlank()) null else ssid to passphrase
        } else {
            @Suppress("DEPRECATION")
            val wifiConfig = reservation.wifiConfiguration ?: return null
            @Suppress("DEPRECATION")
            val ssid = wifiConfig.SSID?.trim('"').orEmpty()
            @Suppress("DEPRECATION")
            val passphrase = wifiConfig.preSharedKey?.trim('"').orEmpty()
            if (ssid.isBlank()) null else ssid to passphrase
        }
    }

    private fun resolveHotspotIp(): String {
        val hotspotDetected = getIpFromNetworkInterfaces(preferHotspotInterface = true)
        if (!hotspotDetected.isNullOrBlank()) return hotspotDetected
        return DEFAULT_HOTSPOT_HOST_IP
    }

    companion object {
        private const val DEFAULT_HOTSPOT_HOST_IP = "192.168.43.1"
    }
}
