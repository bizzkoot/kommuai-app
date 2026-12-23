package com.kommu.companion.ble

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

object Ka2HotspotConnector {

    private var activeCallback: ConnectivityManager.NetworkCallback? = null
    private var activeSsid: String? = null
    private var activeNetwork: Network? = null

    private val _connectedSsid = MutableStateFlow<String?>(null)
    val connectedSsid: StateFlow<String?> = _connectedSsid.asStateFlow()

    suspend fun isServerReachable(baseUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("$baseUrl/health").openConnection() as HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2000
            }
            val code = conn.responseCode
            conn.disconnect()
            code == 200
        }.getOrDefault(false)
    }

    /**
     * Prompts Android 10+ to join KA2's Wi-Fi hotspot and binds the app process
     * to that network so 10.42.0.1:8089 routes directly to KA2 even when cellular is active.
     * Reuses an existing binding for the same SSID instead of tearing it down between clips.
     */
    suspend fun ensureConnected(
        context: Context,
        baseUrl: String,
        ssid: String?,
        password: String?,
    ): Result<Unit> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        // Fast path: reuse existing active binding for the same KA2 hotspot
        val existingNet = activeNetwork
        if (activeCallback != null && !ssid.isNullOrBlank() && activeSsid == ssid && existingNet != null) {
            cm.bindProcessToNetwork(existingNet)
            if (isServerReachable(baseUrl) || isServerReachable(baseUrl)) {
                _connectedSsid.value = ssid
                return Result.success(Unit)
            }
        }

        if (isServerReachable(baseUrl)) {
            if (!ssid.isNullOrBlank()) _connectedSsid.value = ssid
            return Result.success(Unit)
        }
        if (ssid.isNullOrBlank() || password.isNullOrBlank()) {
            return Result.failure(IllegalStateException("KA2 hotspot credentials missing"))
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Please connect Wi-Fi to $ssid manually"))
        }

        disconnect(context)

        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(password)
            .build()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val network = withTimeoutOrNull(20_000L) {
            suspendCancellableCoroutine<Network?> { cont ->
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(net: Network) {
                        activeNetwork = net
                        activeSsid = ssid
                        _connectedSsid.value = ssid
                        cm.bindProcessToNetwork(net)
                        if (cont.isActive) cont.resume(net)
                    }

                    override fun onLost(net: Network) {
                        if (activeNetwork == net) {
                            activeNetwork = null
                            activeSsid = null
                            _connectedSsid.value = null
                            cm.bindProcessToNetwork(null)
                        }
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }
                }
                activeCallback = cb
                cm.requestNetwork(request, cb)
                cont.invokeOnCancellation {
                    if (activeCallback === cb) {
                        cm.bindProcessToNetwork(null)
                        activeCallback = null
                        activeNetwork = null
                        activeSsid = null
                        _connectedSsid.value = null
                    }
                    runCatching { cm.unregisterNetworkCallback(cb) }
                }
            }
        }

        if (network == null) {
            disconnect(context)
            return Result.failure(IllegalStateException("Could not join KA2 Wi-Fi ($ssid)"))
        }

        return if (isServerReachable(baseUrl)) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Joined $ssid, but $baseUrl/health did not respond"))
        }
    }

    fun disconnect(context: Context) {
        val cb = activeCallback
        activeCallback = null
        activeNetwork = null
        activeSsid = null
        _connectedSsid.value = null
        if (cb == null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.bindProcessToNetwork(null)
        runCatching { cm.unregisterNetworkCallback(cb) }
    }
}
