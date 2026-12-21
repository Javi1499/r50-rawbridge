package com.rawbridge.r50.core.ptpip.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.SocketFactory

/**
 * Manages network inspection and explicit Wi-Fi socket binding on Android 10–16 (S24 Ultra).
 *
 * When connected to a Canon EOS R50 Wi-Fi AP without internet access, Android normally routes
 * sockets over cellular data. Binding a [NetworkCallback] via [WifiNetworkSpecifier] (with
 * `NET_CAPABILITY_INTERNET` removed) guarantees PTP/IP sockets remain pinned to the camera LAN.
 */
@Singleton
class CameraNetworkManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _diagnostics = MutableStateFlow(NetworkDiagnostics())
    val diagnostics: StateFlow<NetworkDiagnostics> = _diagnostics.asStateFlow()

    @Volatile
    private var boundCameraNetwork: Network? = null
    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    fun inspectNetwork(): NetworkDiagnostics {
        var wifiNetwork: Network? = null
        var vpnActive = false
        var privateDnsActive = false
        var privateDnsHost: String? = null
        var wifiIp: String? = null

        @Suppress("DEPRECATION")
        val allNetworks = connectivityManager.allNetworks
        for (network in allNetworks) {
            val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                vpnActive = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && wifiNetwork == null) {
                wifiNetwork = network
                val linkProps = connectivityManager.getLinkProperties(network)
                wifiIp = linkProps?.linkAddresses
                    ?.map { it.address }
                    ?.filterIsInstance<Inet4Address>()
                    ?.firstOrNull { !it.isLoopbackAddress }
                    ?.hostAddress
                if (linkProps != null) {
                    privateDnsActive = linkProps.isPrivateDnsActive
                    privateDnsHost = linkProps.privateDnsServerName
                }
            }
        }

        val activeProps = connectivityManager.getLinkProperties(connectivityManager.activeNetwork)
        if (activeProps?.isPrivateDnsActive == true) {
            privateDnsActive = true
            privateDnsHost = privateDnsHost ?: activeProps.privateDnsServerName
        }

        val warnings = mutableListOf<String>()
        if (vpnActive) {
            warnings += "VPN activa detectada: puede bloquear o desviar el tráfico local PTP/IP (puerto 15740). Desactívala o excluye R50 RawBridge."
        }
        if (privateDnsActive) {
            val dnsLabel = privateDnsHost ?: "estricto"
            warnings += "DNS privado activo ($dnsLabel): en el AP Wi-Fi de la cámara sin internet puede provocar desconexiones o advertencias del sistema."
        }
        if (wifiNetwork == null && boundCameraNetwork == null) {
            warnings += "No hay conexión Wi-Fi activa. Conéctate al AP de la Canon EOS R50 o a la misma LAN."
        }

        val subnet = wifiIp?.substringBeforeLast('.')
        val result = NetworkDiagnostics(
            isWifiConnected = wifiNetwork != null || boundCameraNetwork != null,
            wifiIpAddress = wifiIp,
            subnetPrefix = subnet,
            isVpnActive = vpnActive,
            isPrivateDnsActive = privateDnsActive,
            privateDnsServerName = privateDnsHost,
            isBoundToCameraNetwork = boundCameraNetwork != null,
            warnings = warnings,
        )
        _diagnostics.value = result
        return result
    }

    /**
     * Requests a peer-to-peer Wi-Fi binding to the Canon EOS R50 AP using [WifiNetworkSpecifier].
     * Does not require internet capability, keeping the S24 Ultra traffic pinned to the camera.
     */
    fun requestCameraWifiNetwork(
        ssid: String,
        passphrase: String?,
        onResult: (Result<Network>) -> Unit,
    ) {
        releaseCameraNetwork()
        val specifierBuilder = WifiNetworkSpecifier.Builder()
            .setSsid(ssid.trim())
        if (!passphrase.isNullOrBlank()) {
            specifierBuilder.setWpa2Passphrase(passphrase)
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifierBuilder.build())
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                boundCameraNetwork = network
                inspectNetwork()
                onResult(Result.success(network))
            }

            override fun onUnavailable() {
                boundCameraNetwork = null
                inspectNetwork()
                onResult(
                    Result.failure(
                        IllegalStateException(
                            "No se pudo vincular al Wi-Fi '$ssid'. Verifica el SSID/contraseña en la R50.",
                        ),
                    ),
                )
            }

            override fun onLost(network: Network) {
                if (boundCameraNetwork == network) {
                    boundCameraNetwork = null
                    inspectNetwork()
                }
            }
        }

        activeCallback = callback
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                connectivityManager.requestNetwork(request, callback, 20_000)
            } else {
                connectivityManager.requestNetwork(request, callback)
            }
        } catch (e: Exception) {
            activeCallback = null
            onResult(Result.failure(e))
        }
    }

    fun releaseCameraNetwork() {
        activeCallback?.let { callback ->
            runCatching { connectivityManager.unregisterNetworkCallback(callback) }
        }
        activeCallback = null
        boundCameraNetwork = null
        inspectNetwork()
    }

    /**
     * Returns a [SocketFactory] pinned to the bound camera Wi-Fi network when available,
     * falling back to the active non-VPN Wi-Fi network, and finally the default factory.
     */
    fun activeSocketFactory(): SocketFactory {
        boundCameraNetwork?.let { return it.socketFactory }

        @Suppress("DEPRECATION")
        val wifiNetwork = connectivityManager.allNetworks.firstOrNull { net ->
            val caps = connectivityManager.getNetworkCapabilities(net)
            caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return wifiNetwork?.socketFactory ?: SocketFactory.getDefault()
    }
}
