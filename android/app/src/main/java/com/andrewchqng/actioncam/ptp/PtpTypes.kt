package com.andrewchqng.actioncam.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class PtpDataType(val code: Int, val label: String) {
    INT8(0x0001, "INT8"),
    UINT8(0x0002, "UINT8"),
    INT16(0x0003, "INT16"),
    UINT16(0x0004, "UINT16"),
    INT32(0x0005, "INT32"),
    UINT32(0x0006, "UINT32"),
    INT64(0x0007, "INT64"),
    UINT64(0x0008, "UINT64"),
    AUINT8(0x4002, "UINT8[]"),
    AUINT16(0x4004, "UINT16[]"),
    AUINT32(0x4006, "UINT32[]"),
    STRING(0xFFFF, "STR"),
    UNKNOWN(0x0000, "RAW");

    companion object {
        fun fromCode(code: Int): PtpDataType =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

sealed class PtpValue {
    data class IntVal(val value: Long) : PtpValue()
    data class StrVal(val value: String) : PtpValue()
    data class BytesVal(val value: ByteArray) : PtpValue() {
        override fun equals(other: Any?): Boolean =
            other is BytesVal && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
    }
    data class U16Array(val values: List<Int>) : PtpValue()
    data class U32Array(val values: List<Long>) : PtpValue()
    data class RawVal(val dataTypeCode: Int, val bytes: ByteArray) : PtpValue() {
        override fun equals(other: Any?): Boolean =
            other is RawVal && dataTypeCode == other.dataTypeCode && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = 31 * dataTypeCode + bytes.contentHashCode()
    }

    fun rawDisplay(): String = when (this) {
        is IntVal -> value.toString()
        is StrVal -> value
        is BytesVal -> value.joinToString("") { "%02x".format(it) }
        is U16Array -> values.toString()
        is U32Array -> values.toString()
        is RawVal -> "0x%04x:%s".format(dataTypeCode, bytes.take(16).joinToString("") { "%02x".format(it) })
    }
}

sealed class PtpForm {
    data object None : PtpForm()
    data class Range(val min: PtpValue, val max: PtpValue, val step: PtpValue) : PtpForm()
    data class Enum(val values: List<PtpValue>) : PtpForm()
}

data class PtpPropDesc(
    val code: Int,
    val dataType: PtpDataType,
    val rawDataType: Int,
    val writable: Boolean,
    val defaultValue: PtpValue?,
    val currentValue: PtpValue?,
    val form: PtpForm,
    val responseCode: Int = PtpCodec.RC_OK,
)

data class PtpDeviceInfo(
    val ops: List<Int>,
    val events: List<Int>,
    val props: List<Int>,
)

data class PtpStorageInfo(
    val storageId: Long,
    val maxCapacityBytes: Long,
    val freeSpaceBytes: Long,
)

class PtpException(message: String, val responseCode: Int? = null, cause: Throwable? = null) :
    Exception(message, cause)

object PtpCodec {
    const val RC_OK = 0x2001
    const val RC_SESSION_ALREADY_OPEN = 0x201E

    const val OP_GET_DEVICE_INFO = 0x1001
    const val OP_OPEN_SESSION = 0x1002
    const val OP_CLOSE_SESSION = 0x1003
    const val OP_GET_STORAGE_IDS = 0x1004
    const val OP_GET_STORAGE_INFO = 0x1005
    const val OP_GET_DEVICE_PROP_DESC = 0x1014
    const val OP_GET_DEVICE_PROP_VALUE = 0x1015
    const val OP_SET_DEVICE_PROP_VALUE = 0x1016

    fun readString(buf: ByteBuffer): String {
        if (buf.remaining() < 1) return ""
        val charCount = buf.get().toInt() and 0xFF
        if (charCount == 0) return ""
        val byteLen = charCount * 2
        if (buf.remaining() < byteLen) {
            throw PtpException("Truncated PTP string: need $byteLen, have ${buf.remaining()}")
        }
        val bytes = ByteArray(byteLen)
        buf.get(bytes)
        val decoded = String(bytes, Charsets.UTF_16LE)
        return decoded.trimEnd('\u0000')
    }

    fun writeString(value: String): ByteArray {
        if (value.isEmpty()) return byteArrayOf(0)
        val withNull = value + "\u0000"
        val charCount = withNull.length
        if (charCount > 255) {
            throw PtpException("PTP string too long: $charCount chars")
        }
        val strBytes = withNull.toByteArray(Charsets.UTF_16LE)
        return ByteBuffer.allocate(1 + strBytes.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(charCount.toByte())
            .put(strBytes)
            .array()
    }

    fun readU16Array(buf: ByteBuffer): List<Int> {
        if (buf.remaining() < 4) return emptyList()
        val count = buf.int
        if (count < 0 || buf.remaining() < count * 2) {
            throw PtpException("Invalid UINT16 array length: $count")
        }
        return List(count) { buf.short.toInt() and 0xFFFF }
    }

    fun readU32Array(buf: ByteBuffer): List<Long> {
        if (buf.remaining() < 4) return emptyList()
        val count = buf.int
        if (count < 0 || buf.remaining() < count * 4) {
            throw PtpException("Invalid UINT32 array length: $count")
        }
        return List(count) { buf.int.toLong() and 0xFFFFFFFFL }
    }

    fun readValue(buf: ByteBuffer, dataTypeCode: Int): PtpValue {
        return when (PtpDataType.fromCode(dataTypeCode)) {
            PtpDataType.INT8 -> PtpValue.IntVal(buf.get().toLong())
            PtpDataType.UINT8 -> PtpValue.IntVal((buf.get().toInt() and 0xFF).toLong())
            PtpDataType.INT16 -> PtpValue.IntVal(buf.short.toLong())
            PtpDataType.UINT16 -> PtpValue.IntVal((buf.short.toInt() and 0xFFFF).toLong())
            PtpDataType.INT32 -> PtpValue.IntVal(buf.int.toLong())
            PtpDataType.UINT32 -> PtpValue.IntVal(buf.int.toLong() and 0xFFFFFFFFL)
            PtpDataType.INT64 -> PtpValue.IntVal(buf.long)
            PtpDataType.UINT64 -> PtpValue.IntVal(buf.long)
            PtpDataType.STRING -> PtpValue.StrVal(readString(buf))
            PtpDataType.AUINT8 -> {
                val len = buf.int
                val arr = ByteArray(len.coerceAtLeast(0).coerceAtMost(buf.remaining()))
                buf.get(arr)
                PtpValue.BytesVal(arr)
            }
            PtpDataType.AUINT16 -> PtpValue.U16Array(readU16Array(buf))
            PtpDataType.AUINT32 -> PtpValue.U32Array(readU32Array(buf))
            PtpDataType.UNKNOWN -> {
                val rem = ByteArray(buf.remaining())
                buf.get(rem)
                PtpValue.RawVal(dataTypeCode, rem)
            }
        }
    }

    fun encodeValue(dataType: PtpDataType, value: PtpValue): ByteArray {
        val bb = { n: Int -> ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN) }
        return when (dataType) {
            PtpDataType.INT8, PtpDataType.UINT8 -> {
                val v = (value as PtpValue.IntVal).value
                byteArrayOf((v and 0xFFL).toByte())
            }
            PtpDataType.INT16, PtpDataType.UINT16 -> {
                val v = (value as PtpValue.IntVal).value
                bb(2).putShort((v and 0xFFFFL).toShort()).array()
            }
            PtpDataType.INT32, PtpDataType.UINT32 -> {
                val v = (value as PtpValue.IntVal).value
                bb(4).putInt((v and 0xFFFFFFFFL).toInt()).array()
            }
            PtpDataType.INT64, PtpDataType.UINT64 -> {
                val v = (value as PtpValue.IntVal).value
                bb(8).putLong(v).array()
            }
            PtpDataType.STRING -> writeString((value as PtpValue.StrVal).value)
            else -> throw PtpException("Encoding not supported for type ${dataType.label}")
        }
    }

    fun parseDeviceInfo(bytes: ByteArray): PtpDeviceInfo {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.short // standard version
        buf.int // vendor extension id
        buf.short // vendor extension version
        readString(buf) // extension desc
        buf.short // functional mode
        val ops = readU16Array(buf)
        val events = readU16Array(buf)
        val props = readU16Array(buf)
        return PtpDeviceInfo(ops, events, props)
    }

    fun parsePropDesc(code: Int, bytes: ByteArray): PtpPropDesc {
        if (bytes.size < 5) {
            throw PtpException("PropDesc too short for 0x%04x (%d bytes)".format(code, bytes.size))
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val propCode = buf.short.toInt() and 0xFFFF
        val dtCode = buf.short.toInt() and 0xFFFF
        val writable = (buf.get().toInt() and 0xFF) != 0
        val dataType = PtpDataType.fromCode(dtCode)

        val defaultVal = if (buf.hasRemaining()) readValue(buf, dtCode) else null
        val currentVal = if (buf.hasRemaining()) readValue(buf, dtCode) else null

        val form: PtpForm = if (!buf.hasRemaining()) {
            PtpForm.None
        } else {
            when (buf.get().toInt() and 0xFF) {
                1 -> {
                    val min = readValue(buf, dtCode)
                    val max = readValue(buf, dtCode)
                    val step = readValue(buf, dtCode)
                    PtpForm.Range(min, max, step)
                }
                2 -> {
                    val cnt = buf.short.toInt() and 0xFFFF
                    val items = ArrayList<PtpValue>(cnt)
                    repeat(cnt) {
                        items += readValue(buf, dtCode)
                    }
                    PtpForm.Enum(items)
                }
                else -> PtpForm.None
            }
        }

        return PtpPropDesc(
            code = propCode,
            dataType = dataType,
            rawDataType = dtCode,
            writable = writable,
            defaultValue = defaultVal,
            currentValue = currentVal,
            form = form,
        )
    }

    fun parseStorageIds(bytes: ByteArray): List<Long> {
        if (bytes.size < 4) return emptyList()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return readU32Array(buf)
    }

    fun parseStorageInfo(storageId: Long, bytes: ByteArray): PtpStorageInfo? {
        if (bytes.size < 26) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.short // storage type
        buf.short // fs type
        buf.short // access capability
        val maxCap = buf.long
        val freeBytes = buf.long
        return PtpStorageInfo(storageId, maxCap, freeBytes)
    }
}
