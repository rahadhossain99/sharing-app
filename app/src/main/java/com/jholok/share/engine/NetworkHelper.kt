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

    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var clientNetworkCallback: ConnectivityManager.NetworkCallback? = null

    fun getLocalIpv4Address(): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            var fallbackIp: String? = null

            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val isPreferred = name.startsWith("wlan") || name.startsWith("ap")

                val addresses = Collections.list(nif.inetAddresses)
                for (addr in addresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (isPreferred) return host
                        if (fallbackIp == null) fallbackIp = host
                    }
                }
            }
            fallbackIp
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
                        val ip = resolveHotspotIp()
                        onStarted(ssid, passphrase, ip)
                    }

                    override fun onStopped() {
                        hotspotReservation = null
                    }

                    override fun onFailed(reason: Int) {
                        hotspotReservation = null
                        val message = when (reason) {
                            ERROR_NO_CHANNEL -> "হটস্পট চালু করার মতো Wi-Fi চ্যানেল পাওয়া যায়নি।"
                            ERROR_GENERIC -> "অফলাইন হটস্পট চালু করা যায়নি। Wi-Fi ও লোকেশন চালু আছে কিনা দেখুন।"
                            ERROR_INCOMPATIBLE_MODE -> "ফোনের বর্তমান হটস্পট/Wi-Fi মোডের সাথে এটি মিলছে না। সিস্টেম হটস্পট বন্ধ করে চেষ্টা করুন।"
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
            onFailed("অটো-হটস্পট কানেক্ট Android 10 বা তার উপরের ফোনে কাজ করে। একই Wi-Fi মোড ব্যবহার করুন।")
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
        val detected = getLocalIpv4Address()
        if (!detected.isNullOrBlank()) return detected
        return DEFAULT_HOTSPOT_HOST_IP
    }

    companion object {
        private const val DEFAULT_HOTSPOT_HOST_IP = "192.168.43.1"
    }
}
