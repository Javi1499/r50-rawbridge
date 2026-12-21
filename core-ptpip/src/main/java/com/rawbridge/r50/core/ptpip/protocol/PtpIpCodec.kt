package com.rawbridge.r50.core.ptpip.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Little-endian PTP/IP packet encoder/decoder and ISO 15740 dataset serializer.
 * Pure JVM implementation with strict bounds validation to safely handle corrupted streams.
 */
object PtpIpCodec {

    class PtpProtocolException(message: String, cause: Throwable? = null) :
        IOException(message, cause)

    fun writePacket(out: OutputStream, packet: PtpIpPacket) {
        val frame = encodePacket(packet)
        out.write(frame)
        out.flush()
    }

    fun readPacket(input: InputStream): PtpIpPacket {
        val header = readFully(input, 8)
        val headerBuf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val length = headerBuf.int
        val type = headerBuf.int

        if (length < 8) {
            throw PtpProtocolException("Invalid PTP/IP packet length: $length (minimum is 8)")
        }
        if (length > PtpConstants.MAX_PACKET_SIZE_BYTES) {
            throw PtpProtocolException(
                "PTP/IP packet length $length exceeds safety limit ${PtpConstants.MAX_PACKET_SIZE_BYTES}",
            )
        }

        val bodyLength = length - 8
        val body = if (bodyLength > 0) readFully(input, bodyLength) else ByteArray(0)
        return decodePacket(type, body)
    }

    fun encodePacket(packet: PtpIpPacket): ByteArray {
        val body = ByteArrayOutputStream()
        when (packet) {
            is PtpIpPacket.InitCommandRequest -> {
                body.write(packet.guid)
                body.write(encodeNullTerminatedUtf16(packet.friendlyName))
                writeUInt32LE(body, packet.protocolVersion)
            }

            is PtpIpPacket.InitCommandAck -> {
                writeUInt32LE(body, packet.connectionNumber)
                body.write(packet.responderGuid)
                body.write(encodeNullTerminatedUtf16(packet.responderFriendlyName))
                writeUInt32LE(body, packet.responderProtocolVersion)
            }

            is PtpIpPacket.InitEventRequest -> {
                writeUInt32LE(body, packet.connectionNumber)
            }

            PtpIpPacket.InitEventAck -> Unit

            is PtpIpPacket.InitFail -> {
                writeUInt32LE(body, packet.reason)
            }

            is PtpIpPacket.CmdRequest -> {
                writeUInt32LE(body, packet.dataPhaseInfo)
                writeUInt16LE(body, packet.opCode)
                writeUInt32LE(body, packet.transactionId)
                packet.params.forEach { writeUInt32LE(body, it) }
            }

            is PtpIpPacket.CmdResponse -> {
                writeUInt16LE(body, packet.responseCode)
                writeUInt32LE(body, packet.transactionId)
                packet.params.forEach { writeUInt32LE(body, it) }
            }

            is PtpIpPacket.EventPacket -> {
                writeUInt16LE(body, packet.eventCode)
                writeUInt32LE(body, packet.transactionId)
                packet.params.forEach { writeUInt32LE(body, it) }
            }

            is PtpIpPacket.StartDataPacket -> {
                writeUInt32LE(body, packet.transactionId)
                writeUInt64LE(body, packet.totalDataLength)
            }

            is PtpIpPacket.DataPacket -> {
                writeUInt32LE(body, packet.transactionId)
                body.write(packet.payload)
            }

            is PtpIpPacket.CancelPacket -> {
                writeUInt32LE(body, packet.transactionId)
            }

            is PtpIpPacket.EndDataPacket -> {
                writeUInt32LE(body, packet.transactionId)
                body.write(packet.payload)
            }

            PtpIpPacket.ProbeRequest -> Unit
            PtpIpPacket.ProbeResponse -> Unit
        }

        val bodyBytes = body.toByteArray()
        val totalLength = 8 + bodyBytes.size
        val frame = ByteBuffer.allocate(totalLength).order(ByteOrder.LITTLE_ENDIAN)
        frame.putInt(totalLength)
        frame.putInt(packet.packetType)
        frame.put(bodyBytes)
        return frame.array()
    }

