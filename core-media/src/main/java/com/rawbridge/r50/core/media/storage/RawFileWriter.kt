package com.rawbridge.r50.core.media.storage

import com.rawbridge.r50.core.ptpip.transport.MediaType

data class SavedMediaResult(
    val mediaStoreUri: String,
    val workingCopyUri: String?,
    val bytesWritten: Long,
    val sha256: String,
)

interface AtomicWriteSession {
    suspend fun writeChunk(buffer: ByteArray, length: Int)
    suspend fun commit(verifiedSha256: String, workingFolderUri: String?): SavedMediaResult
    suspend fun abort()
}

interface RawFileWriter {
    suspend fun openSession(
        fileName: String,
        mediaType: MediaType,
        expectedSize: Long,
    ): AtomicWriteSession
}
