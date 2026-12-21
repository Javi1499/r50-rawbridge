package com.rawbridge.r50.feature.transfer.settings

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants

data class AppSettings(
    val host: String = "192.168.1.2",
    val port: Int = PtpConstants.DEFAULT_PORT,
    val useMockServer: Boolean = false,
    val mockFailOnce: Boolean = false,
    val enableCanonEosExtensions: Boolean = false,
    val usePartialObjectFallback: Boolean = false,
    val defaultLastN: Int = 5,
    val workingFolderUri: String? = null,
    val preferLightroom: Boolean = true,
    val cameraWifiSsid: String = "",
)
