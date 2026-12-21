package com.rawbridge.r50.core.media.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [TransferRecordEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class RawBridgeDatabase : RoomDatabase() {
    abstract fun transferRecordDao(): TransferRecordDao
}
