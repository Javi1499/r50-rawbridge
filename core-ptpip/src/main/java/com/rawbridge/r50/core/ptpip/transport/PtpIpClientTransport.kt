package com.rawbridge.r50.core.ptpip.transport

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import com.rawbridge.r50.core.ptpip.protocol.PtpDataPhaseInfo
import com.rawbridge.r50.core.ptpip.protocol.PtpIpCodec
import com.rawbridge.r50.core.ptpip.protocol.PtpIpPacket
import com.rawbridge.r50.core.ptpip.protocol.PtpIpPacketType
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectFormat
import com.rawbridge.r50.core.ptpip.protocol.PtpOpCode
import com.rawbridge.r50.core.ptpip.protocol.PtpResponseCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/**
 * Production PTP/IP client implementing dual-channel handshake (command + event sockets),
 * optional Canon EOS extended initialization opcodes, streaming download with SHA-256 verification,
 * and automatic chunked GetPartialObject fallback.
 */
class PtpIpClientTransport(
    private val logBuffer: PtpLogBuffer,
    private val socketFactoryProvider: () -> SocketFactory = { SocketFactory.getDefault() },
) : CameraTransport {

    private val _sessionState = MutableStateFlow<TransportSessionState>(TransportSessionState.Disconnected)
    override val sessionState: StateFlow<TransportSessionState> = _sessionState.asStateFlow()

    override val logs: StateFlow<List<PtpLogEntry>> = logBuffer.entries

    private val commandMutex = Mutex()
    private val transactionCounter = AtomicInteger(1)

    @Volatile
    private var activeConfig: ConnectionConfig? = null

    @Volatile
    private var activeInfo: CameraInfo? = null

    private var commandSocket: Socket? = null
    private var commandIn: InputStream? = null
    private var commandOut: OutputStream? = null
    private var eventSocket: Socket? = null
    private var eventIn: InputStream? = null
    private var eventOut: OutputStream? = null

    override suspend fun connect(config: ConnectionConfig): Result<CameraInfo> =
        withContext(Dispatchers.IO) {
            commandMutex.withLock {
                connectLocked(config)
            }
        }

    private fun connectLocked(config: ConnectionConfig): Result<CameraInfo> {
        closeSocketsQuietly()
        activeConfig = config
        _sessionState.value = TransportSessionState.Connecting(config.host, config.port)
        logBuffer.append(
            PtpLogDirection.INFO,
            "CONNECT",
            "Connecting to ${config.host}:${config.port} (mock=${config.useMockServer}, eosExt=${config.enableCanonEosExtensions})",
        )

        return try {
            val factory = if (config.useMockServer) {
                SocketFactory.getDefault()
            } else {
                socketFactoryProvider()
            }

            // 1. Open command channel
            val cmdSock = createConfiguredSocket(factory, config)
            cmdSock.connect(InetSocketAddress(config.host, config.port), config.connectTimeoutMs)
            val cIn = BufferedInputStream(cmdSock.getInputStream(), PtpConstants.SOCKET_BUFFER_SIZE_BYTES)
            val cOut = BufferedOutputStream(cmdSock.getOutputStream(), PtpConstants.SOCKET_BUFFER_SIZE_BYTES)
            commandSocket = cmdSock
            commandIn = cIn
            commandOut = cOut

            val initCmdReq = PtpIpPacket.InitCommandRequest(
                guid = config.clientGuid,
                friendlyName = config.clientName,
            )
            sendPacket(cOut, initCmdReq, "INIT_CMD_REQ name=${config.clientName}")

            val initCmdResp = readPacket(cIn)
            if (initCmdResp is PtpIpPacket.InitFail) {
                throw IOException("Camera rejected INIT_COMMAND_REQUEST (reason=0x${initCmdResp.reason.toString(16)})")
            }
            if (initCmdResp !is PtpIpPacket.InitCommandAck) {
                throw IOException("Expected INIT_COMMAND_ACK, received ${PtpIpPacketType.nameOf(initCmdResp.packetType)}")
            }

            // 2. Open event channel bound to the same connectionNumber
            val evtSock = createConfiguredSocket(factory, config)
            evtSock.connect(InetSocketAddress(config.host, config.port), config.connectTimeoutMs)
            val eIn = BufferedInputStream(evtSock.getInputStream(), 16 * 1024)
            val eOut = BufferedOutputStream(evtSock.getOutputStream(), 16 * 1024)
            eventSocket = evtSock
            eventIn = eIn
            eventOut = eOut

            sendPacket(
                eOut,
                PtpIpPacket.InitEventRequest(initCmdResp.connectionNumber),
                "INIT_EVT_REQ conn=${initCmdResp.connectionNumber}",
            )
            val initEvtResp = readPacket(eIn)
            if (initEvtResp !is PtpIpPacket.InitEventAck) {
                throw IOException("Expected INIT_EVENT_ACK, received ${PtpIpPacketType.nameOf(initEvtResp.packetType)}")
            }

            // 3. Standard PTP OpenSession(1)
            transactionCounter.set(1)
            val openResp = executeSimpleCommandLocked(
                opCode = PtpOpCode.OPEN_SESSION,
                params = intArrayOf(1),
            )
            if (openResp.responseCode != PtpResponseCode.OK &&
                openResp.responseCode != PtpResponseCode.SESSION_ALREADY_OPEN
            ) {
                throw IOException("OpenSession failed: ${PtpResponseCode.nameOf(openResp.responseCode)}")
            }

            // 4. Optional Canon EOS extended initialization [VERIFY_ON_R50]
            var eosExtensionsActive = false
            if (config.enableCanonEosExtensions) {
                val remoteResp = executeSimpleCommandLocked(
                    opCode = PtpOpCode.EOS_SET_REMOTE_MODE,
                    params = intArrayOf(1),
                )
                val eventResp = executeSimpleCommandLocked(
                    opCode = PtpOpCode.EOS_SET_EVENT_MODE,
                    params = intArrayOf(1),
                )
                eosExtensionsActive = remoteResp.isOk && eventResp.isOk
                if (!eosExtensionsActive) {
                    logBuffer.append(
                        PtpLogDirection.INFO,
                        "EOS_EXT",
                        "Canon EOS ext partial/unsupported: remote=${PtpResponseCode.nameOf(remoteResp.responseCode)}, event=${PtpResponseCode.nameOf(eventResp.responseCode)}",
                    )
                }
            }

            val info = CameraInfo(
                model = initCmdResp.responderFriendlyName.ifBlank { "Canon EOS R50" },
                friendlyName = initCmdResp.responderFriendlyName.ifBlank { "Canon EOS R50" },
                connectionNumber = initCmdResp.connectionNumber,
                canonExtensionsActive = eosExtensionsActive,
                endpoint = "${config.host}:${config.port}",
            )
            activeInfo = info

            // Measure initial latency via GetDeviceInfo on command socket (never send PROBE_REQ here).
            val latency = measureDeviceInfoLatencyLocked().getOrNull()
            _sessionState.value = TransportSessionState.Connected(info, latency)
            Result.success(info)
        } catch (e: Exception) {
            closeSocketsQuietly()
            val msg = e.message ?: e::class.java.simpleName
            logBuffer.append(PtpLogDirection.ERR, "CONNECT_FAIL", msg)
            _sessionState.value = TransportSessionState.Error(
                message = "No se pudo conectar a ${config.host}:${config.port}",
                causeSummary = msg,
            )
            Result.failure(e)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            try {
                if (commandOut != null && commandIn != null) {
                    runCatching {
                        executeSimpleCommandLocked(PtpOpCode.CLOSE_SESSION)
                    }
                }
            } finally {
                closeSocketsQuietly()
                activeInfo = null
                _sessionState.value = TransportSessionState.Disconnected
                logBuffer.append(PtpLogDirection.INFO, "DISCONNECT", "Session closed")
            }
        }
    }

    override suspend fun pingLatency(): Result<Long> = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            val result = probeLatencyLocked()
            val info = activeInfo
            if (result.isSuccess && info != null) {
                _sessionState.value = TransportSessionState.Connected(info, result.getOrNull())
            }
            result
        }
    }

    override suspend fun listObjects(filter: MediaTypeFilter): Result<List<CameraObject>> =
        withContext(Dispatchers.IO) {
            commandMutex.withLock {
                try {
                    Result.success(listObjectsLocked(filter))
                } catch (firstError: Exception) {
                    val cfg = activeConfig
                    if (isSocketDrop(firstError) && cfg != null) {
                        logBuffer.append(
                            PtpLogDirection.INFO,
                            "RECONNECT",
                            "Socket drop during listObjects (${firstError.message}); attempting clean reconnect…",
                        )
                        _sessionState.value = TransportSessionState.Reconnecting(
                            attempt = 1,
                            reason = firstError.message ?: "Socket perdido",
                        )
                        val reconnectResult = connectLocked(cfg)
                        if (reconnectResult.isSuccess) {
                            return@withLock try {
                                Result.success(listObjectsLocked(filter))
                            } catch (retryError: Exception) {
                                handleFatalListError(retryError)
                            }
                        }
                        return@withLock Result.failure(reconnectResult.exceptionOrNull() ?: firstError)
                    }
                    handleFatalListError(firstError)
                }
            }
        }

    private fun handleFatalListError(error: Exception): Result<List<CameraObject>> {
        val msg = error.message ?: error::class.java.simpleName
        logBuffer.append(PtpLogDirection.ERR, "LIST_FAIL", msg)
        if (isSocketDrop(error)) {
            closeSocketsQuietly()
            activeInfo = null
            _sessionState.value = TransportSessionState.Error(
                message = "Conexión perdida con la cámara",
                causeSummary = msg,
            )
        }
        return Result.failure(error)
    }

    private fun isSocketDrop(e: Exception): Boolean {
        if (e is SocketException || e is EOFException) return true
        val msg = e.message?.lowercase().orEmpty()
        return "broken pipe" in msg ||
            "connection reset" in msg ||
            "socket closed" in msg ||
            "command stream closed" in msg
    }

    private fun listObjectsLocked(filter: MediaTypeFilter): List<CameraObject> {
        val storageIds = fetchStorageIdsLocked()
        logBuffer.append(
            PtpLogDirection.INFO,
            "STORAGES",
            "Storage IDs: ${storageIds.joinToString { "0x${it.toString(16).uppercase()}" }}",
        )

        val objects = mutableListOf<CameraObject>()
        val visitedHandles = HashSet<Int>()
        var rawHandlesSeen = 0
        var sampleLogs = 0

        for (storageId in storageIds) {
            val allHandles = fetchHandlesForParentLocked(storageId, parentHandle = 0)
            val initialHandles = if (allHandles.isNotEmpty()) {
                allHandles
            } else {
                fetchHandlesForParentLocked(storageId, parentHandle = PtpConstants.ROOT_ASSOCIATION)
            }

            val queue = ArrayDeque<Pair<Int, Int>>() // (handle, depth)
            initialHandles.forEach { queue.addLast(it to 0) }

            while (queue.isNotEmpty()) {
                val (handle, depth) = queue.removeFirst()
                if (!visitedHandles.add(handle)) continue
                rawHandlesSeen++

                val infoBytes = executeDataInCommandLocked(
                    opCode = PtpOpCode.GET_OBJECT_INFO,
                    params = intArrayOf(handle),
                    allowUnsupported = true,
                    logData = false,
                )
                if (infoBytes.isEmpty()) continue
                val info = PtpIpCodec.decodeObjectInfo(infoBytes)

                if (sampleLogs < 5) {
                    sampleLogs++
                    logBuffer.append(
                        PtpLogDirection.INFO,
                        "OBJ_SAMPLE",
                        "handle=0x${handle.toString(16)} name='${info.filename}' format=0x${info.objectFormat.toString(16).uppercase()} size=${info.objectCompressedSize}",
                    )
                }

                if (info.objectFormat == PtpObjectFormat.ASSOCIATION) {
                    if (depth < 4) {
                        val children = fetchHandlesForParentLocked(storageId, parentHandle = handle)
                        children.forEach { child ->
                            if (child !in visitedHandles) queue.addLast(child to (depth + 1))
                        }
                    }
                    continue
                }

                val mediaType = MediaType.resolve(info.filename, info.objectFormat)
                if (!filter.matches(mediaType)) continue

                objects += CameraObject(
                    handle = handle,
                    storageId = info.storageId,
                    fileName = info.filename,
                    mediaType = mediaType,
                    sizeBytes = info.objectCompressedSize,
                    width = info.imagePixWidth,
                    height = info.imagePixHeight,
                    captureDateRaw = info.captureDate,
                    captureEpochMs = CameraObject.parsePtpCaptureDateMs(info.captureDate),
                    isProtectedOrFavorite = info.isProtectedOrFavorite,
                    hasThumbnail = info.hasThumbnail,
                )
            }
        }

        objects.sortWith(
            compareByDescending<CameraObject> { it.captureEpochMs }
                .thenByDescending { it.handle },
        )
        logBuffer.append(
            PtpLogDirection.INFO,
            "LIST_OBJECTS",
            "Discovered ${objects.size} media object(s) from $rawHandlesSeen raw handle(s) across ${storageIds.size} storage(s)",
        )
        return objects
    }

    private fun fetchStorageIdsLocked(): IntArray {
        val standardBytes = runCatching {
            executeDataInCommandLocked(PtpOpCode.GET_STORAGE_IDS, allowUnsupported = true)
        }.getOrElse { e ->
            if (isSocketDrop(e as Exception)) throw e
            logBuffer.append(
                PtpLogDirection.INFO,
                "STORAGES",
                "GetStorageIDs failed (${e.message}), trying EOS_GetStorageIDs (0x9101)",
            )
            ByteArray(0)
        }
        val standardIds = if (standardBytes.isNotEmpty()) {
            PtpIpCodec.decodeUInt32Array(standardBytes)
        } else {
            IntArray(0)
        }
        if (standardIds.isNotEmpty()) return standardIds

        val eosBytes = runCatching {
            executeDataInCommandLocked(PtpOpCode.EOS_GET_STORAGE_IDS, allowUnsupported = true)
        }.getOrElse { e ->
            if (isSocketDrop(e as Exception)) throw e
            ByteArray(0)
        }
        val eosIds = if (eosBytes.isNotEmpty()) {
            PtpIpCodec.decodeUInt32Array(eosBytes)
        } else {
            IntArray(0)
        }
        return if (eosIds.isNotEmpty()) eosIds else intArrayOf(PtpConstants.ALL_STORAGES)
    }

    private fun fetchHandlesForParentLocked(storageId: Int, parentHandle: Int): IntArray {
        val bytes = runCatching {
            executeDataInCommandLocked(
                opCode = PtpOpCode.GET_OBJECT_HANDLES,
                params = intArrayOf(storageId, PtpConstants.ALL_FORMATS, parentHandle),
                allowUnsupported = true,
                logData = false,
            )
        }.getOrElse { e ->
            if (isSocketDrop(e as Exception)) throw e
            logBuffer.append(
                PtpLogDirection.INFO,
                "HANDLES",
                "GetObjectHandles(storage=0x${storageId.toString(16)}, parent=0x${parentHandle.toString(16)}) failed: ${e.message}",
            )
            ByteArray(0)
        }
        return if (bytes.isNotEmpty()) PtpIpCodec.decodeUInt32Array(bytes) else IntArray(0)
    }

    override suspend fun fetchThumbnail(handle: Int): Result<ByteArray?> =
        withContext(Dispatchers.IO) {
            commandMutex.withLock {
                try {
                    val data = executeDataInCommandLocked(
                        opCode = PtpOpCode.GET_THUMB,
                        params = intArrayOf(handle),
                        allowUnsupported = true,
                    )
                    Result.success(if (data.isEmpty()) null else data)
                } catch (e: Exception) {
                    logBuffer.append(
                        PtpLogDirection.ERR,
                        "THUMB_FAIL",
                        "handle=0x${handle.toString(16)}: ${e.message}",
                    )
                    Result.failure(e)
                }
            }
        }

    override suspend fun downloadObject(
        handle: Int,
        expectedSize: Long,
        onChunk: suspend (buffer: ByteArray, length: Int, totalSoFar: Long) -> Unit,
    ): Result<DownloadVerification> = withContext(Dispatchers.IO) {
        commandMutex.withLock {
            val startMs = System.currentTimeMillis()
            val config = activeConfig ?: return@withLock Result.failure(
                IllegalStateException("PTP/IP session is not connected"),
            )

            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val totalReceived = if (config.usePartialObjectFallback && expectedSize > 0L) {
                    downloadViaPartialObjectLocked(
                        handle = handle,
                        expectedSize = expectedSize,
                        chunkSize = config.chunkSizeBytes,
                        digest = digest,
                        onChunk = onChunk,
                    )
                } else {
                    downloadViaGetObjectLocked(
                        handle = handle,
                        digest = digest,
                        onChunk = onChunk,
                    )
                }

                if (expectedSize > 0L && totalReceived != expectedSize) {
                    throw IOException(
                        "Size mismatch for handle=0x${handle.toString(16)}: received=$totalReceived expected=$expectedSize",
                    )
                }

                val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
                val durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                logBuffer.append(
                    PtpLogDirection.INFO,
                    "DOWNLOAD_OK",
                    "handle=0x${handle.toString(16)} bytes=$totalReceived ms=$durationMs sha256=${sha256Hex.take(12)}…",
                )
                Result.success(
                    DownloadVerification(
                        bytesReceived = totalReceived,
                        expectedSize = expectedSize,
                        sha256Hex = sha256Hex,
                        durationMs = durationMs,
                    ),
                )
            } catch (e: Exception) {
                logBuffer.append(
                    PtpLogDirection.ERR,
                    "DOWNLOAD_FAIL",
                    "handle=0x${handle.toString(16)}: ${e.message}",
                )
                Result.failure(e)
            }
        }
    }

    override fun clearLogs() = logBuffer.clear()

    override fun exportLogs(): String = logBuffer.exportAsText()

    private suspend fun downloadViaGetObjectLocked(
        handle: Int,
        digest: MessageDigest,
        onChunk: suspend (buffer: ByteArray, length: Int, totalSoFar: Long) -> Unit,
    ): Long {
        val out = commandOut ?: throw IOException("Command stream closed")
        val input = commandIn ?: throw IOException("Command stream closed")
        val txId = nextTransactionId()

        sendPacket(
            out,
            PtpIpPacket.CmdRequest(
                dataPhaseInfo = PtpDataPhaseInfo.DATA_IN,
                opCode = PtpOpCode.GET_OBJECT,
                transactionId = txId,
                params = intArrayOf(handle),
            ),
            "${PtpOpCode.nameOf(PtpOpCode.GET_OBJECT)} handle=0x${handle.toString(16)} tx=$txId",
        )

        var totalBytes = 0L
        while (true) {
            when (val packet = readPacket(input, logPayload = false)) {
                is PtpIpPacket.StartDataPacket -> {
                    logBuffer.append(
                        PtpLogDirection.RX,
                        "START_DATA",
                        "tx=${packet.transactionId} total=${packet.totalDataLength}B",
                    )
                }

                is PtpIpPacket.DataPacket -> {
                    if (packet.payload.isNotEmpty()) {
                        digest.update(packet.payload)
                        totalBytes += packet.payload.size
                        onChunk(packet.payload, packet.payload.size, totalBytes)
                    }
                }

                is PtpIpPacket.EndDataPacket -> {
                    if (packet.payload.isNotEmpty()) {
                        digest.update(packet.payload)
                        totalBytes += packet.payload.size
                        onChunk(packet.payload, packet.payload.size, totalBytes)
                    }
                }

                is PtpIpPacket.CmdResponse -> {
                    if (!packet.isOk) {
                        throw IOException(
                            "GetObject failed: ${PtpResponseCode.nameOf(packet.responseCode)}",
                        )
                    }
                    return totalBytes
                }

                else -> throw IOException(
                    "Unexpected packet ${PtpIpPacketType.nameOf(packet.packetType)} during GetObject",
                )
            }
        }
    }

    private suspend fun downloadViaPartialObjectLocked(
        handle: Int,
        expectedSize: Long,
        chunkSize: Int,
        digest: MessageDigest,
        onChunk: suspend (buffer: ByteArray, length: Int, totalSoFar: Long) -> Unit,
    ): Long {
        var offset = 0L
        while (offset < expectedSize) {
            val remaining = expectedSize - offset
            val requestLen = minOf(remaining, chunkSize.toLong()).toInt()
            val chunk = executeDataInCommandLocked(
                opCode = PtpOpCode.GET_PARTIAL_OBJECT,
                params = intArrayOf(handle, offset.toInt(), requestLen),
                logData = false,
            )
            if (chunk.isEmpty()) {
                throw IOException("GetPartialObject returned empty chunk at offset=$offset/$expectedSize")
            }
            digest.update(chunk)
            offset += chunk.size
            onChunk(chunk, chunk.size, offset)
            if (chunk.size < requestLen && offset < expectedSize) {
                delay(10L)
            }
        }
        return offset
    }

    /**
     * Per CIPA DC-X005, Probe_Request/Probe_Response operate on the **event** TCP socket.
     * If a camera firmware ignores probes on the event channel, falls back cleanly to
     * measuring RTT of `GetDeviceInfo (0x1001)` on the command socket.
     */
    private fun probeLatencyLocked(): Result<Long> {
        val evtSock = eventSocket
        val evtOut = eventOut
        val evtIn = eventIn
        if (evtSock != null && evtOut != null && evtIn != null && !evtSock.isClosed) {
            val prevTimeout = runCatching { evtSock.soTimeout }.getOrDefault(15_000)
            try {
                evtSock.soTimeout = 2_000
                val t0 = System.nanoTime()
                sendPacket(evtOut, PtpIpPacket.ProbeRequest, "PROBE_REQ (event)")
                while (true) {
                    val resp = readPacket(evtIn)
                    when (resp) {
                        is PtpIpPacket.ProbeResponse -> {
                            val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                            return Result.success(ms)
                        }
                        is PtpIpPacket.EventPacket -> continue // ignore async camera event
                        else -> throw IOException(
                            "Expected PROBE_RESPONSE on event socket, got ${PtpIpPacketType.nameOf(resp.packetType)}",
                        )
                    }
                }
            } catch (e: Exception) {
                logBuffer.append(
                    PtpLogDirection.INFO,
                    "PROBE_FALLBACK",
                    "Event probe failed (${e.message}), measuring GetDeviceInfo RTT instead",
                )
            } finally {
                runCatching { evtSock.soTimeout = prevTimeout }
            }
        }
        return measureDeviceInfoLatencyLocked()
    }

    private fun measureDeviceInfoLatencyLocked(): Result<Long> = try {
        val t0 = System.nanoTime()
        val deviceInfo = executeDataInCommandLocked(
            opCode = PtpOpCode.GET_DEVICE_INFO,
            logData = false,
        )
        val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        logBuffer.append(
            PtpLogDirection.INFO,
            "DEVICE_INFO",
            "GetDeviceInfo OK (${deviceInfo.size}B, RTT=${ms}ms)",
        )
        Result.success(ms)
    } catch (e: Exception) {
        logBuffer.append(PtpLogDirection.ERR, "DEVICE_INFO_FAIL", e.message ?: "unknown")
        Result.failure(e)
    }

    private fun executeSimpleCommandLocked(
        opCode: Int,
        params: IntArray = IntArray(0),
    ): PtpIpPacket.CmdResponse {
        val out = commandOut ?: throw IOException("Command stream closed")
        val input = commandIn ?: throw IOException("Command stream closed")
        val txId = nextTransactionId()

        sendPacket(
            out,
            PtpIpPacket.CmdRequest(
                dataPhaseInfo = PtpDataPhaseInfo.NO_DATA_OR_DATA_IN,
                opCode = opCode,
                transactionId = txId,
                params = params,
            ),
            "${PtpOpCode.nameOf(opCode)} tx=$txId params=${params.joinToString()}",
        )

        val resp = readPacket(input)
        if (resp !is PtpIpPacket.CmdResponse) {
            throw IOException(
                "Expected CMD_RESPONSE for ${PtpOpCode.nameOf(opCode)}, got ${PtpIpPacketType.nameOf(resp.packetType)}",
            )
        }
        return resp
    }

    private fun executeDataInCommandLocked(
        opCode: Int,
        params: IntArray = IntArray(0),
        allowUnsupported: Boolean = false,
        logData: Boolean = true,
    ): ByteArray {
        val out = commandOut ?: throw IOException("Command stream closed")
        val input = commandIn ?: throw IOException("Command stream closed")
        val txId = nextTransactionId()

        sendPacket(
            out,
            PtpIpPacket.CmdRequest(
                dataPhaseInfo = PtpDataPhaseInfo.NO_DATA_OR_DATA_IN,
                opCode = opCode,
                transactionId = txId,
                params = params,
            ),
            "${PtpOpCode.nameOf(opCode)} tx=$txId params=${params.joinToString()}",
        )

        val buffer = ByteArrayOutputStream()
        while (true) {
            when (val packet = readPacket(input, logPayload = logData)) {
                is PtpIpPacket.StartDataPacket -> Unit
                is PtpIpPacket.DataPacket -> buffer.write(packet.payload)
                is PtpIpPacket.EndDataPacket -> buffer.write(packet.payload)
                is PtpIpPacket.CmdResponse -> {
                    if (packet.isOk) return buffer.toByteArray()
                    if (allowUnsupported && packet.responseCode == PtpResponseCode.OPERATION_NOT_SUPPORTED) {
                        return ByteArray(0)
                    }
                    throw IOException(
                        "${PtpOpCode.nameOf(opCode)} failed: ${PtpResponseCode.nameOf(packet.responseCode)}",
                    )
                }

                else -> throw IOException(
                    "Unexpected packet ${PtpIpPacketType.nameOf(packet.packetType)} for ${PtpOpCode.nameOf(opCode)}",
                )
            }
        }
    }

    private fun sendPacket(out: OutputStream, packet: PtpIpPacket, summary: String) {
        val bytes = PtpIpCodec.encodePacket(packet)
        out.write(bytes)
        out.flush()
        logBuffer.append(
            direction = PtpLogDirection.TX,
            packetType = PtpIpPacketType.nameOf(packet.packetType),
            summary = summary,
            hexPreview = PtpIpCodec.formatHexSummary(bytes),
        )
    }

    private fun readPacket(input: InputStream, logPayload: Boolean = true): PtpIpPacket {
        val packet = PtpIpCodec.readPacket(input)
        if (logPayload || packet is PtpIpPacket.CmdResponse || packet is PtpIpPacket.InitFail) {
            val summary = when (packet) {
                is PtpIpPacket.InitCommandAck ->
                    "conn=${packet.connectionNumber} name=${packet.responderFriendlyName}"
                is PtpIpPacket.CmdResponse ->
                    "${PtpResponseCode.nameOf(packet.responseCode)} tx=${packet.transactionId}"
                is PtpIpPacket.StartDataPacket ->
                    "tx=${packet.transactionId} total=${packet.totalDataLength}B"
                is PtpIpPacket.DataPacket ->
                    "tx=${packet.transactionId} bytes=${packet.payload.size}"
                is PtpIpPacket.EndDataPacket ->
                    "tx=${packet.transactionId} tail=${packet.payload.size}B"
                is PtpIpPacket.InitFail -> "reason=0x${packet.reason.toString(16)}"
                else -> PtpIpPacketType.nameOf(packet.packetType)
            }
            val hexPreview = when (packet) {
                is PtpIpPacket.DataPacket -> PtpIpCodec.formatHexSummary(packet.payload, 16)
                is PtpIpPacket.EndDataPacket -> PtpIpCodec.formatHexSummary(packet.payload, 16)
                else -> PtpIpCodec.formatHexSummary(PtpIpCodec.encodePacket(packet), 20)
            }
            logBuffer.append(
                direction = PtpLogDirection.RX,
                packetType = PtpIpPacketType.nameOf(packet.packetType),
                summary = summary,
                hexPreview = hexPreview,
            )
        }
        return packet
    }

    private fun createConfiguredSocket(factory: SocketFactory, config: ConnectionConfig): Socket {
        return factory.createSocket().apply {
            tcpNoDelay = true
            soTimeout = config.readTimeoutMs
            receiveBufferSize = PtpConstants.SOCKET_BUFFER_SIZE_BYTES
            sendBufferSize = 64 * 1024
        }
    }

    private fun nextTransactionId(): Int = transactionCounter.getAndIncrement()

    private fun closeSocketsQuietly() {
        runCatching { commandSocket?.close() }
        runCatching { eventSocket?.close() }
        commandSocket = null
        commandIn = null
        commandOut = null
        eventSocket = null
        eventIn = null
        eventOut = null
    }

}
