package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.UUID;

public class M99ExtensionsProductionTransportFactoryTest {
    private static final class FakeSource implements M99ExtensionsProductionTransportFactory.TransactionSource {
        int writeCalls; int openCalls; int mtuCalls; boolean linkActive = true; int mtu = 509;
        String address; String task; UUID uuid; byte[] packet;
        public void queueWrite(final String a, final String taskName, final UUID c, final byte[] p) {
            writeCalls++; address = a; task = taskName; uuid = c; packet = p;
        }
        public boolean isLinkActive(final String a) { openCalls++; return linkActive; }
        public int attMtu(final String a) { mtuCalls++; return mtu; }
    }

    @Test public void transportDelegatesToSource() {
        final FakeSource s = new FakeSource();
        final M99ExtensionsGattClient.Transport t =
                new M99ExtensionsProductionTransportFactory(s).create("AA:BB");
        assertTrue(t.open());
        assertEquals(509, t.mtu());
        final byte[] payload = new byte[] { 1, 2, 3 };
        t.write(M99ExtensionsConstants.MEDIA_STATE_IN, payload);
        assertEquals("AA:BB", s.address);
        assertEquals(M99ExtensionsProductionTransportFactory.TASK_NAME, s.task);
        assertEquals(M99ExtensionsConstants.MEDIA_STATE_IN, s.uuid);
        assertArrayEquals(payload, s.packet);
        final int before = s.writeCalls; t.close(); assertEquals(before, s.writeCalls);
        s.linkActive = false;
        assertFalse(t.open());
    }

    @Test public void createDoesNotTouchLink() {
        final FakeSource s = new FakeSource();
        new M99ExtensionsProductionTransportFactory(s).create("AA:BB");
        assertEquals(0, s.writeCalls);
        assertEquals(0, s.openCalls);
        assertEquals(0, s.mtuCalls);
    }

    @Test public void deviceSpecificSourceDelegatesWithoutDcsM99Methods() {
        final java.util.List<String> calls = new java.util.ArrayList<>();
        final HscH20M99TransactionSource.BleDeviceOps ops = new HscH20M99TransactionSource.BleDeviceOps() {
            @Override public void queueWrite(String taskName, UUID characteristic, byte[] packet) {
                calls.add("write:" + taskName + ":" + characteristic);
            }
            @Override public boolean isLinkActive() { calls.add("link"); return true; }
            @Override public int attMtu() { calls.add("mtu"); return 247; }
        };
        final M99ExtensionsProductionTransportFactory.TransactionSource source =
                new HscH20M99TransactionSource(addr -> "AA:BB".equals(addr) ? ops : null);
        final M99ExtensionsGattClient.Transport t =
                new M99ExtensionsProductionTransportFactory(source).create("AA:BB");
        assertTrue(t.open());
        assertEquals(247, t.mtu());
        t.write(M99ExtensionsConstants.MEDIA_STATE_IN, new byte[]{1});
        assertTrue(calls.contains("write:" + M99ExtensionsProductionTransportFactory.TASK_NAME
                + ":" + M99ExtensionsConstants.MEDIA_STATE_IN));
        assertTrue(calls.contains("link"));
        assertTrue(calls.contains("mtu"));

        final M99ExtensionsGattClient.Transport unknown =
                new M99ExtensionsProductionTransportFactory(source).create("00:00");
        assertFalse(unknown.open());
        assertEquals(M99ExtensionsConstants.DEFAULT_ATT_MTU, unknown.mtu());
        unknown.write(M99ExtensionsConstants.MEDIA_STATE_IN, new byte[]{2});
        assertEquals(3, calls.size());
    }
}
