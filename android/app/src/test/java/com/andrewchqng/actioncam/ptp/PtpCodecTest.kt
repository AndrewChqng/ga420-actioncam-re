package com.andrewchqng.actioncam.ptp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PtpCodecTest {

    @Test
    fun roundTripString() {
        val raw = PtpCodec.writeString("20261225T203326.0")
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("20261225T203326.0", PtpCodec.readString(buf))
    }

    @Test
    fun parseScreenSaverEnumPropDesc() {
        // 0xd720, UINT32 (0x0006), RW (1), default=0, cur=60, enum=[0,60,180,300]
        val buf = ByteBuffer.allocate(5 + 4 + 4 + 1 + 2 + 16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0xD720.toShort())
        buf.putShort(0x0006.toShort())
        buf.put(1.toByte())
        buf.putInt(0)
        buf.putInt(60)
        buf.put(2.toByte())
        buf.putShort(4.toShort())
        buf.putInt(0)
        buf.putInt(60)
        buf.putInt(180)
        buf.putInt(300)

        val desc = PtpCodec.parsePropDesc(0xD720, buf.array())
        assertEquals(0xD720, desc.code)
        assertEquals(PtpDataType.UINT32, desc.dataType)
        assertTrue(desc.writable)
        assertEquals(PtpValue.IntVal(60L), desc.currentValue)
        val form = desc.form as PtpForm.Enum
        assertEquals(4, form.values.size)
        assertEquals("1 min (60 s)", PropertyCatalog.formatValue(0xD720, desc.currentValue))
    }

    @Test
    fun formatsVendorSignBitEv() {
        assertEquals("-2 EV (0x80000002)", PropertyCatalog.formatValue(0xD723, PtpValue.IntVal(0x80000002L)))
        assertEquals("+2 EV (2)", PropertyCatalog.formatValue(0xD723, PtpValue.IntVal(2L)))
    }

    @Test
    fun encodesUnsignedUint32() {
        val bytes = PtpCodec.encodeValue(PtpDataType.UINT32, PtpValue.IntVal(0x80000002L))
        val value = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        assertEquals(0x80000002L, value)
    }

    @Test
    fun firmwarePathIsLockedForSafety() {
        assertTrue(PropertyCatalog.isSafetyLocked(0xD83E))
        assertTrue(PropertyCatalog.isSafetyLocked(0xD801))
    }

    @Test
    fun parsesObjectInfo() {
        val fname = PtpCodec.writeString("FILE0001.MP4")
        val cdate = PtpCodec.writeString("20261225T214500")
        val buf = ByteBuffer.allocate(52 + fname.size + cdate.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x00010001) // storageId
        buf.putShort(0xB982.toShort()) // MP4
        buf.putShort(0) // protection
        buf.putInt(12_345_678) // size
        buf.putShort(0x3801.toShort()) // thumb fmt JPEG
        buf.putInt(4096) // thumb size
        buf.putInt(160) // thumb w
        buf.putInt(120) // thumb h
        buf.putInt(1920) // img w
        buf.putInt(1080) // img h
        buf.putInt(0) // bit depth
        buf.putInt(0) // parent
        buf.putShort(0) // assoc type
        buf.putInt(0) // assoc desc
        buf.putInt(1) // seq
        buf.put(fname)
        buf.put(cdate)

        val info = PtpCodec.parseObjectInfo(0x10L, buf.array())!!
        assertEquals("FILE0001.MP4", info.filename)
        assertEquals(12_345_678L, info.sizeBytes)
        assertTrue(info.isVideo)
        assertEquals("video/mp4", info.mimeType)
        assertEquals(1920L, info.imagePixWidth)
        assertEquals(1080L, info.imagePixHeight)
    }
}
