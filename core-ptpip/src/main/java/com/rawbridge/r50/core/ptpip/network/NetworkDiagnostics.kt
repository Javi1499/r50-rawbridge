package com.rawbridge.r50.core.ptpip.network

data class NetworkDiagnostics(
    val isWifiConnected: Boolean = false,
    val wifiIpAddress: String? = null,
    val subnetPrefix: String? = null,
    val isVpnActive: Boolean = false,
    val isPrivateDnsActive: Boolean = false,
    val privateDnsServerName: String? = null,
    val isBoundToCameraNetwork: Boolean = false,
    val warnings: List<String> = emptyList(),
)

data class DiscoveredEndpoint(
    val host: String,
    val port: Int,
    val latencyMs: Long,
)
