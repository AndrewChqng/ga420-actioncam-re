package com.andrewchqng.actioncam.rtsp

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Base64
import android.view.Surface
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.SocketFactory

/**
 * Minimal RTSP-over-TCP + RTP H.264 (RFC 6184) decoder feeding Android MediaCodec directly.
 * Zero extra dependencies; supports custom SocketFactory for binding to no-internet Wi-Fi APs.
 */
class RtspH264Player(
    private val socketFactory: SocketFactory,
    private val url: String,
    private val surface: Surface,
    private val onStatus: (String) -> Unit,
) {
    private val running = AtomicBoolean(false)
    @Volatile private var socket: Socket? = null
    @Volatile private var worker: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread({ runLoop() }, "rtsp-h264").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        val s = socket
        socket = null
        Thread({
            runCatching { s?.close() }
        }, "rtsp-close").start()
        worker?.interrupt()
        worker = null
    }

    private fun runLoop() {
        var codec: MediaCodec? = null
        var rtspOut: OutputStream? = null
        var sessionId: String? = null
        var baseUrl = url

        try {
            val uri = parseRtspUri(url)
            onStatus("Connecting ${uri.host}:${uri.port}...")
            val s = socketFactory.createSocket()
            socket = s
            s.tcpNoDelay = true
            s.receiveBufferSize = 256 * 1024
            s.soTimeout = 5000
            s.connect(InetSocketAddress(uri.host, uri.port), 4000)

            val input = BufferedInputStream(s.getInputStream(), 65536)
            val output = s.getOutputStream()
            rtspOut = output

            var cseq = 1
            // DESCRIBE
            val describeResp = sendRtsp(
                input, output,
                "DESCRIBE $url RTSP/1.0\r\nCSeq: ${cseq++}\r\nAccept: application/sdp\r\nUser-Agent: ActionCamControl\r\n\r\n",
            )
            if (!describeResp.statusLine.contains("200")) {
                throw IOException("DESCRIBE failed: ${describeResp.statusLine}")
            }

            val sdp = describeResp.body
            baseUrl = describeResp.header("Content-Base")?.trimEnd('/') ?: url
            val control = parseVideoControl(sdp)
            val setupUrl = when {
                control.startsWith("rtsp://", ignoreCase = true) -> control
                control.isNotEmpty() -> "$baseUrl/$control"
                else -> baseUrl
            }
            val (sps, pps) = parseSpropParameterSets(sdp)
            val fps = parseFramerate(sdp)

            // SETUP (RTP interleaved over TCP)
            val setupResp = sendRtsp(
                input, output,
                "SETUP $setupUrl RTSP/1.0\r\nCSeq: ${cseq++}\r\nTransport: RTP/AVP/TCP;unicast;interleaved=0-1\r\nUser-Agent: ActionCamControl\r\n\r\n",
            )
            if (!setupResp.statusLine.contains("200")) {
                throw IOException("SETUP failed: ${setupResp.statusLine}")
            }
            sessionId = setupResp.header("Session")?.substringBefore(';')?.trim()
                ?: throw IOException("SETUP response missing Session header")

            // Configure MediaCodec hardware H.264 decoder
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 640, 360)
            if (sps != null) format.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(ANNEX_B + sps))
            if (pps != null) format.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(ANNEX_B + pps))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val mc = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec = mc
            mc.configure(format, surface, null, 0)
            mc.start()

            // PLAY
            val playResp = sendRtsp(
                input, output,
                "PLAY $baseUrl RTSP/1.0\r\nCSeq: ${cseq++}\r\nSession: $sessionId\r\nRange: npt=0.000-\r\nUser-Agent: ActionCamControl\r\n\r\n",
            )
            if (!playResp.statusLine.contains("200")) {
                throw IOException("PLAY failed: ${playResp.statusLine}")
            }

            onStatus("Streaming...")

            val fuBuffer = ByteArrayOutputStream(131072)
            var inFu = false
            val bufferInfo = MediaCodec.BufferInfo()
            val startNs = System.nanoTime()
            var renderedFrames = 0L
            var fpsWindowFrames = 0
            var fpsWindowStartMs = System.currentTimeMillis()
            var width = 640
            var height = 360
            var hasDecoderOutput = false
            var keepaliveMs = System.currentTimeMillis()

            while (running.get()) {
                val b = input.read()
                if (b < 0) throw EOFException("Stream closed by camera")

                if (b != '$'.code) {
                    // Drain stray RTSP line/response cleanly
                    drainRtspLine(input)
                    continue
                }

                val channel = input.read()
                val lenHi = input.read()
                val lenLo = input.read()
                if (channel < 0 || lenHi < 0 || lenLo < 0) throw EOFException("Truncated interleaved header")
                val pktLen = (lenHi shl 8) or lenLo
                val payload = readExact(input, pktLen)

                if (channel == 0 && payload.size >= 13) {
                    val nalOffset = rtpPayloadOffset(payload)
                    if (nalOffset < payload.size) {
                        val nalHeader = payload[nalOffset].toInt() and 0xFF
                        val nalType = nalHeader and 0x1F
                        when (nalType) {
                            in 1..23 -> {
                                val nal = payload.copyOfRange(nalOffset, payload.size)
                                val ptsUs = (System.nanoTime() - startNs) / 1000L
                                queueNal(mc, ANNEX_B + nal, ptsUs)
                            }
                            24 -> { // STAP-A
                                var off = nalOffset + 1
                                while (off + 2 <= payload.size) {
                                    val nlen = ((payload[off].toInt() and 0xFF) shl 8) or (payload[off + 1].toInt() and 0xFF)
                                    off += 2
                                    if (nlen <= 0 || off + nlen > payload.size) break
                                    val nal = payload.copyOfRange(off, off + nlen)
                                    val ptsUs = (System.nanoTime() - startNs) / 1000L
                                    queueNal(mc, ANNEX_B + nal, ptsUs)
                                    off += nlen
                                }
                            }
                            28 -> { // FU-A
                                if (nalOffset + 2 <= payload.size) {
                                    val fuHeader = payload[nalOffset + 1].toInt() and 0xFF
                                    val isStart = (fuHeader and 0x80) != 0
                                    val isEnd = (fuHeader and 0x40) != 0
                                    val fuType = fuHeader and 0x1F
                                    if (isStart) {
                                        fuBuffer.reset()
                                        fuBuffer.write(ANNEX_B)
                                        val reconstructedHdr = (nalHeader and 0xE0) or fuType
                                        fuBuffer.write(reconstructedHdr)
                                        inFu = true
                                    }
                                    if (inFu) {
                                        fuBuffer.write(payload, nalOffset + 2, payload.size - (nalOffset + 2))
                                        if (isEnd) {
                                            inFu = false
                                            val ptsUs = (System.nanoTime() - startNs) / 1000L
                                            queueNal(mc, fuBuffer.toByteArray(), ptsUs)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Drain decoded frames immediately for lowest latency
                while (true) {
                    val outIdx = mc.dequeueOutputBuffer(bufferInfo, 0)
                    when {
                        outIdx >= 0 -> {
                            mc.releaseOutputBuffer(outIdx, true)
                            renderedFrames++
                            fpsWindowFrames++
                            hasDecoderOutput = true
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val ofmt = mc.outputFormat
                            width = ofmt.getInteger(MediaFormat.KEY_WIDTH)
                            height = ofmt.getInteger(MediaFormat.KEY_HEIGHT)
                        }
                        else -> break
                    }
                }

                val now = System.currentTimeMillis()
                if (now - fpsWindowStartMs >= 1000L) {
                    val measuredFps = (fpsWindowFrames * 1000.0 / (now - fpsWindowStartMs)).toInt()
                    fpsWindowFrames = 0
                    fpsWindowStartMs = now
                    if (hasDecoderOutput) {
                        onStatus("Live • ${width}x${height} • ${measuredFps} fps (target ${fps.toInt()})")
                    }
                }
                if (now - keepaliveMs >= 20_000L && sessionId != null) {
                    keepaliveMs = now
                    runCatching {
                        output.write(
                            "GET_PARAMETER $baseUrl RTSP/1.0\r\nCSeq: ${cseq++}\r\nSession: $sessionId\r\n\r\n".toByteArray(),
                        )
                        output.flush()
                    }
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                onStatus("Preview error: ${e.message ?: e.javaClass.simpleName}")
            }
        } finally {
            running.set(false)
            if (rtspOut != null && sessionId != null) {
                runCatching {
                    rtspOut.write("TEARDOWN $baseUrl RTSP/1.0\r\nCSeq: 999\r\nSession: $sessionId\r\n\r\n".toByteArray())
                    rtspOut.flush()
                }
            }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { socket?.close() }
            socket = null
        }
    }

    private fun queueNal(codec: MediaCodec, data: ByteArray, ptsUs: Long) {
        if (!surface.isValid) return
        val inIdx = codec.dequeueInputBuffer(5000)
        if (inIdx < 0) return
        val buf = codec.getInputBuffer(inIdx) ?: return
        buf.clear()
        val len = data.size.coerceAtMost(buf.remaining())
        buf.put(data, 0, len)
        codec.queueInputBuffer(inIdx, 0, len, ptsUs, 0)
    }

    private fun rtpPayloadOffset(rtp: ByteArray): Int {
        val cc = rtp[0].toInt() and 0x0F
        val hasExt = (rtp[0].toInt() and 0x10) != 0
        var off = 12 + cc * 4
        if (hasExt && off + 4 <= rtp.size) {
            val extWords = ((rtp[off + 2].toInt() and 0xFF) shl 8) or (rtp[off + 3].toInt() and 0xFF)
            off += 4 + extWords * 4
        }
        return off
    }

    private data class RtspUri(val host: String, val port: Int)
    private data class RtspResponse(val statusLine: String, val headers: Map<String, String>, val body: String) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun parseRtspUri(url: String): RtspUri {
        val withoutScheme = url.removePrefix("rtsp://")
        val hostPort = withoutScheme.substringBefore('/')
        val host = hostPort.substringBefore(':')
        val port = hostPort.substringAfter(':', "554").toIntOrNull() ?: 554
        return RtspUri(host, port)
    }

    private fun sendRtsp(input: InputStream, output: OutputStream, request: String): RtspResponse {
        output.write(request.toByteArray(Charsets.US_ASCII))
        output.flush()
        val headerBuf = ByteArrayOutputStream()
        var matched = 0
        while (matched < 4) {
            val b = input.read()
            if (b < 0) throw EOFException("RTSP connection closed")
            headerBuf.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
        }
        val lines = headerBuf.toString("UTF-8").split("\r\n").filter { it.isNotEmpty() }
        val statusLine = lines.firstOrNull() ?: ""
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        val contentLength = headers.entries
            .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
            ?.value?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) String(readExact(input, contentLength), Charsets.UTF_8) else ""
        return RtspResponse(statusLine, headers, body)
    }

    private fun drainRtspLine(input: InputStream) {
        var prev = -1
        while (running.get()) {
            val c = input.read()
            if (c < 0) throw EOFException("Stream closed")
            if (prev == '\r'.code && c == '\n'.code) return
            prev = c
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = input.read(buf, off, count - off)
            if (r < 0) throw EOFException("Stream closed")
            off += r
        }
        return buf
    }

    private fun parseVideoControl(sdp: String): String {
        var inVideo = false
        for (raw in sdp.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("m=video")) inVideo = true
            else if (line.startsWith("m=")) inVideo = false
            else if (inVideo && line.startsWith("a=control:")) {
                val ctrl = line.removePrefix("a=control:").trim()
                if (ctrl != "*") return ctrl
            }
        }
        return ""
    }

    private fun parseSpropParameterSets(sdp: String): Pair<ByteArray?, ByteArray?> {
        val regex = Regex("sprop-parameter-sets=([^;\\r\\n]+)")
        val match = regex.find(sdp) ?: return null to null
        val parts = match.groupValues[1].split(',')
        val sps = parts.getOrNull(0)?.let { runCatching { Base64.decode(it.trim(), Base64.DEFAULT) }.getOrNull() }
        val pps = parts.getOrNull(1)?.let { runCatching { Base64.decode(it.trim(), Base64.DEFAULT) }.getOrNull() }
        return sps to pps
    }

    private fun parseFramerate(sdp: String): Float {
        val match = Regex("a=framerate:([0-9.]+)").find(sdp) ?: return 30f
        return match.groupValues[1].toFloatOrNull() ?: 30f
    }

    companion object {
        private val ANNEX_B = byteArrayOf(0, 0, 0, 1)
    }
}
