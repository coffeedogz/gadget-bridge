package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OnePlusPhotoFaceTest {
    @Test
    fun rgb565LowByteFirst() {
        // white, pure red, pure green, pure blue, transparent
        val px = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0x00FFFFFF)
        val out = OnePlusPhotoFace.rgb565(px)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x00, 0xF8.toByte(), 0xE0.toByte(), 0x07, 0x1F, 0x00, 0, 0), out)
    }

    @Test
    fun albumMessages() {
        // the watch's report, as captured: body {3 {1: 2, 3: "Album/"}} (empty album)
        val report = OnePlusWatchface.message(5, Proto.encode(3 to Proto.encode(1 to 2L, 3 to "Album/", 4 to "a".repeat(32))))
        assertEquals(2 to listOf("a".repeat(32)), OnePlusPhotoFace.parseAlbumEvent(OnePlusWatchface.parse(5, report).body))

        val all = OnePlusWatchface.parse(5, OnePlusPhotoFace.deleteAllMessage())
        val ev = Proto.decode(Proto.bytes(all.body, 3)!!)
        assertEquals(1L, Proto.long(ev, 1))
        assertEquals(1L, Proto.long(ev, 2))
        assertEquals("Album/", Proto.string(ev, 3))
        assertEquals(0, Proto.repeated(ev, 4).size)
    }

    @Test
    fun photoIdIsMd5Hex() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", OnePlusPhotoFace.photoId(ByteArray(0)))
    }
}
