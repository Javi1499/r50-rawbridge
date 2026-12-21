package com.rawbridge.r50.feature.transfer.engine

import com.rawbridge.r50.core.media.db.TransferRecordDao
import com.rawbridge.r50.core.media.db.TransferRecordEntity
import com.rawbridge.r50.core.media.db.TransferStatus
import com.rawbridge.r50.core.media.dedup.TransferDeduplicator
import com.rawbridge.r50.core.media.storage.AtomicWriteSession
import com.rawbridge.r50.core.media.storage.RawFileWriter
import com.rawbridge.r50.core.ptpip.transport.CameraObject
import com.rawbridge.r50.core.ptpip.transport.CameraTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque

/**
 * Resilient transfer queue engine with:
 * - Room-backed deduplication (skips already transferred objects)
 * - Atomic temp-file staging and commit/abort guarantees
 * - Exponential backoff retry on transient Wi-Fi/PTP drops
 * - Pause/resume/cancel lifecycle and live throughput (MB/s + ETA) telemetry
 */
class TransferQueueEngine(
    private val transport: CameraTransport,
    private val fileWriter: RawFileWriter,
    private val recordDao: TransferRecordDao,
    private val deduplicator: TransferDeduplicator,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val queueMutex = Mutex()
    private val pendingQueue = ArrayDeque<QueuedTransferItem>()

    private val _telemetry = MutableStateFlow(TransferTelemetry())
    val telemetry: StateFlow<TransferTelemetry> = _telemetry.asStateFlow()

    @Volatile
    private var paused = false

    @Volatile
    private var currentJob: Job? = null

    suspend fun enqueue(
        objects: List<CameraObject>,
        workingFolderUri: String? = null,
    ): Int {
        if (objects.isEmpty()) return 0
        val completedRecords = recordDao.getCompletedSnapshot()
        val toEnqueue = deduplicator.filterPending(objects, completedRecords)
        if (toEnqueue.isEmpty()) return 0

        var addedCount = 0
        queueMutex.withLock {
            val existingKeys = pendingQueue.mapTo(HashSet()) { it.dedupKey }
            for (obj in toEnqueue) {
                val dedupKey = deduplicator.primaryKey(obj)
                if (dedupKey in existingKeys) continue

                val entity = TransferRecordEntity(
                    dedupKey = dedupKey,
                    secondaryFingerprint = deduplicator.secondaryFingerprint(obj),
                    objectHandle = obj.handle,
                    fileName = obj.fileName,
                    mediaType = obj.mediaType.name,
                    fileSizeBytes = obj.sizeBytes,
                    captureDateRaw = obj.captureDateRaw,
                    status = TransferStatus.QUEUED.name,
                    createdAtMs = clockMs(),
                )
                recordDao.upsert(entity)
                pendingQueue.addLast(QueuedTransferItem(dedupKey, obj, workingFolderUri))
                existingKeys += dedupKey
                addedCount++
            }
            if (addedCount > 0) {
                _telemetry.update { state ->
                    state.copy(
                        overallTotalCount = state.overallTotalCount + addedCount,
                        lastError = null,
                    )
                }
            }
            startWorkerLocked()
        }
        return addedCount
    }

    suspend fun retryRecord(record: TransferRecordEntity, workingFolderUri: String? = null) {
        val obj = CameraObject(
            handle = record.objectHandle,
            storageId = 0,
            fileName = record.fileName,
            mediaType = runCatching {
                com.rawbridge.r50.core.ptpip.transport.MediaType.valueOf(record.mediaType)
            }.getOrDefault(com.rawbridge.r50.core.ptpip.transport.MediaType.CR3),
            sizeBytes = record.fileSizeBytes,
            width = 0,
            height = 0,
            captureDateRaw = record.captureDateRaw,
            captureEpochMs = CameraObject.parsePtpCaptureDateMs(record.captureDateRaw),
            isProtectedOrFavorite = false,
            hasThumbnail = false,
        )
        queueMutex.withLock {
            recordDao.updateState(
                dedupKey = record.dedupKey,
                status = TransferStatus.QUEUED.name,
                bytesTransferred = 0L,
                retryCount = 0,
                errorMessage = null,
            )
            pendingQueue.addLast(QueuedTransferItem(record.dedupKey, obj, workingFolderUri))
            _telemetry.update {
                it.copy(
                    overallTotalCount = it.overallTotalCount + 1,
                    lastError = null,
                )
            }
            startWorkerLocked()
        }
    }

    fun pause() {
        paused = true
        _telemetry.update { it.copy(isPaused = true) }
    }

    fun resume() {
        paused = false
        _telemetry.update { it.copy(isPaused = false) }
        scope.launch {
            queueMutex.withLock { startWorkerLocked() }
        }
    }

    fun cancelAll() {
        paused = false
        val jobToCancel = currentJob
        currentJob = null
        scope.launch {
            val dropped = queueMutex.withLock {
                val items = pendingQueue.toList()
                pendingQueue.clear()
                items
            }
            dropped.forEach { item ->
                recordDao.updateState(
                    dedupKey = item.dedupKey,
                    status = TransferStatus.CANCELLED.name,
                    bytesTransferred = 0L,
                    retryCount = 0,
                    errorMessage = "Cancelado por el usuario",
                )
            }
            jobToCancel?.cancel()
            _telemetry.value = TransferTelemetry()
        }
    }

    private fun startWorkerLocked() {
        if (currentJob?.isActive == true) return
        if (pendingQueue.isEmpty()) return

        currentJob = scope.launch {
            _telemetry.update { it.copy(isRunning = true, isPaused = paused) }
            try {
                while (true) {
                    while (paused) {
                        delay(150L)
                    }
                    val nextItem = queueMutex.withLock {
                        if (pendingQueue.isEmpty()) null else pendingQueue.removeFirst()
                    } ?: break

                    processItemWithRetry(nextItem)
                }
            } finally {
                _telemetry.update { state ->
                    state.copy(
                        isRunning = false,
                        isPaused = paused,
                        activeFileName = null,
                        speedMBps = 0.0,
                        etaSeconds = null,
                    )
                }
                val hasMore = queueMutex.withLock { pendingQueue.isNotEmpty() }
                if (!hasMore) {
                    _telemetry.update {
                        it.copy(
                            overallCompletedCount = 0,
                            overallTotalCount = 0,
                        )
                    }
                }
            }
        }
    }

    private suspend fun processItemWithRetry(item: QueuedTransferItem) {
        val obj = item.cameraObject
        var attempt = 0
        var lastErrorMsg = "Error desconocido"

        while (attempt <= retryPolicy.maxRetries) {
            while (paused) {
                recordDao.updateState(
                    dedupKey = item.dedupKey,
                    status = TransferStatus.PAUSED.name,
                    bytesTransferred = 0L,
                    retryCount = attempt,
                )
                delay(150L)
            }

            recordDao.updateState(
                dedupKey = item.dedupKey,
                status = TransferStatus.DOWNLOADING.name,
                bytesTransferred = 0L,
                retryCount = attempt,
            )

            _telemetry.update {
                it.copy(
                    activeFileName = obj.fileName,
                    activeBytesTransferred = 0L,
                    activeTotalBytes = obj.sizeBytes,
                    speedMBps = 0.0,
                    etaSeconds = null,
                    lastError = null,
                )
            }

            var writeSession: AtomicWriteSession? = null
            try {
                val activeSession = fileWriter.openSession(
                    fileName = obj.fileName,
                    mediaType = obj.mediaType,
                    expectedSize = obj.sizeBytes,
                )
                writeSession = activeSession
                val startMs = clockMs()
                var lastUiTickMs = startMs
                var lastBytes = 0L

                val downloadResult = transport.downloadObject(
                    handle = obj.handle,
                    expectedSize = obj.sizeBytes,
                ) { buffer, length, totalSoFar ->
                    if (paused) {
                        // Allow pause between files without corrupting the active stream mid-packet.
                        _telemetry.update { it.copy(isPaused = true) }
                    }
                    activeSession.writeChunk(buffer, length)

                    val nowMs = clockMs()
                    val elapsedMs = (nowMs - startMs).coerceAtLeast(1L)
                    if (nowMs - lastUiTickMs >= 100L || totalSoFar >= obj.sizeBytes) {
                        val deltaBytes = (totalSoFar - lastBytes).coerceAtLeast(0L)
                        val deltaMs = (nowMs - lastUiTickMs).coerceAtLeast(1L)
                        val instantSpeed = (deltaBytes / 1_048_576.0) / (deltaMs / 1000.0)
                        val avgSpeed = (totalSoFar / 1_048_576.0) / (elapsedMs / 1000.0)
                        val smoothSpeed = if (deltaBytes > 0L) (avgSpeed * 0.6 + instantSpeed * 0.4) else avgSpeed
                        val remainingBytes = (obj.sizeBytes - totalSoFar).coerceAtLeast(0L)
                        val eta = if (smoothSpeed > 0.01 && obj.sizeBytes > 0L) {
                            ((remainingBytes / 1_048_576.0) / smoothSpeed).toLong()
                        } else {
                            null
                        }

                        lastUiTickMs = nowMs
                        lastBytes = totalSoFar
                        _telemetry.update {
                            it.copy(
                                activeBytesTransferred = totalSoFar,
                                activeTotalBytes = obj.sizeBytes,
                                speedMBps = smoothSpeed,
                                etaSeconds = eta,
                            )
                        }
                    }
                }

                val verification = downloadResult.getOrThrow()
                val saved = activeSession.commit(
                    verifiedSha256 = verification.sha256Hex,
                    workingFolderUri = item.workingFolderUri,
                )
                writeSession = null

                recordDao.markCompleted(
                    dedupKey = item.dedupKey,
                    bytesTransferred = saved.bytesWritten,
                    sha256 = saved.sha256,
                    mediaStoreUri = saved.mediaStoreUri,
                    workingCopyUri = saved.workingCopyUri,
                    completedAtMs = clockMs(),
                )

                _telemetry.update {
                    it.copy(
                        activeBytesTransferred = saved.bytesWritten,
                        overallCompletedCount = it.overallCompletedCount + 1,
                        lastError = null,
                    )
                }
                return
            } catch (cancel: CancellationException) {
                writeSession?.abort()
                recordDao.updateState(
                    dedupKey = item.dedupKey,
                    status = TransferStatus.CANCELLED.name,
                    bytesTransferred = 0L,
                    retryCount = attempt,
                    errorMessage = "Cancelado",
                )
                throw cancel
            } catch (e: Exception) {
                writeSession?.abort()
                lastErrorMsg = e.message ?: e::class.java.simpleName
                val isNonRetryableStorageError =
                    e is IllegalArgumentException || e is SecurityException
                if (isNonRetryableStorageError) {
                    _telemetry.update { it.copy(lastError = "${obj.fileName}: $lastErrorMsg") }
                    break
                }

                attempt++
                _telemetry.update { it.copy(lastError = "${obj.fileName}: $lastErrorMsg") }

                if (attempt <= retryPolicy.maxRetries) {
                    val backoffMs = retryPolicy.backoffForAttempt(attempt)
                    recordDao.updateState(
                        dedupKey = item.dedupKey,
                        status = TransferStatus.QUEUED.name,
                        bytesTransferred = 0L,
                        retryCount = attempt,
                        errorMessage = "Reintento $attempt/${retryPolicy.maxRetries}: $lastErrorMsg",
                    )
                    delay(backoffMs)
                }
            }
        }

        recordDao.markFailed(
            dedupKey = item.dedupKey,
            retryCount = retryPolicy.maxRetries,
            errorMessage = lastErrorMsg,
        )
        _telemetry.update {
            it.copy(
                overallCompletedCount = it.overallCompletedCount + 1,
                lastError = "${obj.fileName} falló tras ${retryPolicy.maxRetries} reintentos: $lastErrorMsg",
            )
        }
    }
}
