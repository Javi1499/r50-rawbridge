package com.rawbridge.r50.core.media.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferRecordDao {

    @Query("SELECT * FROM transfer_records ORDER BY createdAtMs DESC, id DESC")
    fun observeAll(): Flow<List<TransferRecordEntity>>

    @Query("SELECT * FROM transfer_records WHERE status = 'COMPLETED' ORDER BY completedAtMs DESC")
    fun observeCompleted(): Flow<List<TransferRecordEntity>>

    @Query("SELECT * FROM transfer_records WHERE status = 'COMPLETED'")
    suspend fun getCompletedSnapshot(): List<TransferRecordEntity>

    @Query("SELECT * FROM transfer_records WHERE dedupKey = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): TransferRecordEntity?

    @Query("SELECT * FROM transfer_records WHERE secondaryFingerprint = :fingerprint AND status = 'COMPLETED' LIMIT 1")
    suspend fun findCompletedBySecondaryFingerprint(fingerprint: String): TransferRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: TransferRecordEntity): Long

    @Query(
        "UPDATE transfer_records SET status = :status, bytesTransferred = :bytesTransferred, retryCount = :retryCount, errorMessage = :errorMessage WHERE dedupKey = :dedupKey",
    )
    suspend fun updateState(
        dedupKey: String,
        status: String,
        bytesTransferred: Long,
        retryCount: Int,
        errorMessage: String? = null,
    )

    @Query(
        "UPDATE transfer_records SET status = 'COMPLETED', bytesTransferred = :bytesTransferred, sha256 = :sha256, mediaStoreUri = :mediaStoreUri, workingCopyUri = :workingCopyUri, errorMessage = NULL, completedAtMs = :completedAtMs WHERE dedupKey = :dedupKey",
    )
    suspend fun markCompleted(
        dedupKey: String,
        bytesTransferred: Long,
        sha256: String,
        mediaStoreUri: String,
        workingCopyUri: String?,
        completedAtMs: Long,
    )

    @Query(
        "UPDATE transfer_records SET status = 'FAILED', retryCount = :retryCount, errorMessage = :errorMessage WHERE dedupKey = :dedupKey",
    )
    suspend fun markFailed(
        dedupKey: String,
        retryCount: Int,
        errorMessage: String,
    )

    @Query("DELETE FROM transfer_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM transfer_records")
    suspend fun clearHistory()
}
