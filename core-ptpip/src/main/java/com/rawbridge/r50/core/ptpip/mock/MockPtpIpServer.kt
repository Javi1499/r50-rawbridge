package com.rawbridge.r50.core.ptpip.mock

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import com.rawbridge.r50.core.ptpip.protocol.PtpIpCodec
import com.rawbridge.r50.core.ptpip.protocol.PtpIpPacket
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectFormat
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectInfo
import com.rawbridge.r50.core.ptpip.protocol.PtpOpCode
import com.rawbridge.r50.core.ptpip.protocol.PtpResponseCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local TCP PTP/IP simulator mimicking a Canon EOS R50 in EOS Utility mode.
 * Enables full end-to-end compilation, UI exploration, queue retries, and checksum tests
 * without requiring physical camera hardware.
 */
@Singleton
class MockPtpIpServer @Inject constructor() {

    data class MockAsset(
        val handle: Int,
        val info: PtpObjectInfo,
        val payloadBytes: ByteArray,
        val thumbnailBytes: ByteArray,
    )

    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val running = AtomicBoolean(false)
    private val connectionIdCounter = AtomicInteger(100)
    private val failedDownloadCounter = AtomicInteger(0)

    @Volatile
    var failFirstDownloadAttempts: Int = 0

    @Volatile
    var simulatedChunkDelayMs: Long = 0L

    @Volatile
    var boundPort: Int = -1
        private set

    val isRunning: Boolean
        get() = running.get()

    private val assetsByHandle: Map<Int, MockAsset> by lazy { buildSampleCatalog() }

    fun start(preferredPort: Int = 15741): Int {
        if (running.get() && boundPort > 0) return boundPort

        val server = try {
            ServerSocket(preferredPort, 16, InetAddress.getByName("127.0.0.1"))
        } catch (_: IOException) {
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        }

        serverSocket = server
        boundPort = server.localPort
        failedDownloadCounter.set(0)
        running.set(true)

        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = localScope
        acceptJob = localScope.launch {
            while (isActive && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                localScope.launch { handleClient(client) }
            }
        }
        return boundPort
    }

    fun stop() {
        running.set(false)
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = -1
        scope?.cancel()
        scope = null
    }

