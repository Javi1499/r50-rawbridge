package com.rawbridge.r50.feature.transfer.di

import com.rawbridge.r50.core.media.db.TransferRecordDao
import com.rawbridge.r50.core.media.dedup.TransferDeduplicator
import com.rawbridge.r50.core.media.storage.RawFileWriter
import com.rawbridge.r50.core.ptpip.transport.CameraTransport
import com.rawbridge.r50.feature.transfer.engine.RetryPolicy
import com.rawbridge.r50.feature.transfer.engine.TransferQueueEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object TransferModule {

    @Provides
    @Singleton
    fun provideTransferQueueEngine(
        transport: CameraTransport,
        fileWriter: RawFileWriter,
        recordDao: TransferRecordDao,
        deduplicator: TransferDeduplicator,
    ): TransferQueueEngine = TransferQueueEngine(
        transport = transport,
        fileWriter = fileWriter,
        recordDao = recordDao,
        deduplicator = deduplicator,
        retryPolicy = RetryPolicy(maxRetries = 3, initialBackoffMs = 1_000L, maxBackoffMs = 8_000L),
    )
}
