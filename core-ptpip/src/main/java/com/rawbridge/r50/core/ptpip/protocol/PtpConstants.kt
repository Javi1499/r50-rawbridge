package com.rawbridge.r50.core.ptpip.protocol

/**
 * Standard PTP/IP (ISO 15740 over TCP/IP) and Canon EOS vendor-specific constants.
 *
 * Values tagged [VERIFY_ON_R50] should be double-checked against live packet captures from
 * a physical Canon EOS R50 in EOS Utility / Wi-Fi mode using the built-in Diagnostics log exporter.
 */
object PtpConstants {
    const val DEFAULT_PORT: Int = 15740
    const val PROTOCOL_VERSION_1_0: Int = 0x00010000

    /** Hard ceiling for a single PTP/IP packet frame to prevent OOM on malformed streams. */
    const val MAX_PACKET_SIZE_BYTES: Int = 32 * 1024 * 1024 // 32 MiB

    /** Default chunk size for GetPartialObject (0x101B) and streaming reads. */
    const val DEFAULT_CHUNK_SIZE_BYTES: Int = 256 * 1024 // 256 KiB

    /** Default socket read/write buffer size tuned for high-throughput Wi-Fi RAW transfers. */
    const val SOCKET_BUFFER_SIZE_BYTES: Int = 256 * 1024

    /** Root storage ID value used to query all camera storage media. */
    const val ALL_STORAGES: Int = 0xFFFFFFFF.toInt()
    const val ALL_FORMATS: Int = 0x00000000
    const val ROOT_ASSOCIATION: Int = 0xFFFFFFFF.toInt()
}

object PtpIpPacketType {
    const val INIT_COMMAND_REQUEST: Int = 1
    const val INIT_COMMAND_ACK: Int = 2
    const val INIT_EVENT_REQUEST: Int = 3
    const val INIT_EVENT_ACK: Int = 4
    const val INIT_FAIL: Int = 5
    const val CMD_REQUEST: Int = 6
    const val CMD_RESPONSE: Int = 7
    const val EVENT: Int = 8
    const val START_DATA_PACKET: Int = 9
    const val DATA_PACKET: Int = 10
    const val CANCEL_PACKET: Int = 11
    const val END_DATA_PACKET: Int = 12
    const val PROBE_REQUEST: Int = 13
    const val PROBE_RESPONSE: Int = 14

    fun nameOf(type: Int): String = when (type) {
        INIT_COMMAND_REQUEST -> "INIT_CMD_REQ"
        INIT_COMMAND_ACK -> "INIT_CMD_ACK"
        INIT_EVENT_REQUEST -> "INIT_EVT_REQ"
        INIT_EVENT_ACK -> "INIT_EVT_ACK"
        INIT_FAIL -> "INIT_FAIL"
        CMD_REQUEST -> "CMD_REQ"
        CMD_RESPONSE -> "CMD_RESP"
        EVENT -> "EVENT"
        START_DATA_PACKET -> "START_DATA"
        DATA_PACKET -> "DATA"
        CANCEL_PACKET -> "CANCEL"
        END_DATA_PACKET -> "END_DATA"
        PROBE_REQUEST -> "PROBE_REQ"
        PROBE_RESPONSE -> "PROBE_RESP"
        else -> "UNKNOWN(0x${type.toString(16).uppercase()})"
    }
}

object PtpOpCode {
    // Standard ISO 15740 operations
    const val GET_DEVICE_INFO: Int = 0x1001
    const val OPEN_SESSION: Int = 0x1002
    const val CLOSE_SESSION: Int = 0x1003
    const val GET_STORAGE_IDS: Int = 0x1004
    const val GET_STORAGE_INFO: Int = 0x1005
    const val GET_NUM_OBJECTS: Int = 0x1006
    const val GET_OBJECT_HANDLES: Int = 0x1007
    const val GET_OBJECT_INFO: Int = 0x1008
    const val GET_OBJECT: Int = 0x1009
    const val GET_THUMB: Int = 0x100A
    const val GET_PARTIAL_OBJECT: Int = 0x101B

