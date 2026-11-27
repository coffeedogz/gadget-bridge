package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.model.NavigationInfoSpec
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnePlusNavigationTest {
    @Test
    fun show() {
        val fields = Proto.decode(OnePlusNavigation.show("150 m", "Turn left onto Main St", NavigationInfoSpec.ACTION_TURN_LEFT, "Maps"))
        assertEquals("150 m", Proto.string(fields, 2))
        assertEquals("Turn left onto Main St", Proto.string(fields, 3))
        assertNull(Proto.long(fields, 5))
        assertEquals(OnePlusNavigation.PACKAGE, Proto.string(fields, 7))
        val navi = Proto.decode(Proto.bytes(fields, 8)!!)
        assertEquals(1L, Proto.long(navi, 1))
        assertEquals(8L, Proto.long(navi, 2))
        assertEquals("Maps", Proto.string(fields, 10))
    }

    @Test
    fun showWithoutDistanceOrArrow() {
        val fields = Proto.decode(OnePlusNavigation.show("", "Head north", 0, "Maps"))
        assertNull(Proto.string(fields, 2))
        assertEquals("Head north", Proto.string(fields, 3))
        assertArrayEquals(ByteArray(0), Proto.bytes(fields, 8))
    }

    @Test
    fun close() {
        val fields = Proto.decode(OnePlusNavigation.close())
        assertEquals(2L, Proto.long(fields, 5))
        assertEquals(OnePlusNavigation.PACKAGE, Proto.string(fields, 7))
    }

    @Test
    fun arrows() {
        assertEquals(9, OnePlusNavigation.arrowId(NavigationInfoSpec.ACTION_TURN_RIGHT))
        assertEquals(1, OnePlusNavigation.arrowId(NavigationInfoSpec.ACTION_FINISH))
        assertNull(OnePlusNavigation.arrowId(NavigationInfoSpec.ACTION_OFFROUTE))
    }
}
