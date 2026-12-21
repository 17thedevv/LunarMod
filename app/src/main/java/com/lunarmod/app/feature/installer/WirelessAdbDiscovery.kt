package com.lunarmod.app.feature.installer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class WirelessAdbSnapshot(
    val usbDebuggingEnabled: Boolean,
    val wifiDebuggingEnabled: Boolean?,
    val connectEndpoint: String?,
    val pairingEndpoint: String?,
    val localIpv4: String?,
)

/**
 * Discovers active Android Wireless Debugging endpoints using the official documented
 * NsdManager mDNS protocol (`_adb-tls-connect._tcp.` and `_adb-tls-pairing._tcp.`).
 */
internal object WirelessAdbDiscovery {
    private const val CONNECT_SERVICE = "_adb-tls-connect._tcp."
    private const val PAIRING_SERVICE = "_adb-tls-pairing._tcp."

    suspend fun inspect(context: Context, timeoutMs: Long = 1_800L): WirelessAdbSnapshot = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val usb = runCatching {
            Settings.Global.getInt(app.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        }.getOrDefault(false)
        val wifi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (runCatching { Settings.Global.getString(app.contentResolver, "adb_wifi_enabled") }.getOrNull()) {
                "1" -> true
                "0" -> false
                else -> null
            }
        } else {
            false
        }
        val localIp = findLocalIpv4()
        val nsd = app.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val connect = if (nsd != null && wifi != false) discoverOne(nsd, CONNECT_SERVICE, timeoutMs) else null
        val pairing = if (nsd != null && wifi != false && connect == null) discoverOne(nsd, PAIRING_SERVICE, 800L) else null
        WirelessAdbSnapshot(
            usbDebuggingEnabled = usb,
            wifiDebuggingEnabled = wifi,
            connectEndpoint = connect,
            pairingEndpoint = pairing,
            localIpv4 = localIp,
        )
    }

    private val safeCallbackExecutor = Executor { runnable -> runCatching { runnable.run() } }

    private suspend fun discoverOne(nsd: NsdManager, serviceType: String, timeoutMs: Long): String? {
        val result = CompletableDeferred<String?>()
        var registeredCallback: Any? = null
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                result.complete(null)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (result.isCompleted) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val cb = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            result.complete(null)
                        }
                        override fun onServiceUpdated(info: NsdServiceInfo) {
                            val host = info.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                                ?: info.hostAddresses.firstOrNull()?.hostAddress
                            if (!host.isNullOrBlank() && info.port > 0) {
                                result.complete("$host:${info.port}")
                            }
                        }
                        override fun onServiceLost() = Unit
                        override fun onServiceInfoCallbackUnregistered() = Unit
                    }
                    registeredCallback = cb
                    runCatching { nsd.registerServiceInfoCallback(serviceInfo, safeCallbackExecutor, cb) }
                        .onFailure { result.complete(null) }
                } else {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            result.complete(null)
                        }
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = info.host?.hostAddress
                            if (!host.isNullOrBlank() && info.port > 0) {
                                result.complete("$host:${info.port}")
                            }
                        }
                    })
                }
            }
        }
        return try {
            runCatching {
                nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            }.onFailure {
                result.complete(null)
            }
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            runCatching { nsd.stopServiceDiscovery(discoveryListener) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                (registeredCallback as? NsdManager.ServiceInfoCallback)?.let { cb ->
                    runCatching { nsd.unregisterServiceInfoCallback(cb) }
                }
            }
        }
    }

    private fun findLocalIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.asSequence()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.asSequence() }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()
}
