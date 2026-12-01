package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static org.junit.Assert.*;
import org.junit.After;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;

public class M99ExtensionsWiringManagerTest {
    private static final String ADDRESS = "AA:BB:CC:DD:EE:FF";
    private final List<M99ExtensionsGattClient> created = new ArrayList<>();

    @After public void tearDown() {
        for (final M99ExtensionsGattClient c : created) c.disconnect();
        M99ExtensionsMusicInfoBridge.clearCachedState();
    }

    private static MusicSpec spec() {
        final MusicSpec s = new MusicSpec();
        s.setTrack("Title X");
        s.setArtist("Artist Y");
        return s;
    }

    private static MusicStateSpec state() {
        final MusicStateSpec s = new MusicStateSpec();
        s.setState((byte) MusicStateSpec.STATE_PLAYING);
        return s;
    }

    private static final class FakeTransport implements M99ExtensionsGattClient.Transport {
        final List<UUID> targets = new ArrayList<>();
        final List<byte[]> packets = new ArrayList<>();
        int opens;
        boolean openResult = true;
        boolean throwOnOpen;
        public boolean open() { opens++; if (throwOnOpen) throw new IllegalStateException("boom"); return openResult; }
        public void close() { }
        public int mtu() { return 23; }
        public void write(final UUID c, final byte[] p) { targets.add(c); packets.add(p); }
    }

    private static final class FakeFactory implements M99ExtensionsWiringManager.TransportFactory {
        final FakeTransport transport;
        int calls;
        FakeFactory(final FakeTransport t) { transport = t; }
        public M99ExtensionsGattClient.Transport create(final String address) { calls++; return transport; }
    }

    @Test public void musicStateReachesActiveClient() {
        final FakeTransport t = new FakeTransport();
        final FakeFactory f = new FakeFactory(t);
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(() -> ADDRESS, f);
        m.onMusicState(spec(), state());
        final M99ExtensionsGattClient c = M99ExtensionsGattClient.getActiveInstance();
        assertNotNull(c);
        created.add(c);
        assertEquals(1, t.opens);
        final M99ExtensionsReassembler reassembler = new M99ExtensionsReassembler(
                M99ExtensionsConstants.REASSEMBLY_TIMEOUT_MS);
        boolean found = false;
        for (int i = 0; i < t.targets.size() && !found; i++) {
            if (M99ExtensionsConstants.MEDIA_STATE_IN.equals(t.targets.get(i))) {
                final byte[] message = reassembler.accept(t.packets.get(i), 0L);
                if (message != null) {
                    final M99ExtensionsPayloads.MediaState decoded =
                            M99ExtensionsPayloads.decodeMediaState(message);
                    assertNotNull(decoded);
                    assertEquals((byte) 0, decoded.state);
                    assertEquals("Title X", decoded.title);
                    assertEquals("Artist Y", decoded.artist);
                    found = true;
                }
            }
        }
        assertTrue(found);
    }

    @Test public void noClientWithoutConnectedH20() {
        final FakeFactory f = new FakeFactory(new FakeTransport());
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(() -> null, f);
        m.onMusicState(spec(), state());
        assertEquals(0, f.calls);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
    }

    @Test public void noClientAtConstructionBootPath() {
        final FakeFactory f = new FakeFactory(new FakeTransport());
        new M99ExtensionsWiringManager(() -> ADDRESS, f);
        assertEquals(0, f.calls);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
    }

    @Test public void secondMusicStateReusesClient() {
        final FakeTransport t = new FakeTransport();
        final FakeFactory f = new FakeFactory(t);
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(() -> ADDRESS, f);
        m.onMusicState(spec(), state());
        final M99ExtensionsGattClient first = M99ExtensionsGattClient.getActiveInstance();
        created.add(first);
        m.onMusicState(spec(), state());
        assertSame(first, M99ExtensionsGattClient.getActiveInstance());
        assertEquals(1, f.calls);
        assertEquals(1, t.opens);
        final M99ExtensionsReassembler reassembler = new M99ExtensionsReassembler(
                M99ExtensionsConstants.REASSEMBLY_TIMEOUT_MS);
        int states = 0;
        for (int i = 0; i < t.targets.size(); i++) {
            if (M99ExtensionsConstants.MEDIA_STATE_IN.equals(t.targets.get(i))
                    && reassembler.accept(t.packets.get(i), 0L) != null) {
                states++;
            }
        }
        assertEquals(2, states);
    }

    @Test public void connectionFailureDoesNotThrow() {
        final FakeTransport t = new FakeTransport();
        t.throwOnOpen = true;
        final FakeFactory f = new FakeFactory(t);
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(() -> ADDRESS, f);
        m.onMusicState(spec(), state());
        assertEquals(1, f.calls);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
    }
}
