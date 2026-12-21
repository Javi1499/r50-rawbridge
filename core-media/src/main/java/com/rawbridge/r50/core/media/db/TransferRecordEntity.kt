package com.rawbridge.r50.core.media.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "transfer_records",
    indices = [
        Index(value = ["dedupKey"], unique = true),
        Index(value = ["secondaryFingerprint"]),
    ],
)
data class TransferRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val dedupKey: String,
    val secondaryFingerprint: String,
    val objectHandle: Int,
    val fileName: String,
    val mediaType: String,
    val fileSizeBytes: Long,
    val captureDateRaw: String,
    val sha256: String = "",
    val mediaStoreUri: String = "",
    val workingCopyUri: String? = null,
    val status: String = TransferStatus.QUEUED.name,
    val bytesTransferred: Long = 0L,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null,
)
