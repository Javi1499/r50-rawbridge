package com.rawbridge.r50.core.ptpip.protocol

/**
 * Strongly typed representation of every PTP/IP frame defined by ISO 15740 over TCP/IP.
 */
sealed interface PtpIpPacket {
    val packetType: Int

    data class InitCommandRequest(
        val guid: ByteArray,
        val friendlyName: String,
        val protocolVersion: Int = PtpConstants.PROTOCOL_VERSION_1_0,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.INIT_COMMAND_REQUEST

        init {
            require(guid.size == 16) { "PTP/IP GUID must be exactly 16 bytes, got ${guid.size}" }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is InitCommandRequest) return false
            return guid.contentEquals(other.guid) &&
                friendlyName == other.friendlyName &&
                protocolVersion == other.protocolVersion
        }

        override fun hashCode(): Int {
            var result = guid.contentHashCode()
            result = 31 * result + friendlyName.hashCode()
            result = 31 * result + protocolVersion
            return result
        }
    }

    data class InitCommandAck(
        val connectionNumber: Int,
        val responderGuid: ByteArray,
        val responderFriendlyName: String,
        val responderProtocolVersion: Int = PtpConstants.PROTOCOL_VERSION_1_0,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.INIT_COMMAND_ACK

        init {
            require(responderGuid.size == 16) {
                "Responder GUID must be exactly 16 bytes, got ${responderGuid.size}"
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is InitCommandAck) return false
            return connectionNumber == other.connectionNumber &&
                responderGuid.contentEquals(other.responderGuid) &&
                responderFriendlyName == other.responderFriendlyName &&
                responderProtocolVersion == other.responderProtocolVersion
        }

        override fun hashCode(): Int {
            var result = connectionNumber
            result = 31 * result + responderGuid.contentHashCode()
            result = 31 * result + responderFriendlyName.hashCode()
            result = 31 * result + responderProtocolVersion
            return result
        }
    }

    data class InitEventRequest(
        val connectionNumber: Int,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.INIT_EVENT_REQUEST
    }

    data object InitEventAck : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.INIT_EVENT_ACK
    }

    data class InitFail(
        val reason: Int,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.INIT_FAIL
    }

    data class CmdRequest(
        val dataPhaseInfo: Int,
        val opCode: Int,
        val transactionId: Int,
        val params: IntArray = IntArray(0),
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.CMD_REQUEST

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CmdRequest) return false
            return dataPhaseInfo == other.dataPhaseInfo &&
                opCode == other.opCode &&
                transactionId == other.transactionId &&
                params.contentEquals(other.params)
        }

        override fun hashCode(): Int {
            var result = dataPhaseInfo
            result = 31 * result + opCode
            result = 31 * result + transactionId
            result = 31 * result + params.contentHashCode()
            return result
        }
    }

    data class CmdResponse(
        val responseCode: Int,
        val transactionId: Int,
        val params: IntArray = IntArray(0),
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.CMD_RESPONSE

        val isOk: Boolean get() = responseCode == PtpResponseCode.OK

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CmdResponse) return false
            return responseCode == other.responseCode &&
                transactionId == other.transactionId &&
                params.contentEquals(other.params)
        }

        override fun hashCode(): Int {
            var result = responseCode
            result = 31 * result + transactionId
            result = 31 * result + params.contentHashCode()
            return result
        }
    }

    data class EventPacket(
        val eventCode: Int,
        val transactionId: Int,
        val params: IntArray = IntArray(0),
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.EVENT

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EventPacket) return false
            return eventCode == other.eventCode &&
                transactionId == other.transactionId &&
                params.contentEquals(other.params)
        }

        override fun hashCode(): Int {
            var result = eventCode
            result = 31 * result + transactionId
            result = 31 * result + params.contentHashCode()
            return result
        }
    }

    data class StartDataPacket(
        val transactionId: Int,
        val totalDataLength: Long,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.START_DATA_PACKET
    }

    data class DataPacket(
        val transactionId: Int,
        val payload: ByteArray,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.DATA_PACKET

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is DataPacket) return false
            return transactionId == other.transactionId && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int = 31 * transactionId + payload.contentHashCode()
    }

    data class CancelPacket(
        val transactionId: Int,
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.CANCEL_PACKET
    }

    data class EndDataPacket(
        val transactionId: Int,
        val payload: ByteArray = ByteArray(0),
    ) : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.END_DATA_PACKET

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EndDataPacket) return false
            return transactionId == other.transactionId && payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int = 31 * transactionId + payload.contentHashCode()
    }

    data object ProbeRequest : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.PROBE_REQUEST
    }

    data object ProbeResponse : PtpIpPacket {
        override val packetType: Int = PtpIpPacketType.PROBE_RESPONSE
    }
}

/**
 * Decoded PTP ObjectInfo dataset (ISO 15740 §5.3.1).
 */
data class PtpObjectInfo(
    val storageId: Int,
    val objectFormat: Int,
    val protectionStatus: Int,
    val objectCompressedSize: Long,
    val thumbFormat: Int,
    val thumbCompressedSize: Long,
    val thumbPixWidth: Int,
    val thumbPixHeight: Int,
    val imagePixWidth: Int,
    val imagePixHeight: Int,
    val imageBitDepth: Int,
    val parentObject: Int,
    val associationType: Int,
    val associationDesc: Int,
    val sequenceNumber: Int,
    val filename: String,
    val captureDate: String,
    val modificationDate: String,
    val keywords: String,
) {
    /** Bit 0 of protectionStatus denotes read-only/protected on Canon cameras. */
    val isProtectedOrFavorite: Boolean
        get() = (protectionStatus and 0x0001) != 0 ||
            keywords.contains("favorite", ignoreCase = true) ||
            keywords.contains("rating", ignoreCase = true)

    val hasThumbnail: Boolean
        get() = thumbCompressedSize > 0L
}
