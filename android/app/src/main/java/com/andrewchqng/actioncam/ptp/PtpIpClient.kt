package com.andrewchqng.actioncam.ptp

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.SocketFactory

class PtpIpClient(
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
    private val timeoutMs: Int = 4000,
) : Closeable {

    private var cmdSocket: Socket? = null
    private var evtSocket: Socket? = null
    private var cmdIn: InputStream? = null
    private var cmdOut: OutputStream? = null
    private var transactionId: Int = 1
    private var sessionOpen: Boolean = false

    val isConnected: Boolean
        get() = sessionOpen && cmdSocket?.isClosed == false

    fun connect(host: String, port: Int): PtpDeviceInfo {
        close()
        val cmd = socketFactory.createSocket()
        val evt = socketFactory.createSocket()
        try {
            cmd.tcpNoDelay = true
            cmd.soTimeout = timeoutMs
            cmd.connect(InetSocketAddress(host, port), timeoutMs)

            val cIn = cmd.getInputStream()
            val cOut = cmd.getOutputStream()

            val guid = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val nameBytes = ("actioncam-ctrl\u0000").toByteArray(Charsets.UTF_16LE)
            val initCmdBody = ByteBuffer.allocate(16 + nameBytes.size + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put(guid)
                .put(nameBytes)
                .putInt(0x00010000)
                .array()

            sendPacket(cOut, PKT_INIT_CMD_REQ, initCmdBody)
            val (pt, bd) = recvPacket(cIn)
            if (pt != PKT_INIT_CMD_ACK) {
                val reason = if (bd.size >= 4) {
                    ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).int
                } else -1
                throw PtpException("PTP/IP Init_Command failed (type=$pt, reason=$reason)")
            }
            val connNum = ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).int

            evt.tcpNoDelay = true
            evt.soTimeout = timeoutMs
            evt.connect(InetSocketAddress(host, port), timeoutMs)
            val eIn = evt.getInputStream()
            val eOut = evt.getOutputStream()
            val initEvtBody = ByteBuffer.allocate(4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(connNum)
                .array()
            sendPacket(eOut, PKT_INIT_EVT_REQ, initEvtBody)
            val (ept, _) = recvPacket(eIn)
            if (ept != PKT_INIT_EVT_ACK) {
                throw PtpException("PTP/IP Init_Event failed (type=$ept)")
            }

            cmdSocket = cmd
            evtSocket = evt
            cmdIn = cIn
            cmdOut = cOut
            transactionId = 1

            val (infoRc, infoBytes) = commandNoData(PtpCodec.OP_GET_DEVICE_INFO)
            if (infoRc != PtpCodec.RC_OK) {
                throw PtpException("GetDeviceInfo failed: 0x%04x".format(infoRc), infoRc)
            }
            val deviceInfo = PtpCodec.parseDeviceInfo(infoBytes)

            val (openRc, _) = commandNoData(PtpCodec.OP_OPEN_SESSION, intArrayOf(1))
            if (openRc != PtpCodec.RC_OK && openRc != PtpCodec.RC_SESSION_ALREADY_OPEN) {
                throw PtpException("OpenSession failed: 0x%04x".format(openRc), openRc)
            }
            sessionOpen = true
            return deviceInfo
        } catch (e: Exception) {
            runCatching { cmd.close() }
            runCatching { evt.close() }
            cmdSocket = null
            evtSocket = null
            cmdIn = null
            cmdOut = null
            sessionOpen = false
            throw e
        }
    }

    fun getStorageInfos(): List<PtpStorageInfo> {
        val (rc, bytes) = commandNoData(PtpCodec.OP_GET_STORAGE_IDS)
        if (rc != PtpCodec.RC_OK) return emptyList()
        val ids = PtpCodec.parseStorageIds(bytes)
        return ids.mapNotNull { sid ->
            val (sRc, sBytes) = commandNoData(PtpCodec.OP_GET_STORAGE_INFO, intArrayOf(sid.toInt()))
            if (sRc == PtpCodec.RC_OK) PtpCodec.parseStorageInfo(sid, sBytes) else null
        }
    }

    fun listFiles(): Pair<List<PtpStorageInfo>, List<PtpObjectInfo>> {
        val storages = getStorageInfos()
        val files = ArrayList<PtpObjectInfo>()
        for (st in storages) {
            val (hRc, hBytes) = commandNoData(
                PtpCodec.OP_GET_OBJECT_HANDLES,
                intArrayOf(st.storageId.toInt(), 0, 0),
            )
            if (hRc != PtpCodec.RC_OK) continue
            val handles = PtpCodec.parseObjectHandles(hBytes)
            for (handle in handles) {
                val (iRc, iBytes) = commandNoData(PtpCodec.OP_GET_OBJECT_INFO, intArrayOf(handle.toInt()))
                if (iRc == PtpCodec.RC_OK) {
                    val info = PtpCodec.parseObjectInfo(handle, iBytes)
                    if (info != null && !info.isFolder) {
                        files += info
                    }
                }
            }
        }
        files.sortWith(compareByDescending<PtpObjectInfo> { it.captureDate }.thenByDescending { it.handle })
        return storages to files
    }

    fun getThumbnail(handle: Long): ByteArray? {
        val (rc, bytes) = commandNoData(PtpCodec.OP_GET_THUMB, intArrayOf(handle.toInt()))
        return if (rc == PtpCodec.RC_OK && bytes.isNotEmpty()) bytes else null
    }

    /**
     * Streams a camera object directly into [out] packet-by-packet without buffering the
     * whole file in RAM (supports multi-GB video files in single End_Data packets).
     */
    fun downloadObject(
        handle: Long,
        out: OutputStream,
        totalHint: Long = 0L,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Int {
        val cIn = cmdIn ?: throw PtpException("Not connected")
        val cOut = cmdOut ?: throw PtpException("Not connected")
        val tid = transactionId++

        val body = ByteBuffer.allocate(14)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1)
            .putShort(PtpCodec.OP_GET_OBJECT.toShort())
            .putInt(tid)
            .putInt(handle.toInt())
            .array()
        sendPacket(cOut, PKT_CMD_REQ, body)

        var expectedTotal = totalHint
        var written = 0L
        var lastReportMs = 0L
        val chunk = ByteArray(64 * 1024)

        while (true) {
            val hdr = readExact(cIn, 8)
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            val pktLen = bb.int.toLong() and 0xFFFFFFFFL
            val pt = bb.int
            val bodyLen = (pktLen - 8L).coerceAtLeast(0L)
            when (pt) {
                PKT_START_DATA -> {
                    val bd = readExact(cIn, bodyLen.toInt())
                    if (bd.size >= 12) {
                        val size = ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).getLong(4)
                        if (size > 0L) expectedTotal = size
                    }
                }
                PKT_DATA, PKT_END_DATA -> {
                    if (bodyLen >= 4L) {
                        readExact(cIn, 4) // skip transaction id
                        var remaining = bodyLen - 4L
                        while (remaining > 0L) {
                            val toRead = minOf(remaining, chunk.size.toLong()).toInt()
                            val n = cIn.read(chunk, 0, toRead)
                            if (n < 0) throw EOFException("PTP/IP connection closed during download")
                            out.write(chunk, 0, n)
                            remaining -= n
                            written += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 120L || remaining == 0L) {
                                lastReportMs = now
                                onProgress(written, expectedTotal)
                            }
                        }
                    }
                }
                PKT_CMD_RESP -> {
                    val bd = readExact(cIn, bodyLen.toInt())
                    out.flush()
                    return ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                }
                PKT_PROBE_REQ -> {
                    if (bodyLen > 0L) readExact(cIn, bodyLen.toInt())
                    sendPacket(cOut, PKT_PROBE_RESP, ByteArray(0))
                }
                else -> {
                    throw PtpException("Unexpected PTP/IP packet type $pt during GetObject")
                }
            }
        }
    }

    fun deleteObject(handle: Long): Int {
        val (rc, _) = commandNoData(PtpCodec.OP_DELETE_OBJECT, intArrayOf(handle.toInt()))
        return rc
    }

    fun getDevicePropDesc(code: Int): PtpPropDesc {
        val (rc, bytes) = commandNoData(PtpCodec.OP_GET_DEVICE_PROP_DESC, intArrayOf(code))
        if (rc != PtpCodec.RC_OK || bytes.size < 5) {
            return PtpPropDesc(
                code = code,
                dataType = PtpDataType.UNKNOWN,
                rawDataType = 0,
                writable = false,
                defaultValue = null,
                currentValue = null,
                form = PtpForm.None,
                responseCode = rc,
            )
        }
        return runCatching { PtpCodec.parsePropDesc(code, bytes) }.getOrElse {
            PtpPropDesc(
                code = code,
                dataType = PtpDataType.UNKNOWN,
                rawDataType = 0,
                writable = false,
                defaultValue = null,
                currentValue = null,
                form = PtpForm.None,
                responseCode = -1,
            )
        }
    }

    fun getDevicePropValue(code: Int, dataType: PtpDataType, rawDataType: Int): Pair<Int, PtpValue?> {
        val (rc, bytes) = commandNoData(PtpCodec.OP_GET_DEVICE_PROP_VALUE, intArrayOf(code))
        if (rc != PtpCodec.RC_OK || bytes.isEmpty()) return rc to null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val dtCode = if (dataType != PtpDataType.UNKNOWN) dataType.code else rawDataType
        return rc to PtpCodec.readValue(buf, dtCode)
    }

    fun setDevicePropValue(code: Int, dataType: PtpDataType, value: PtpValue): Int {
        val payload = PtpCodec.encodeValue(dataType, value)
        return commandWithDataOut(PtpCodec.OP_SET_DEVICE_PROP_VALUE, intArrayOf(code), payload)
    }

    /** Formats local device time as yyyyMMdd'T'HHmmss.0 matching GA420 0x5011. */
    fun formatCameraDate(date: Date = Date()): String =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'.0'", Locale.US).format(date)

    fun syncClock(date: Date = Date()): Pair<Int, String> {
        val formatted = formatCameraDate(date)
        val rc = setDevicePropValue(
            PropertyCatalog.PROP_CAMERA_DATE,
            PtpDataType.STRING,
            PtpValue.StrVal(formatted),
        )
        return rc to formatted
    }

    private fun commandNoData(opCode: Int, params: IntArray = IntArray(0)): Pair<Int, ByteArray> {
        val cIn = cmdIn ?: throw PtpException("Not connected")
        val cOut = cmdOut ?: throw PtpException("Not connected")
        val tid = transactionId++

        val body = ByteBuffer.allocate(10 + params.size * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1) // data_phase: none / data-in
            .putShort(opCode.toShort())
            .putInt(tid)
        for (p in params) body.putInt(p)
        sendPacket(cOut, PKT_CMD_REQ, body.array())

        val data = ByteArrayOutputStream()
        while (true) {
            val (pt, bd) = recvPacket(cIn)
            when (pt) {
                PKT_START_DATA -> Unit
                PKT_DATA, PKT_END_DATA -> {
                    if (bd.size > 4) data.write(bd, 4, bd.size - 4)
                }
                PKT_CMD_RESP -> {
                    val rc = ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                    return rc to data.toByteArray()
                }
                PKT_PROBE_REQ -> sendPacket(cOut, PKT_PROBE_RESP, ByteArray(0))
                else -> throw PtpException("Unexpected PTP/IP packet type $pt for op 0x%04x".format(opCode))
            }
        }
    }

    private fun commandWithDataOut(opCode: Int, params: IntArray, payload: ByteArray): Int {
        val cIn = cmdIn ?: throw PtpException("Not connected")
        val cOut = cmdOut ?: throw PtpException("Not connected")
        val tid = transactionId++

        val reqBody = ByteBuffer.allocate(10 + params.size * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(2) // data_phase: host-to-device
            .putShort(opCode.toShort())
            .putInt(tid)
        for (p in params) reqBody.putInt(p)
        sendPacket(cOut, PKT_CMD_REQ, reqBody.array())

        val startData = ByteBuffer.allocate(12)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(tid)
            .putLong(payload.size.toLong())
            .array()
        sendPacket(cOut, PKT_START_DATA, startData)

        val endData = ByteBuffer.allocate(4 + payload.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(tid)
            .put(payload)
            .array()
        sendPacket(cOut, PKT_END_DATA, endData)

        while (true) {
            val (pt, bd) = recvPacket(cIn)
            when (pt) {
                PKT_CMD_RESP -> {
                    return ByteBuffer.wrap(bd).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                }
                PKT_PROBE_REQ -> sendPacket(cOut, PKT_PROBE_RESP, ByteArray(0))
                else -> throw PtpException("Unexpected PTP/IP packet type $pt for write op 0x%04x".format(opCode))
            }
        }
    }

    private fun sendPacket(out: OutputStream, type: Int, body: ByteArray) {
        val frame = ByteBuffer.allocate(8 + body.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(8 + body.size)
            .putInt(type)
            .put(body)
            .array()
        out.write(frame)
        out.flush()
    }

    private fun recvPacket(input: InputStream): Pair<Int, ByteArray> {
        val hdr = readExact(input, 8)
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        val length = bb.int
        val type = bb.int
        if (length < 8 || length > MAX_PACKET_BYTES) {
            throw PtpException("Invalid PTP/IP packet length: $length (type=$type)")
        }
        val body = if (length > 8) readExact(input, length - 8) else ByteArray(0)
        return type to body
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read < 0) throw EOFException("PTP/IP connection closed by camera")
            offset += read
        }
        return buf
    }

    override fun close() {
        if (sessionOpen) {
            sessionOpen = false
            runCatching { commandNoData(PtpCodec.OP_CLOSE_SESSION) }
        }
        runCatching { cmdSocket?.close() }
        runCatching { evtSocket?.close() }
        cmdSocket = null
        evtSocket = null
        cmdIn = null
        cmdOut = null
    }

    companion object {
        private const val PKT_INIT_CMD_REQ = 1
        private const val PKT_INIT_CMD_ACK = 2
        private const val PKT_INIT_EVT_REQ = 3
        private const val PKT_INIT_EVT_ACK = 4
        private const val PKT_CMD_REQ = 6
        private const val PKT_CMD_RESP = 7
        private const val PKT_START_DATA = 9
        private const val PKT_DATA = 10
        private const val PKT_END_DATA = 12
        private const val PKT_PROBE_REQ = 13
        private const val PKT_PROBE_RESP = 14
        private const val MAX_PACKET_BYTES = 4 * 1024 * 1024
    }
}
