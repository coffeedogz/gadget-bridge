package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static org.junit.Assert.*;
import org.junit.After;
import org.junit.Test;
import java.util.UUID;

public class M99ExtensionsWiringTest {
    private static final class FakeTransport implements M99ExtensionsGattClient.Transport {
        public boolean open() { return true; }
        public void close() { }
        public int mtu() { return 23; }
        public void write(final UUID c, final byte[] p) { }
    }

    @After public void tearDown() {
        final M99ExtensionsGattClient c = M99ExtensionsGattClient.getActiveInstance();
        if (c != null) c.disconnect();
        M99ExtensionsWiring.clearForTest();
    }

    @Test public void installDoesNotCreateClient() {
        final int[] calls = { 0 };
        // [OSSERVAZIONE] Deviazione dal brief: H20Presence.connectedH20Address() e' no-arg (Task 1),
        // quindi lambda () -> "AA:BB" invece di a -> "AA:BB". TransportFactory.create(String) resta a ->.
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(
                () -> "AA:BB",
                a -> { calls[0]++; return new FakeTransport(); });
        M99ExtensionsWiring.install(m);
        assertSame(m, M99ExtensionsWiring.instance());
        assertEquals(0, calls[0]);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
    }
}
