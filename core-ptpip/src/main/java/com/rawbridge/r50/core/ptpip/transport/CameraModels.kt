package com.rawbridge.r50.core.ptpip.transport

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

data class ConnectionConfig(
    val host: String,
    val port: Int = PtpConstants.DEFAULT_PORT,
    val useMockServer: Boolean = false,
    val enableCanonEosExtensions: Boolean = false,
    val usePartialObjectFallback: Boolean = false,
    val chunkSizeBytes: Int = PtpConstants.DEFAULT_CHUNK_SIZE_BYTES,
    val connectTimeoutMs: Int = 5_000,
    val readTimeoutMs: Int = 15_000,
    val clientName: String = "R50RawBridge-S24U",
    val clientGuid: ByteArray = defaultClientGuid(),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ConnectionConfig) return false
        return host == other.host &&
            port == other.port &&
            useMockServer == other.useMockServer &&
            enableCanonEosExtensions == other.enableCanonEosExtensions &&
            usePartialObjectFallback == other.usePartialObjectFallback &&
            chunkSizeBytes == other.chunkSizeBytes &&
            connectTimeoutMs == other.connectTimeoutMs &&
            readTimeoutMs == other.readTimeoutMs &&
            clientName == other.clientName &&
            clientGuid.contentEquals(other.clientGuid)
    }

    override fun hashCode(): Int {
        var result = host.hashCode()
        result = 31 * result + port
        result = 31 * result + useMockServer.hashCode()
        result = 31 * result + enableCanonEosExtensions.hashCode()
        result = 31 * result + usePartialObjectFallback.hashCode()
        result = 31 * result + chunkSizeBytes
        result = 31 * result + clientGuid.contentHashCode()
        return result
    }

    companion object {
        fun defaultClientGuid(): ByteArray {
            // Deterministic RFC-4122 GUID so Canon EOS Utility pairing recognizes this handset.
            val uuid = UUID.fromString("52353052-6177-4272-6964-676553323455")
            val bytes = ByteArray(16)
            var msb = uuid.mostSignificantBits
            var lsb = uuid.leastSignificantBits
            for (i in 7 downTo 0) {
                bytes[i] = (msb and 0xFFL).toByte()
                msb = msb ushr 8
            }
            for (i in 15 downTo 8) {
                bytes[i] = (lsb and 0xFFL).toByte()
                lsb = lsb ushr 8
            }
            return bytes
        }
    }
}

data class CameraInfo(
    val model: String,
    val friendlyName: String,
    val connectionNumber: Int,
    val canonExtensionsActive: Boolean,
    val endpoint: String,
)

enum class MediaType(val extension: String, val mimeType: String) {
    CR3(".CR3", "image/x-canon-cr3"),
    JPG(".JPG", "image/jpeg"),
    MP4(".MP4", "video/mp4"),
    OTHER("", "application/octet-stream");

    companion object {
        fun resolve(fileName: String, formatCode: Int): MediaType {
            val upper = fileName.uppercase(Locale.ROOT)
            return when {
                upper.endsWith(".CR3") || formatCode == PtpObjectFormat.CANON_CR3 -> CR3
                upper.endsWith(".JPG") || upper.endsWith(".JPEG") || formatCode == PtpObjectFormat.EXIF_JPEG -> JPG
                upper.endsWith(".MP4") || upper.endsWith(".MOV") || formatCode == PtpObjectFormat.MP4 -> MP4
                else -> OTHER
            }
        }
    }
}

data class MediaTypeFilter(
    val includeCr3: Boolean = true,
    val includeJpg: Boolean = true,
    val includeMp4: Boolean = true,
) {
    fun matches(type: MediaType): Boolean = when (type) {
        MediaType.CR3 -> includeCr3
        MediaType.JPG -> includeJpg
        MediaType.MP4 -> includeMp4
        MediaType.OTHER -> false
    }

    companion object {
        val ALL = MediaTypeFilter(includeCr3 = true, includeJpg = true, includeMp4 = true)
        val CR3_ONLY = MediaTypeFilter(includeCr3 = true, includeJpg = false, includeMp4 = false)
    }
}

data class CameraObject(
    val handle: Int,
    val storageId: Int,
    val fileName: String,
    val mediaType: MediaType,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val captureDateRaw: String,
    val captureEpochMs: Long,
    val isProtectedOrFavorite: Boolean,
    val hasThumbnail: Boolean,
) {
    companion object {
        fun parsePtpCaptureDateMs(raw: String): Long {
            if (raw.length < 15) return 0L
            return try {
                val base = raw.substring(0, 15)
                SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).parse(base)?.time ?: 0L
            } catch (_: Exception) {
                0L
            }
        }
    }
}

data class DownloadVerification(
    val bytesReceived: Long,
    val expectedSize: Long,
    val sha256Hex: String,
    val durationMs: Long,
)

sealed interface TransportSessionState {
    data object Disconnected : TransportSessionState
    data class Connecting(val host: String, val port: Int) : TransportSessionState
    data class Connected(val info: CameraInfo, val latencyMs: Long?) : TransportSessionState
    data class Reconnecting(val attempt: Int, val reason: String) : TransportSessionState
    data class Error(val message: String, val causeSummary: String? = null) : TransportSessionState
}

enum class PtpLogDirection {
    TX, RX, INFO, ERR
}

data class PtpLogEntry(
    val id: Long,
    val timestampMs: Long,
    val direction: PtpLogDirection,
    val packetType: String,
    val summary: String,
    val hexPreview: String = "",
)
