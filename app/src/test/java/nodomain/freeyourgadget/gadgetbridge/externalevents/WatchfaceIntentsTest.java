package nodomain.freeyourgadget.gadgetbridge.externalevents;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceApp;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class WatchfaceIntentsTest extends TestBase {
    private static final String DEVICE = "AA:BB:CC:DD:EE:01";

    @Before
    public void reset() {
        WatchfaceIntents.clear();
    }

    private static GBDeviceApp face(final int id, final String name, final String version) {
        return new GBDeviceApp(WatchfaceIntents.uuidOf(id), name, "", version, GBDeviceApp.Type.WATCHFACE);
    }

    @Test
    public void stateExtrasFollowBandOrderAndParallelArrays() {
        final List<GBDeviceApp> faces = List.of(face(0x2CF1, "Big digits", ""), face(0x00ABCDEF, "", ""),
                face(0xF0000001, "", ""));
        final List<GBDeviceApp> apps = List.of(face(0x00ABCDEF, "", "1.2.3"), face(0x7777, "", "9"));
        final Intent intent = WatchfaceIntents.state(DEVICE, "com.example.app", faces, 0x2CF1, apps);
        assertEquals(WatchfaceIntents.ACTION_WATCHFACES, intent.getAction());
        assertEquals("com.example.app", intent.getPackage());
        assertEquals(DEVICE, intent.getStringExtra("device"));
        assertArrayEquals(new int[]{0x2CF1, 0x00ABCDEF, 0xF0000001}, intent.getIntArrayExtra("ids"));
        assertEquals(0x2CF1, intent.getIntExtra("current", -2));
        assertArrayEquals(new String[]{"", "1.2.3", ""}, intent.getStringArrayExtra("versions"));
        assertArrayEquals(new String[]{"Big digits", "", ""}, intent.getStringArrayExtra("names"));
    }

    @Test
    public void unknownCurrentIsMinusOneAndEmptyListsAreEmpty() {
        final Intent intent = WatchfaceIntents.state(DEVICE, "com.example.app", List.of(), -1, List.of());
        assertEquals(-1, intent.getIntExtra("current", -2));
        assertEquals(0, intent.getIntArrayExtra("ids").length);
    }

    @Test
    public void onlyBoundCompanionPackagesAreInterested() {
        assertTrue(WatchfaceIntents.packagesFor(DEVICE).isEmpty());
        assertFalse(WatchfaceIntents.bind(DEVICE, "not a package"));
        assertFalse(WatchfaceIntents.bind(null, "com.example.app"));
        assertTrue(WatchfaceIntents.bind(DEVICE, "com.example.app"));
        assertTrue(WatchfaceIntents.bind(DEVICE, "com.example.other"));
        assertEquals(2, WatchfaceIntents.packagesFor(DEVICE).size());
        assertTrue(WatchfaceIntents.packagesFor("AA:BB:CC:DD:EE:02").isEmpty());
    }

    @Test
    public void idRoundTripsThroughUuid() {
        assertEquals(0xF0000001, WatchfaceIntents.idOf(WatchfaceIntents.uuidOf(0xF0000001)));
        assertEquals(0x2CF8, WatchfaceIntents.idOf(WatchfaceIntents.uuidOf(0x2CF8)));
    }
}