    // Canon EOS extended operations [VERIFY_ON_R50]
    const val EOS_GET_STORAGE_IDS: Int = 0x9101
    const val EOS_GET_OBJECT: Int = 0x9107
    const val EOS_GET_STORAGE_INFO: Int = 0x9108
    const val EOS_GET_OBJECT_INFO_EX: Int = 0x9109
    const val EOS_SET_REMOTE_MODE: Int = 0x9114
    const val EOS_SET_EVENT_MODE: Int = 0x9115
    const val EOS_GET_EVENT: Int = 0x9116

    fun nameOf(opCode: Int): String = when (opCode) {
        GET_DEVICE_INFO -> "GetDeviceInfo"
        OPEN_SESSION -> "OpenSession"
        CLOSE_SESSION -> "CloseSession"
        GET_STORAGE_IDS -> "GetStorageIDs"
        GET_STORAGE_INFO -> "GetStorageInfo"
        GET_NUM_OBJECTS -> "GetNumObjects"
        GET_OBJECT_HANDLES -> "GetObjectHandles"
        GET_OBJECT_INFO -> "GetObjectInfo"
        GET_OBJECT -> "GetObject"
        GET_THUMB -> "GetThumb"
        GET_PARTIAL_OBJECT -> "GetPartialObject"
        EOS_GET_STORAGE_IDS -> "EOS_GetStorageIDs"
        EOS_GET_OBJECT -> "EOS_GetObject"
        EOS_GET_STORAGE_INFO -> "EOS_GetStorageInfo"
        EOS_GET_OBJECT_INFO_EX -> "EOS_GetObjectInfoEx"
        EOS_SET_REMOTE_MODE -> "EOS_SetRemoteMode"
        EOS_SET_EVENT_MODE -> "EOS_SetEventMode"
        EOS_GET_EVENT -> "EOS_GetEvent"
        else -> "Op(0x${opCode.toString(16).uppercase()})"
    }
}

object PtpResponseCode {
    const val OK: Int = 0x2001
    const val GENERAL_ERROR: Int = 0x2002
    const val SESSION_NOT_OPEN: Int = 0x2003
    const val INVALID_TRANSACTION_ID: Int = 0x2004
    const val OPERATION_NOT_SUPPORTED: Int = 0x2005
    const val PARAMETER_NOT_SUPPORTED: Int = 0x2006
    const val INVALID_STORAGE_ID: Int = 0x2008
    const val INVALID_OBJECT_HANDLE: Int = 0x2009
    const val DEVICE_BUSY: Int = 0x2019
    const val SESSION_ALREADY_OPEN: Int = 0x201E

    fun nameOf(code: Int): String = when (code) {
        OK -> "OK"
        GENERAL_ERROR -> "GeneralError"
        SESSION_NOT_OPEN -> "SessionNotOpen"
        INVALID_TRANSACTION_ID -> "InvalidTransactionID"
        OPERATION_NOT_SUPPORTED -> "OperationNotSupported"
        PARAMETER_NOT_SUPPORTED -> "ParameterNotSupported"
        INVALID_STORAGE_ID -> "InvalidStorageID"
        INVALID_OBJECT_HANDLE -> "InvalidObjectHandle"
        DEVICE_BUSY -> "DeviceBusy"
        SESSION_ALREADY_OPEN -> "SessionAlreadyOpen"
        else -> "Resp(0x${code.toString(16).uppercase()})"
    }
}

object PtpObjectFormat {
    const val ASSOCIATION: Int = 0x3001
    const val EXIF_JPEG: Int = 0x3801
    const val CANON_CR3: Int = 0xB108 // [VERIFY_ON_R50] Standard Canon DIGIC 8/X CR3 code
    const val MP4: Int = 0xB982
}

/**
 * CIPA DC-X005 DataPhaseInfo values:
 * - 1: No Data or Data-In (Camera -> Host)
 * - 2: Data-Out (Host -> Camera)
 */
object PtpDataPhaseInfo {
    const val NO_DATA_OR_DATA_IN: Int = 1
    const val DATA_IN: Int = 1 // Alias for readability
    const val DATA_OUT: Int = 2
}
