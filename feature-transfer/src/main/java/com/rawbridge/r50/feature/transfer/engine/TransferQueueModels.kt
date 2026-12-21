package com.rawbridge.r50.feature.transfer.engine

import com.rawbridge.r50.core.ptpip.transport.CameraObject

data class QueuedTransferItem(
    val dedupKey: String,
    val cameraObject: CameraObject,
    val workingFolderUri: String? = null,
)

data class RetryPolicy(
    val maxRetries: Int = 3,
    val initialBackoffMs: Long = 1_000L,
    val maxBackoffMs: Long = 8_000L,
) {
    fun backoffForAttempt(failedAttempt: Int): Long {
        val shift = (failedAttempt - 1).coerceIn(0, 10)
        val raw = initialBackoffMs * (1L shl shift)
        return raw.coerceAtMost(maxBackoffMs)
    }
}

data class TransferTelemetry(
    val activeFileName: String? = null,
    val activeBytesTransferred: Long = 0L,
    val activeTotalBytes: Long = 0L,
    val overallCompletedCount: Int = 0,
    val overallTotalCount: Int = 0,
    val speedMBps: Double = 0.0,
    val etaSeconds: Long? = null,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val lastError: String? = null,
) {
    val activeProgressFraction: Float
        get() = if (activeTotalBytes > 0L) {
            (activeBytesTransferred.toDouble() / activeTotalBytes.toDouble())
                .toFloat()
                .coerceIn(0f, 1f)
        } else {
            0f
        }
}
