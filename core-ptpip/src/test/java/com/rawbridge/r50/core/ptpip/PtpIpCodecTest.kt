package com.rawbridge.r50.core.ptpip

import com.rawbridge.r50.core.ptpip.protocol.PtpConstants
import com.rawbridge.r50.core.ptpip.protocol.PtpDataPhaseInfo
import com.rawbridge.r50.core.ptpip.protocol.PtpIpCodec
import com.rawbridge.r50.core.ptpip.protocol.PtpIpPacket
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectFormat
import com.rawbridge.r50.core.ptpip.protocol.PtpObjectInfo
import com.rawbridge.r50.core.ptpip.protocol.PtpOpCode
import com.rawbridge.r50.core.ptpip.protocol.PtpResponseCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PtpIpCodecTest {

    @Test
    fun roundTripInitHandshakePackets() {
        val guid = ByteArray(16) { it.toByte() }
        val initReq = PtpIpPacket.InitCommandRequest(
            guid = guid,
            friendlyName = "R50RawBridge-S24U",
            protocolVersion = PtpConstants.PROTOCOL_VERSION_1_0,
        )
        assertEquals(initReq, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(initReq))))

        val initAck = PtpIpPacket.InitCommandAck(
            connectionNumber = 42,
            responderGuid = ByteArray(16) { (it + 10).toByte() },
            responderFriendlyName = "Canon EOS R50",
            responderProtocolVersion = PtpConstants.PROTOCOL_VERSION_1_0,
        )
        assertEquals(initAck, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(initAck))))

        val eventReq = PtpIpPacket.InitEventRequest(connectionNumber = 42)
        assertEquals(eventReq, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(eventReq))))

        assertEquals(
            PtpIpPacket.InitEventAck,
            PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(PtpIpPacket.InitEventAck))),
        )
    }

    @Test
    fun roundTripCommandDataAndProbePackets() {
        val cmdReq = PtpIpPacket.CmdRequest(
            dataPhaseInfo = PtpDataPhaseInfo.DATA_IN,
            opCode = PtpOpCode.GET_PARTIAL_OBJECT,
            transactionId = 99,
            params = intArrayOf(0x00010002, 0, 262144),
        )
        assertEquals(cmdReq, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(cmdReq))))

        val cmdResp = PtpIpPacket.CmdResponse(
            responseCode = PtpResponseCode.OK,
            transactionId = 99,
            params = intArrayOf(1),
        )
        assertEquals(cmdResp, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(cmdResp))))

        val startData = PtpIpPacket.StartDataPacket(transactionId = 99, totalDataLength = 32_500_000L)
        assertEquals(startData, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(startData))))

        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70)
        val data = PtpIpPacket.DataPacket(transactionId = 99, payload = payload)
        assertEquals(data, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(data))))

        val endData = PtpIpPacket.EndDataPacket(transactionId = 99, payload = byteArrayOf(1, 2, 3))
        assertEquals(endData, PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(endData))))

        assertEquals(
            PtpIpPacket.ProbeRequest,
            PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(PtpIpPacket.ProbeRequest))),
        )
        assertEquals(
            PtpIpPacket.ProbeResponse,
            PtpIpCodec.readPacket(ByteArrayInputStream(PtpIpCodec.encodePacket(PtpIpPacket.ProbeResponse))),
        )
    }

    @Test
    fun roundTripCanonCr3ObjectInfo() {
        val original = PtpObjectInfo(
            storageId = 0x00010001,
            objectFormat = PtpObjectFormat.CANON_CR3,
            protectionStatus = 1,
            objectCompressedSize = 28_456_123L,
            thumbFormat = PtpObjectFormat.EXIF_JPEG,
            thumbCompressedSize = 14_320L,
            thumbPixWidth = 160,
            thumbPixHeight = 120,
            imagePixWidth = 6000,
            imagePixHeight = 4000,
            imageBitDepth = 14,
            parentObject = 0x00010000,
            associationType = 0,
            associationDesc = 0,
            sequenceNumber = 7,
            filename = "IMG_5012.CR3",
            captureDate = "20261220T120530",
            modificationDate = "20261220T120530",
            keywords = "favorite",
        )
        val decoded = PtpIpCodec.decodeObjectInfo(PtpIpCodec.encodeObjectInfo(original))
        assertEquals(original, decoded)
        assertTrue(decoded.isProtectedOrFavorite)
        assertTrue(decoded.hasThumbnail)
    }

    @Test(expected = PtpIpCodec.PtpProtocolException::class)
    fun rejectsInvalidPacketLengthSmallerThanHeader() {
        val malformed = ByteBuffer.allocate(8)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(4) // invalid length < 8
            .putInt(1)
            .array()
        PtpIpCodec.readPacket(ByteArrayInputStream(malformed))
    }

    @Test(expected = EOFException::class)
    fun rejectsTruncatedStream() {
        val partial = byteArrayOf(0x10, 0x00, 0x00)
        PtpIpCodec.readPacket(ByteArrayInputStream(partial))
    }
}