    fun resetFaultCounter() {
        failedDownloadCounter.set(0)
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.tcpNoDelay = true
            val input = BufferedInputStream(client.getInputStream(), PtpConstants.SOCKET_BUFFER_SIZE_BYTES)
            val output = BufferedOutputStream(client.getOutputStream(), PtpConstants.SOCKET_BUFFER_SIZE_BYTES)
            val responderGuid = ByteArray(16) { (it + 0x50).toByte() }

            while (running.get() && !client.isClosed) {
                val packet = try {
                    PtpIpCodec.readPacket(input)
                } catch (_: IOException) {
                    break
                }

                when (packet) {
                    is PtpIpPacket.InitCommandRequest -> {
                        val ack = PtpIpPacket.InitCommandAck(
                            connectionNumber = connectionIdCounter.incrementAndGet(),
                            responderGuid = responderGuid,
                            responderFriendlyName = "Canon EOS R50 (Mock)",
                        )
                        PtpIpCodec.writePacket(output, ack)
                    }

                    is PtpIpPacket.InitEventRequest -> {
                        PtpIpCodec.writePacket(output, PtpIpPacket.InitEventAck)
                    }

                    PtpIpPacket.ProbeRequest -> {
                        PtpIpCodec.writePacket(output, PtpIpPacket.ProbeResponse)
                    }

                    is PtpIpPacket.CmdRequest -> handleCommand(packet, output)
                    else -> Unit
                }
            }
        }
    }

    private suspend fun handleCommand(req: PtpIpPacket.CmdRequest, output: BufferedOutputStream) {
        when (req.opCode) {
            PtpOpCode.OPEN_SESSION,
            PtpOpCode.CLOSE_SESSION,
            PtpOpCode.EOS_SET_REMOTE_MODE,
            PtpOpCode.EOS_SET_EVENT_MODE,
            -> {
                PtpIpCodec.writePacket(
                    output,
                    PtpIpPacket.CmdResponse(PtpResponseCode.OK, req.transactionId),
                )
            }

            PtpOpCode.GET_DEVICE_INFO -> {
                val mockDeviceInfo = ByteArray(16) { it.toByte() }
                sendDataAndOk(
                    output = output,
                    txId = req.transactionId,
                    data = mockDeviceInfo,
                )
            }

            PtpOpCode.GET_STORAGE_IDS,
            PtpOpCode.EOS_GET_STORAGE_IDS,
            -> {
                sendDataAndOk(
                    output = output,
                    txId = req.transactionId,
                    data = PtpIpCodec.encodeUInt32Array(intArrayOf(MOCK_STORAGE_ID)),
                )
            }

            PtpOpCode.GET_OBJECT_HANDLES -> {
                val handles = assetsByHandle.keys.sorted().toIntArray()
                sendDataAndOk(
                    output = output,
                    txId = req.transactionId,
                    data = PtpIpCodec.encodeUInt32Array(handles),
                )
            }

            PtpOpCode.GET_OBJECT_INFO -> {
                val handle = req.params.firstOrNull() ?: 0
                val asset = assetsByHandle[handle]
                if (asset == null) {
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.INVALID_OBJECT_HANDLE, req.transactionId),
                    )
                } else {
                    sendDataAndOk(
                        output = output,
                        txId = req.transactionId,
                        data = PtpIpCodec.encodeObjectInfo(asset.info),
                    )
                }
            }

            PtpOpCode.GET_THUMB -> {
                val handle = req.params.firstOrNull() ?: 0
                val asset = assetsByHandle[handle]
                if (asset == null) {
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.INVALID_OBJECT_HANDLE, req.transactionId),
                    )
                } else if (asset.thumbnailBytes.isEmpty()) {
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.OPERATION_NOT_SUPPORTED, req.transactionId),
                    )
                } else {
                    sendDataAndOk(
                        output = output,
                        txId = req.transactionId,
                        data = asset.thumbnailBytes,
                    )
                }
            }

            PtpOpCode.GET_OBJECT -> {
                val handle = req.params.firstOrNull() ?: 0
                val asset = assetsByHandle[handle]
                if (asset == null) {
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.INVALID_OBJECT_HANDLE, req.transactionId),
                    )
                    return
                }

                if (failedDownloadCounter.get() < failFirstDownloadAttempts) {
                    failedDownloadCounter.incrementAndGet()
                    // Send a partial StartData then fail mid-flight to test retry + atomic abort.
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.StartDataPacket(req.transactionId, asset.payloadBytes.size.toLong()),
                    )
                    val half = minOf(4096, asset.payloadBytes.size)
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.DataPacket(req.transactionId, asset.payloadBytes.copyOf(half)),
                    )
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.GENERAL_ERROR, req.transactionId),
                    )
                    return
                }

                sendChunkedDataAndOk(
                    output = output,
                    txId = req.transactionId,
                    data = asset.payloadBytes,
                    chunkSize = 64 * 1024,
                    delayMs = simulatedChunkDelayMs,
                )
            }

            PtpOpCode.GET_PARTIAL_OBJECT -> {
                val handle = req.params.getOrNull(0) ?: 0
                val offset = req.params.getOrNull(1) ?: 0
                val maxLen = req.params.getOrNull(2) ?: 65536
                val asset = assetsByHandle[handle]
                if (asset == null) {
                    PtpIpCodec.writePacket(
                        output,
                        PtpIpPacket.CmdResponse(PtpResponseCode.INVALID_OBJECT_HANDLE, req.transactionId),
                    )
                } else {
                    val safeOffset = offset.coerceIn(0, asset.payloadBytes.size)
                    val safeEnd = (safeOffset + maxLen).coerceAtMost(asset.payloadBytes.size)
                    val slice = asset.payloadBytes.copyOfRange(safeOffset, safeEnd)
                    sendDataAndOk(output, req.transactionId, slice)
                }
            }

            else -> {
                PtpIpCodec.writePacket(
                    output,
                    PtpIpPacket.CmdResponse(PtpResponseCode.OPERATION_NOT_SUPPORTED, req.transactionId),
                )
            }
        }
    }

    private fun sendDataAndOk(output: BufferedOutputStream, txId: Int, data: ByteArray) {
        PtpIpCodec.writePacket(output, PtpIpPacket.StartDataPacket(txId, data.size.toLong()))
        PtpIpCodec.writePacket(output, PtpIpPacket.EndDataPacket(txId, data))
        PtpIpCodec.writePacket(output, PtpIpPacket.CmdResponse(PtpResponseCode.OK, txId))
    }

    private suspend fun sendChunkedDataAndOk(
        output: BufferedOutputStream,
        txId: Int,
        data: ByteArray,
        chunkSize: Int,
        delayMs: Long,
    ) {
        PtpIpCodec.writePacket(output, PtpIpPacket.StartDataPacket(txId, data.size.toLong()))
        var offset = 0
        while (offset < data.size) {
            val end = (offset + chunkSize).coerceAtMost(data.size)
            val slice = data.copyOfRange(offset, end)
            if (end < data.size) {
                PtpIpCodec.writePacket(output, PtpIpPacket.DataPacket(txId, slice))
            } else {
                PtpIpCodec.writePacket(output, PtpIpPacket.EndDataPacket(txId, slice))
            }
            offset = end
            if (delayMs > 0L && offset < data.size) {
                delay(delayMs)
            }
        }
        PtpIpCodec.writePacket(output, PtpIpPacket.CmdResponse(PtpResponseCode.OK, txId))
    }

    private fun buildSampleCatalog(): Map<Int, MockAsset> {
        val entries = listOf(
            Triple(0x00010001, "IMG_4801.CR3", true),
            Triple(0x00010002, "IMG_4802.CR3", false),
            Triple(0x00010003, "IMG_4803.CR3", true),
            Triple(0x00010004, "IMG_4804.CR3", false),
            Triple(0x00010005, "IMG_4805.CR3", false),
            Triple(0x00010006, "IMG_4806.CR3", true),
            Triple(0x00010007, "IMG_4807.CR3", false),
            Triple(0x00010008, "IMG_4808.CR3", false),
            Triple(0x00010009, "IMG_4801.JPG", true),
            Triple(0x0001000A, "IMG_4803.JPG", false),
            Triple(0x0001000B, "IMG_4808.JPG", false),
            Triple(0x0001000C, "MVI_4809.MP4", false),
        )

        return entries.mapIndexed { index, (handle, name, isFavorite) ->
            val isCr3 = name.endsWith(".CR3")
            val isJpg = name.endsWith(".JPG")
            val format = when {
                isCr3 -> PtpObjectFormat.CANON_CR3
                isJpg -> PtpObjectFormat.EXIF_JPEG
                else -> PtpObjectFormat.MP4
            }
            val size = when {
                isCr3 -> 192 * 1024 + index * 4096 // Fast realistic payload for mock testing
                isJpg -> 48 * 1024 + index * 1024
                else -> 256 * 1024
            }
            val payload = generateDeterministicPayload(name, size, isCr3, isJpg)
            val thumb = if (isJpg || index % 2 == 0) MINIMAL_JPEG_1X1 else ByteArray(0)
            val minute = (10 + index).toString().padStart(2, '0')
            val timestamp = "20261220T11${minute}24"

            handle to MockAsset(
                handle = handle,
                info = PtpObjectInfo(
                    storageId = MOCK_STORAGE_ID,
                    objectFormat = format,
                    protectionStatus = if (isFavorite) 1 else 0,
                    objectCompressedSize = payload.size.toLong(),
                    thumbFormat = if (thumb.isNotEmpty()) PtpObjectFormat.EXIF_JPEG else 0,
                    thumbCompressedSize = thumb.size.toLong(),
                    thumbPixWidth = if (thumb.isNotEmpty()) 160 else 0,
                    thumbPixHeight = if (thumb.isNotEmpty()) 120 else 0,
                    imagePixWidth = if (isCr3 || isJpg) 6000 else 3840,
                    imagePixHeight = if (isCr3 || isJpg) 4000 else 2160,
                    imageBitDepth = if (isCr3) 14 else 8,
                    parentObject = 0x00010000,
                    associationType = 0,
                    associationDesc = 0,
                    sequenceNumber = index + 1,
                    filename = name,
                    captureDate = timestamp,
                    modificationDate = timestamp,
                    keywords = if (isFavorite) "favorite" else "",
                ),
                payloadBytes = payload,
                thumbnailBytes = thumb,
            )
        }.toMap()
    }

    private fun generateDeterministicPayload(
        fileName: String,
        size: Int,
        isCr3: Boolean,
        isJpg: Boolean,
    ): ByteArray {
        if (isJpg) {
            val bytes = ByteArray(size) { ((it * 31 + fileName.hashCode()) and 0xFF).toByte() }
            System.arraycopy(MINIMAL_JPEG_1X1, 0, bytes, 0, minOf(MINIMAL_JPEG_1X1.size, bytes.size))
            return bytes
        }
        val bytes = ByteArray(size) { ((it * 17 + fileName.hashCode()) and 0xFF).toByte() }
        if (isCr3) {
            // Standard ISO BMFF header used by Canon .CR3 files: [size:4][ftyp][crx ]
            val cr3Header = byteArrayOf(
                0x00, 0x00, 0x00, 0x18,
                'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                'c'.code.toByte(), 'r'.code.toByte(), 'x'.code.toByte(), ' '.code.toByte(),
                0x00, 0x00, 0x00, 0x01,
                'c'.code.toByte(), 'r'.code.toByte(), 'x'.code.toByte(), ' '.code.toByte(),
                'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            )
            System.arraycopy(cr3Header, 0, bytes, 0, minOf(cr3Header.size, bytes.size))
        }
        return bytes
    }

    companion object {
        const val MOCK_STORAGE_ID: Int = 0x00010001

        // Valid 1x1 JPEG image bytes so BitmapFactory can decode mock thumbnails cleanly.
        private val MINIMAL_JPEG_1X1: ByteArray = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
            0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x01, 0x00, 0x48,
            0x00, 0x48, 0x00, 0x00, 0xFF.toByte(), 0xDB.toByte(), 0x00, 0x43,
            0x00, 0x08, 0x06, 0x06, 0x07, 0x06, 0x05, 0x08, 0x07, 0x07,
            0x07, 0x09, 0x09, 0x08, 0x0A, 0x0C, 0x14, 0x0D, 0x0C, 0x0B,
            0x0B, 0x0C, 0x19, 0x12, 0x13, 0x0F, 0x14, 0x1D, 0x1A, 0x1F,
            0x1E, 0x1D, 0x1A, 0x1C, 0x1C, 0x20, 0x24, 0x2E, 0x27, 0x20,
            0x22, 0x2C, 0x23, 0x1C, 0x1C, 0x28, 0x37, 0x29, 0x2C, 0x30,
            0x31, 0x34, 0x34, 0x34, 0x1F, 0x27, 0x39, 0x3D, 0x38, 0x32,
            0x3C, 0x2E, 0x33, 0x34, 0x32, 0xFF.toByte(), 0xC0.toByte(), 0x00,
            0x0B, 0x08, 0x00, 0x01, 0x00, 0x01, 0x01, 0x01, 0x11, 0x00,
            0xFF.toByte(), 0xC4.toByte(), 0x00, 0x1F, 0x00, 0x00, 0x01, 0x05,
            0x01, 0x01, 0x01, 0x01, 0x01, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06,
            0x07, 0x08, 0x09, 0x0A, 0x0B, 0xFF.toByte(), 0xDA.toByte(), 0x00,
            0x08, 0x01, 0x01, 0x00, 0x00, 0x3F, 0x00, 0x7B, 0x40,
            0xFF.toByte(), 0xD9.toByte(),
        )
    }
}
