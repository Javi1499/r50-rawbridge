package com.rawbridge.r50.core.media.di

import android.content.Context
import androidx.room.Room
import com.rawbridge.r50.core.media.db.RawBridgeDatabase
import com.rawbridge.r50.core.media.db.TransferRecordDao
import com.rawbridge.r50.core.media.storage.MediaStoreRawFileWriter
import com.rawbridge.r50.core.media.storage.RawFileWriter
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object MediaDatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): RawBridgeDatabase =
        Room.databaseBuilder(
            context,
            RawBridgeDatabase::class.java,
            "r50_rawbridge.db",
        ).fallbackToDestructiveMigration().build()

    @Provides
    fun provideTransferRecordDao(database: RawBridgeDatabase): TransferRecordDao =
        database.transferRecordDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MediaBindingModule {

    @Binds
    @Singleton
    abstract fun bindRawFileWriter(impl: MediaStoreRawFileWriter): RawFileWriter
}