    fun decodePacket(type: Int, body: ByteArray): PtpIpPacket {
        val buf = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        return when (type) {
            PtpIpPacketType.INIT_COMMAND_REQUEST -> {
                requireRemaining(buf, 16 + 2 + 4, "INIT_COMMAND_REQUEST")
                val guid = ByteArray(16).also { buf.get(it) }
                val name = decodeNullTerminatedUtf16(buf, reserveTrailingBytes = 4)
                val version = buf.int
                PtpIpPacket.InitCommandRequest(guid, name, version)
            }

            PtpIpPacketType.INIT_COMMAND_ACK -> {
                requireRemaining(buf, 4 + 16 + 2 + 4, "INIT_COMMAND_ACK")
                val connNumber = buf.int
                val guid = ByteArray(16).also { buf.get(it) }
                val name = decodeNullTerminatedUtf16(buf, reserveTrailingBytes = 4)
                val version = buf.int
                PtpIpPacket.InitCommandAck(connNumber, guid, name, version)
            }

            PtpIpPacketType.INIT_EVENT_REQUEST -> {
                requireRemaining(buf, 4, "INIT_EVENT_REQUEST")
                PtpIpPacket.InitEventRequest(buf.int)
            }

            PtpIpPacketType.INIT_EVENT_ACK -> PtpIpPacket.InitEventAck

            PtpIpPacketType.INIT_FAIL -> {
                requireRemaining(buf, 4, "INIT_FAIL")
                PtpIpPacket.InitFail(buf.int)
            }

            PtpIpPacketType.CMD_REQUEST -> {
                requireRemaining(buf, 10, "CMD_REQUEST")
                val dataPhase = buf.int
                val opCode = buf.short.toInt() and 0xFFFF
                val txId = buf.int
                val params = readRemainingUInt32s(buf)
                PtpIpPacket.CmdRequest(dataPhase, opCode, txId, params)
            }

            PtpIpPacketType.CMD_RESPONSE -> {
                requireRemaining(buf, 6, "CMD_RESPONSE")
                val responseCode = buf.short.toInt() and 0xFFFF
                val txId = buf.int
                val params = readRemainingUInt32s(buf)
                PtpIpPacket.CmdResponse(responseCode, txId, params)
            }

            PtpIpPacketType.EVENT -> {
                requireRemaining(buf, 6, "EVENT")
                val eventCode = buf.short.toInt() and 0xFFFF
                val txId = buf.int
                val params = readRemainingUInt32s(buf)
                PtpIpPacket.EventPacket(eventCode, txId, params)
            }

            PtpIpPacketType.START_DATA_PACKET -> {
                requireRemaining(buf, 12, "START_DATA_PACKET")
                val txId = buf.int
                val totalLength = buf.long
                PtpIpPacket.StartDataPacket(txId, totalLength)
            }

            PtpIpPacketType.DATA_PACKET -> {
                requireRemaining(buf, 4, "DATA_PACKET")
                val txId = buf.int
                val payload = ByteArray(buf.remaining()).also { buf.get(it) }
                PtpIpPacket.DataPacket(txId, payload)
            }

            PtpIpPacketType.CANCEL_PACKET -> {
                requireRemaining(buf, 4, "CANCEL_PACKET")
                PtpIpPacket.CancelPacket(buf.int)
            }

            PtpIpPacketType.END_DATA_PACKET -> {
                requireRemaining(buf, 4, "END_DATA_PACKET")
                val txId = buf.int
                val payload = ByteArray(buf.remaining()).also { buf.get(it) }
                PtpIpPacket.EndDataPacket(txId, payload)
            }

            PtpIpPacketType.PROBE_REQUEST -> PtpIpPacket.ProbeRequest
            PtpIpPacketType.PROBE_RESPONSE -> PtpIpPacket.ProbeResponse

            else -> throw PtpProtocolException("Unsupported PTP/IP packet type: $type")
        }
    }

