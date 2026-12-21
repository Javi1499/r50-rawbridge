package com.rawbridge.r50.core.ptpip.transport

import kotlinx.coroutines.flow.StateFlow

/**
 * Hardware-agnostic camera transport abstraction.
 * Allows switching cleanly between a physical Canon EOS R50 over PTP/IP and the local mock server.
 */
interface CameraTransport {
    val sessionState: StateFlow<TransportSessionState>
    val logs: StateFlow<List<PtpLogEntry>>

    suspend fun connect(config: ConnectionConfig): Result<CameraInfo>
    suspend fun disconnect()
    suspend fun pingLatency(): Result<Long>

    suspend fun listObjects(filter: MediaTypeFilter = MediaTypeFilter.ALL): Result<List<CameraObject>>
    suspend fun fetchThumbnail(handle: Int): Result<ByteArray?>

    /**
     * Streams the full object bytes to [onChunk] while computing a SHA-256 checksum
     * and validating exact byte length against [expectedSize] (when > 0).
     */
    suspend fun downloadObject(
        handle: Int,
        expectedSize: Long,
        onChunk: suspend (buffer: ByteArray, length: Int, totalSoFar: Long) -> Unit,
    ): Result<DownloadVerification>

    fun clearLogs()
    fun exportLogs(): String
}
