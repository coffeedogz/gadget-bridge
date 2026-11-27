package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnePlusWatchfaceTest {
    @Test
    fun syncRequest() {
        val msg = OnePlusWatchface.parse(OnePlusWatchface.CMD_SYNC_REQUEST, OnePlusWatchface.syncRequest())
        assertEquals(OnePlusWatchface.CMD_SYNC_REQUEST, msg.command)
        assertEquals(32, msg.anchor.length)
        assertFalse(msg.isAck)
        val mode = Proto.decode(Proto.bytes(msg.body, 12)!!)
        assertEquals(1L, Proto.long(mode, 1))
        assertEquals(2L, Proto.long(mode, 2))
    }

    @Test
    fun ackKeepsAnchorAndCommand() {
        val anchor = "0123456789abcdef0123456789abcdef"
        val incoming = OnePlusWatchface.parse(3, OnePlusWatchface.message(3, ByteArray(0), anchor))
        val ack = OnePlusWatchface.parse(3, OnePlusWatchface.ack(incoming))
        assertEquals(anchor, ack.anchor)
        assertEquals(3, ack.command)
        assertTrue(ack.isAck)
        assertTrue(ack.body.isEmpty())
    }

    @Test
    fun faceList() {
        fun face(unique: String, nameEn: String, position: Long, current: Boolean) = Proto.encode(
            1 to unique, 2 to "1", 4 to nameEn, 9 to position, 16 to 2L, 18 to if (current) 1L else 0L,
        )
        val sync = Proto.encode(
            1 to "W301GB_00004", 2 to 10L, 3 to "W301GB_65534", 4 to "W301GB_65533",
            5 to face("W301GB_00007", "", 1, false),
            5 to face("W301GB_00004", "wf_name-Gradient", 0, true),
        )
        val body = OnePlusWatchface.message(OnePlusWatchface.CMD_SYNC, Proto.encode(5 to sync))
        val list = OnePlusWatchface.parseFaceList(OnePlusWatchface.parse(3, body).body)!!
        assertEquals("W301GB_00004", list.current)
        assertEquals(10, list.maxCount)
        assertEquals("W301GB_65534", list.album)
        assertEquals("W301GB_65533", list.outfit)
        assertEquals(listOf("Gradient", "W301GB_00007"), list.faces.map { it.name }) // sorted by position, key as fallback name
        assertTrue(list.faces[0].isCurrent)
        assertEquals(2, list.faces[0].style)
        assertNotEquals(list.faces[0].uuid, list.faces[1].uuid)
        assertEquals(OnePlusWatchface.uuidOf("W301GB_00004"), list.faces[0].uuid)
    }

    @Test
    fun setCurrent() {
        val msg = OnePlusWatchface.parse(OnePlusWatchface.CMD_BASE_EVENT, OnePlusWatchface.setCurrent("W301GB_00004", 3))
        assertEquals(OnePlusWatchface.CMD_BASE_EVENT, msg.command)
        val (type, faces) = OnePlusWatchface.parseBaseEvent(msg.body)!!
        assertEquals(0, type)
        assertEquals("W301GB_00004", faces.single().unique)
        assertEquals(3, faces.single().style)
        assertTrue(faces.single().isCurrent)
    }

    @Test
    fun installMessages() {
        val ask = OnePlusWatchface.parse(15, OnePlusWatchface.askStatus(23957, "d41d8cd98f00b204e9800998ecf8427e"))
        val status = Proto.decode(Proto.bytes(ask.body, 7)!!)
        assertEquals(23957L, Proto.long(status, 1))
        assertEquals(1L, Proto.long(status, 2))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", Proto.string(status, 3))

        val add = OnePlusWatchface.parseBaseEvent(OnePlusWatchface.parse(4, OnePlusWatchface.addFace("W301GB_00020")).body)!!
        assertEquals(OnePlusWatchface.EVENT_ADD, add.first)
        assertEquals("W301GB_00020", add.second.single().unique)
        assertTrue(add.second.single().isCurrent)

        val del = OnePlusWatchface.parseBaseEvent(OnePlusWatchface.parse(4, OnePlusWatchface.deleteFace("W301GB_00007")).body)!!
        assertEquals(OnePlusWatchface.EVENT_DELETE, del.first)
        assertFalse(del.second.single().isCurrent)

        val askReply = OnePlusWatchface.message(16, Proto.encode(8 to Proto.encode(1 to "abc", 2 to 3L)))
        assertEquals("abc" to OnePlusWatchface.ASK_NO_SPACE, OnePlusWatchface.parseAskStatusResult(OnePlusWatchface.parse(16, askReply).body))
        val result = OnePlusWatchface.message(17, Proto.encode(9 to Proto.encode(1 to "W301GB_00020", 2 to 3L)))
        assertEquals("W301GB_00020" to OnePlusWatchface.INSTALL_DONE, OnePlusWatchface.parseInstallResult(OnePlusWatchface.parse(17, result).body))
    }

    @Test
    fun fileUniqueIsMd5OfAssetUrl() {
        // the file id is stable per face key
        val expected = java.security.MessageDigest.getInstance("MD5")
            .digest("file:///android_asset/package/bins/W301GB_00001.bin".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, OnePlusWatchfaceCatalog.fileUnique("W301GB_00001"))
        assertEquals(32, expected.length)
    }

    @Test
    fun changeStyle() {
        val (type, faces) = OnePlusWatchface.parseBaseEvent(OnePlusWatchface.parse(4, OnePlusWatchface.changeStyle("W301GB_65534", 1)).body)!!
        assertEquals(OnePlusWatchface.EVENT_CHANGE_STYLE, type)
        assertEquals("W301GB_65534", faces.single().unique)
        assertEquals(1, faces.single().style)
        assertTrue(faces.single().isCurrent)
    }
}
