package com.rawbridge.r50.core.ptpip.di

import com.rawbridge.r50.core.ptpip.network.CameraNetworkManager
import com.rawbridge.r50.core.ptpip.transport.CameraTransport
import com.rawbridge.r50.core.ptpip.transport.PtpIpClientTransport
import com.rawbridge.r50.core.ptpip.transport.PtpLogBuffer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object PtpIpModule {

    @Provides
    @Singleton
    fun provideCameraTransport(
        logBuffer: PtpLogBuffer,
        networkManager: CameraNetworkManager,
    ): CameraTransport = PtpIpClientTransport(
        logBuffer = logBuffer,
        socketFactoryProvider = { networkManager.activeSocketFactory() },
    )
}
