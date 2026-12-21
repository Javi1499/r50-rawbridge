package com.rawbridge.r50.feature.transfer

import com.rawbridge.r50.core.media.db.TransferRecordDao
import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.core.media.dedup.TransferDeduplicator
import com.rawbridge.r50.core.media.storage.AtomicWriteSession
import com.rawbridge.r50.core.media.storage.RawFileWriter
import com.rawbridge.r50.core.media.storage.SavedMediaResult
import com.rawbridge.r50.core.ptpip.transport.CameraInfo
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.CameraTransport
import com.rawbridge.r50.core.ptpip.transport.ConnectionConfig
import com.rawbridge.r50.core.ptpip.transport.DownloadVerification
import com.rawbridge.r50.core.ptpip.transport.MediaType
import com.rawbridge.r50.core.ptpip.transport.MediaTypeFilter
import com.rawbridge.r50.core.ptpip.transport.PtpLogEntry
import com.rawbridge.r50.core.ptpip.transport.TransportSessionState
import com.rawbridge.r50.feature.transfer.engine.RetryPolicy
import com.rawbridge.r50.feature.transfer.engine.TransferQueueEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class TransferQueueEngineTest {

    private val deduplicator = TransferDeduplicator()

    private fun cr3(handle: Int, name: String) = CameraObject(
        handle = handle,
        storageId = 1,
        fileName = name,
        mediaType = MediaType.CR3,
        sizeBytes = 1024L,
        width = 6000,
        height = 4000,
        captureDateRaw = "20261220T120000",
        captureEpochMs = 1_700_000_000L,
        isProtectedOrFavorite = false,
        hasThumbnail = false,
    )

    @Test
    fun retriesTransientFailureAbortsTempFileThenCommitsAtomically() = runBlocking {
        val dao = InMemoryTransferDao()
        val writer = FakeRawFileWriter()
        val transport = FakeCameraTransport(failuresBeforeSuccess = 2)
        val engine = TransferQueueEngine(
            transport = transport,
            fileWriter = writer,
            recordDao = dao,
            deduplicator = deduplicator,
            retryPolicy = RetryPolicy(maxRetries = 3, initialBackoffMs = 10L, maxBackoffMs = 20L),
            ioDispatcher = Dispatchers.Default,
        )

        val obj = cr3(1, "IMG_5001.CR3")
        assertEquals(1, engine.enqueue(listOf(obj)))
        awaitIdle(engine)

        val record = dao.findByDedupKey(deduplicator.primaryKey(obj))!!
        assertEquals(TransferStatus.COMPLETED.name, record.status)
        assertEquals(2, writer.abortedCount.get())
        assertEquals(1, writer.committedCount.get())
        assertEquals(3, transport.attempts.get())
    }

    @Test
    fun permanentFailureExhaustsRetriesWithoutCommittingCorruptFile() = runBlocking {
        val dao = InMemoryTransferDao()
        val writer = FakeRawFileWriter()
        val transport = FakeCameraTransport(failuresBeforeSuccess = 10)
        val engine = TransferQueueEngine(
            transport = transport,
            fileWriter = writer,
            recordDao = dao,
            deduplicator = deduplicator,
            retryPolicy = RetryPolicy(maxRetries = 2, initialBackoffMs = 5L, maxBackoffMs = 10L),
            ioDispatcher = Dispatchers.Default,
        )

        val obj = cr3(2, "IMG_5002.CR3")
        engine.enqueue(listOf(obj))
        awaitIdle(engine)

        val record = dao.findByDedupKey(deduplicator.primaryKey(obj))!!
        assertEquals(TransferStatus.FAILED.name, record.status)
        assertEquals(2, record.retryCount)
        assertEquals(0, writer.committedCount.get())
        assertEquals(3, writer.abortedCount.get())
    }

    @Test
    fun deduplicationSkipsAlreadyCompletedFiles() = runBlocking {
        val dao = InMemoryTransferDao()
        val writer = FakeRawFileWriter()
        val transport = FakeCameraTransport(failuresBeforeSuccess = 0)
        val engine = TransferQueueEngine(
            transport = transport,
            fileWriter = writer,
            recordDao = dao,
            deduplicator = deduplicator,
            retryPolicy = RetryPolicy(maxRetries = 1, initialBackoffMs = 5L, maxBackoffMs = 10L),
            ioDispatcher = Dispatchers.Default,
        )

        val alreadyDone = cr3(3, "IMG_5003.CR3")
        dao.upsert(
            TransferRecordEntity(
                dedupKey = deduplicator.primaryKey(alreadyDone),
                secondaryFingerprint = deduplicator.secondaryFingerprint(alreadyDone),
                objectHandle = alreadyDone.handle,
                fileName = alreadyDone.fileName,
                mediaType = alreadyDone.mediaType.name,
                fileSizeBytes = alreadyDone.sizeBytes,
                captureDateRaw = alreadyDone.captureDateRaw,
                status = TransferStatus.COMPLETED.name,
            ),
        )

        val enqueued = engine.enqueue(listOf(alreadyDone))
        assertEquals(0, enqueued)
        assertEquals(0, transport.attempts.get())
        assertEquals(0, writer.committedCount.get())
    }

    private suspend fun awaitIdle(engine: TransferQueueEngine) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            delay(20L)
            if (!engine.telemetry.value.isRunning) return
        }
        assertTrue("Queue did not become idle before timeout", !engine.telemetry.value.isRunning)
    }

    private class FakeCameraTransport(
        private val failuresBeforeSuccess: Int,
    ) : CameraTransport {
        val attempts = AtomicInteger(0)
        override val sessionState: StateFlow<TransportSessionState> =
            MutableStateFlow(TransportSessionState.Disconnected)
        override val logs: StateFlow<List<PtpLogEntry>> = MutableStateFlow(emptyList())

        override suspend fun connect(config: ConnectionConfig): Result<CameraInfo> =
            error("Unused")

        override suspend fun disconnect() = Unit
        override suspend fun pingLatency(): Result<Long> = Result.success(1L)
        override suspend fun listObjects(filter: MediaTypeFilter): Result<List<CameraObject>> =
            Result.success(emptyList())

        override suspend fun fetchThumbnail(handle: Int): Result<ByteArray?> = Result.success(null)

        override suspend fun downloadObject(
            handle: Int,
            expectedSize: Long,
            onChunk: suspend (buffer: ByteArray, length: Int, totalSoFar: Long) -> Unit,
        ): Result<DownloadVerification> {
            val attempt = attempts.incrementAndGet()
            if (attempt <= failuresBeforeSuccess) {
                onChunk(ByteArray(128), 128, 128L)
                return Result.failure(IOException("Simulated Wi-Fi drop #$attempt"))
            }
            val data = ByteArray(expectedSize.toInt()) { 0x42 }
            onChunk(data, data.size, data.size.toLong())
            return Result.success(
                DownloadVerification(
                    bytesReceived = expectedSize,
                    expectedSize = expectedSize,
                    sha256Hex = "a".repeat(64),
                    durationMs = 5L,
                ),
            )
        }

        override fun clearLogs() = Unit
        override fun exportLogs(): String = ""
    }

    private class FakeRawFileWriter : RawFileWriter {
        val committedCount = AtomicInteger(0)
        val abortedCount = AtomicInteger(0)

        override suspend fun openSession(
            fileName: String,
            mediaType: MediaType,
            expectedSize: Long,
        ): AtomicWriteSession = object : AtomicWriteSession {
            private var written = 0L
            private var closed = false

            override suspend fun writeChunk(buffer: ByteArray, length: Int) {
                written += length
            }

            override suspend fun commit(
                verifiedSha256: String,
                workingFolderUri: String?,
            ): SavedMediaResult {
                closed = true
                committedCount.incrementAndGet()
                return SavedMediaResult(
                    mediaStoreUri = "content://media/external/images/media/1",
                    workingCopyUri = workingFolderUri,
                    bytesWritten = written,
                    sha256 = verifiedSha256,
                )
            }

            override suspend fun abort() {
                if (!closed) {
                    closed = true
                    abortedCount.incrementAndGet()
                }
            }
        }
    }

    private class InMemoryTransferDao : TransferRecordDao {
        private val records = ConcurrentHashMap<String, TransferRecordEntity>()
        private val flow = MutableStateFlow<List<TransferRecordEntity>>(emptyList())

        private fun publish() {
            flow.value = records.values.toList()
        }

        override fun observeAll(): Flow<List<TransferRecordEntity>> = flow
        override fun observeCompleted(): Flow<List<TransferRecordEntity>> =
            flow.map { list -> list.filter { it.status == TransferStatus.COMPLETED.name } }

        override suspend fun getCompletedSnapshot(): List<TransferRecordEntity> =
            records.values.filter { it.status == TransferStatus.COMPLETED.name }

        override suspend fun findByDedupKey(dedupKey: String): TransferRecordEntity? =
            records[dedupKey]

        override suspend fun findCompletedBySecondaryFingerprint(fingerprint: String): TransferRecordEntity? =
            records.values.firstOrNull {
                it.secondaryFingerprint == fingerprint && it.status == TransferStatus.COMPLETED.name
            }

        override suspend fun upsert(record: TransferRecordEntity): Long {
            records[record.dedupKey] = record
            publish()
            return 1L
        }

        override suspend fun updateState(
            dedupKey: String,
            status: String,
            bytesTransferred: Long,
            retryCount: Int,
            errorMessage: String?,
        ) {
            records[dedupKey]?.let {
                records[dedupKey] = it.copy(
                    status = status,
                    bytesTransferred = bytesTransferred,
                    retryCount = retryCount,
                    errorMessage = errorMessage,
                )
                publish()
            }
        }

        override suspend fun markCompleted(
            dedupKey: String,
            bytesTransferred: Long,
            sha256: String,
            mediaStoreUri: String,
            workingCopyUri: String?,
            completedAtMs: Long,
        ) {
            records[dedupKey]?.let {
                records[dedupKey] = it.copy(
                    status = TransferStatus.COMPLETED.name,
                    bytesTransferred = bytesTransferred,
                    sha256 = sha256,
                    mediaStoreUri = mediaStoreUri,
                    workingCopyUri = workingCopyUri,
                    errorMessage = null,
                    completedAtMs = completedAtMs,
                )
                publish()
            }
        }

        override suspend fun markFailed(dedupKey: String, retryCount: Int, errorMessage: String) {
            records[dedupKey]?.let {
                records[dedupKey] = it.copy(
                    status = TransferStatus.FAILED.name,
                    retryCount = retryCount,
                    errorMessage = errorMessage,
                )
                publish()
            }
        }

        override suspend fun deleteById(id: Long) {
            records.entries.removeIf { it.value.id == id }
            publish()
        }

        override suspend fun clearHistory() {
            records.clear()
            publish()
        }
    }
}