    fun encodeUInt32Array(values: IntArray): ByteArray {
        val buf = ByteBuffer.allocate(4 + values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(values.size)
        values.forEach { buf.putInt(it) }
        return buf.array()
    }

    fun decodeUInt32Array(data: ByteArray): IntArray {
        if (data.size < 4) throw PtpProtocolException("UInt32 array too short: ${data.size}")
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val count = buf.int
        if (count < 0 || count > (data.size - 4) / 4) {
            throw PtpProtocolException("Invalid UInt32 array count: $count (size=${data.size})")
        }
        return IntArray(count) { buf.int }
    }

    fun encodeObjectInfo(info: PtpObjectInfo): ByteArray {
        val out = ByteArrayOutputStream()
        writeUInt32LE(out, info.storageId)
        writeUInt16LE(out, info.objectFormat)
        writeUInt16LE(out, info.protectionStatus)
        writeUInt32LE(out, info.objectCompressedSize.toInt())
        writeUInt16LE(out, info.thumbFormat)
        writeUInt32LE(out, info.thumbCompressedSize.toInt())
        writeUInt32LE(out, info.thumbPixWidth)
        writeUInt32LE(out, info.thumbPixHeight)
        writeUInt32LE(out, info.imagePixWidth)
        writeUInt32LE(out, info.imagePixHeight)
        writeUInt32LE(out, info.imageBitDepth)
        writeUInt32LE(out, info.parentObject)
        writeUInt16LE(out, info.associationType)
        writeUInt32LE(out, info.associationDesc)
        writeUInt32LE(out, info.sequenceNumber)
        out.write(encodePtpString(info.filename))
        out.write(encodePtpString(info.captureDate))
        out.write(encodePtpString(info.modificationDate))
        out.write(encodePtpString(info.keywords))
        return out.toByteArray()
    }

    fun decodeObjectInfo(data: ByteArray): PtpObjectInfo {
        if (data.size < 52) {
            throw PtpProtocolException("ObjectInfo dataset too short: ${data.size} bytes")
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val storageId = buf.int
        val objectFormat = buf.short.toInt() and 0xFFFF
        val protectionStatus = buf.short.toInt() and 0xFFFF
        val compressedSize = buf.int.toLong() and 0xFFFFFFFFL
        val thumbFormat = buf.short.toInt() and 0xFFFF
        val thumbSize = buf.int.toLong() and 0xFFFFFFFFL
        val thumbW = buf.int
        val thumbH = buf.int
        val imageW = buf.int
        val imageH = buf.int
        val bitDepth = buf.int
        val parentObject = buf.int
        val assocType = buf.short.toInt() and 0xFFFF
        val assocDesc = buf.int
        val seqNumber = buf.int
        val filename = decodePtpString(buf)
        val captureDate = decodePtpString(buf)
        val modDate = decodePtpString(buf)
        val keywords = decodePtpString(buf)
        return PtpObjectInfo(
            storageId = storageId,
            objectFormat = objectFormat,
            protectionStatus = protectionStatus,
            objectCompressedSize = compressedSize,
            thumbFormat = thumbFormat,
            thumbCompressedSize = thumbSize,
            thumbPixWidth = thumbW,
            thumbPixHeight = thumbH,
            imagePixWidth = imageW,
            imagePixHeight = imageH,
            imageBitDepth = bitDepth,
            parentObject = parentObject,
            associationType = assocType,
            associationDesc = assocDesc,
            sequenceNumber = seqNumber,
            filename = filename,
            captureDate = captureDate,
            modificationDate = modDate,
            keywords = keywords,
        )
    }

    fun encodePtpString(value: String): ByteArray {
        if (value.isEmpty()) return byteArrayOf(0)
        val clipped = if (value.length > 254) value.substring(0, 254) else value
        val charsWithNull = clipped.length + 1
        val utf16 = (clipped + "\u0000").toByteArray(StandardCharsets.UTF_16LE)
        val out = ByteArray(1 + utf16.size)
        out[0] = charsWithNull.toByte()
        System.arraycopy(utf16, 0, out, 1, utf16.size)
        return out
    }

    fun decodePtpString(buf: ByteBuffer): String {
        if (!buf.hasRemaining()) return ""
        val numChars = buf.get().toInt() and 0xFF
        if (numChars == 0) return ""
        val byteCount = numChars * 2
        if (buf.remaining() < byteCount) {
            throw PtpProtocolException(
                "Truncated PTP string: expected $byteCount bytes, remaining ${buf.remaining()}",
            )
        }
        val raw = ByteArray(byteCount).also { buf.get(it) }
        val decoded = String(raw, StandardCharsets.UTF_16LE)
        return decoded.trimEnd('\u0000')
    }

    fun encodeNullTerminatedUtf16(value: String): ByteArray =
        (value + "\u0000").toByteArray(StandardCharsets.UTF_16LE)

    fun decodeNullTerminatedUtf16(buf: ByteBuffer, reserveTrailingBytes: Int = 0): String {
        val out = ByteArrayOutputStream()
        while (buf.remaining() - reserveTrailingBytes >= 2) {
            val lo = buf.get()
            val hi = buf.get()
            if (lo.toInt() == 0 && hi.toInt() == 0) {
                return String(out.toByteArray(), StandardCharsets.UTF_16LE)
            }
            out.write(lo.toInt() and 0xFF)
            out.write(hi.toInt() and 0xFF)
        }
        throw PtpProtocolException("Unterminated UTF-16LE string in PTP/IP handshake packet")
    }

    fun formatHexSummary(bytes: ByteArray, maxBytes: Int = 24): String {
        if (bytes.isEmpty()) return "<empty>"
        val count = minOf(bytes.size, maxBytes)
        val sb = StringBuilder(count * 3 + 12)
        for (i in 0 until count) {
            if (i > 0) sb.append(' ')
            sb.append(String.format("%02X", bytes[i]))
        }
        if (bytes.size > maxBytes) {
            sb.append(" … (+").append(bytes.size - maxBytes).append("B)")
        }
        return sb.toString()
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(result, offset, count - offset)
            if (read < 0) {
                throw EOFException("Unexpected EOF while reading PTP/IP frame ($offset/$count bytes)")
            }
            offset += read
        }
        return result
    }

    private fun requireRemaining(buf: ByteBuffer, needed: Int, label: String) {
        if (buf.remaining() < needed) {
            throw PtpProtocolException(
                "$label packet truncated: need $needed bytes, have ${buf.remaining()}",
            )
        }
    }

    private fun readRemainingUInt32s(buf: ByteBuffer): IntArray {
        val count = buf.remaining() / 4
        if (count <= 0) return IntArray(0)
        return IntArray(count) { buf.int }
    }

    private fun writeUInt16LE(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeUInt32LE(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeUInt64LE(out: OutputStream, value: Long) {
        for (shift in 0..56 step 8) {
            out.write(((value ushr shift) and 0xFFL).toInt())
        }
    }
}
