package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl.Event
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnePlusMusicTest {
    @Test
    fun controls() {
        // type 0 is left out of the body (proto3 default)
        assertEquals(Event.PLAYPAUSE, OnePlusMusic.controlEvent(OnePlusMusic.CMD_CONTROL, ByteArray(0)))
        assertEquals(Event.PREVIOUS, OnePlusMusic.controlEvent(OnePlusMusic.CMD_CONTROL, Proto.encode(1 to 1L)))
        assertEquals(Event.NEXT, OnePlusMusic.controlEvent(OnePlusMusic.CMD_CONTROL, Proto.encode(1 to 2L)))
        assertNull(OnePlusMusic.controlEvent(OnePlusMusic.CMD_CONTROL, Proto.encode(1 to 9L)))
        assertEquals(Event.VOLUMEDOWN, OnePlusMusic.controlEvent(OnePlusMusic.CMD_VOLUME_STEP, ByteArray(0)))
        assertEquals(Event.VOLUMEUP, OnePlusMusic.controlEvent(OnePlusMusic.CMD_VOLUME_STEP, Proto.encode(1 to 1L)))
    }

    @Test
    fun volume() {
        assertEquals(7 to 15, OnePlusMusic.volume(Proto.encode(1 to 7L, 2 to 15L)))
        assertEquals(0 to null, OnePlusMusic.volume(ByteArray(0)))
    }

    @Test
    fun totalInfoLayout() {
        // Same nesting as the captured 8.3: {1 track, 2 state {1 stopped}, 3 volume {14, 25}}
        val music = MusicSpec(artist = "Vanoss Lokos", track = "MAD TV")
        val fields = Proto.decode(OnePlusMusic.totalInfo(music, playing = false, volume = 14, maxVolume = 25))
        val playInfo = Proto.decode(Proto.bytes(fields, 1)!!)
        assertEquals("MAD TV", Proto.string(playInfo, 1))
        assertEquals("Vanoss Lokos", Proto.string(playInfo, 2))
        assertNull(Proto.string(playInfo, 3))
        assertEquals(1L, Proto.long(playInfo, 10))
        assertEquals(1L, Proto.long(Proto.decode(Proto.bytes(fields, 2)!!), 1))
        assertArrayEquals(hex("080e1019"), Proto.bytes(fields, 3))

        // playing is state 0, which proto3 leaves out: an empty PlayState
        val playing = Proto.decode(OnePlusMusic.totalInfo(music, playing = true, volume = 14, maxVolume = 25))
        assertArrayEquals(ByteArray(0), Proto.bytes(playing, 2))
    }

    @Test
    fun infoReply() {
        val info = hex("1a04080e1019")
        assertArrayEquals(hex("12061a04080e10191801"), OnePlusMusic.infoReply(false, info))
        assertArrayEquals(hex("080112061a04080e10191801"), OnePlusMusic.infoReply(true, info))
    }

    @Test
    fun empty() {
        assertTrue(OnePlusMusic.isEmpty(null))
        assertTrue(OnePlusMusic.isEmpty(MusicSpec()))
        assertFalse(OnePlusMusic.isEmpty(MusicSpec(track = "x")))
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
