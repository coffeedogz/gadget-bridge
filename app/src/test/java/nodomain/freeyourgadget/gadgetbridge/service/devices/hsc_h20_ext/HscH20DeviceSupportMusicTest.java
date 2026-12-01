package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import org.junit.After;
import org.junit.Test;

import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsGattClient;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsMusicInfoBridge;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsWiring;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsWiringManager;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20.HscH20DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static org.junit.Assert.*;

public class HscH20DeviceSupportMusicTest extends TestBase {
    private static final String ADDRESS = "AA:BB:CC:DD:EE:FF";

    @After
    public void tearDownMusic() {
        final M99ExtensionsGattClient c = M99ExtensionsGattClient.getActiveInstance();
        if (c != null) c.disconnect();
        M99ExtensionsMusicInfoBridge.clearCachedState();
        M99ExtensionsWiring.clearForTest();
    }

    private static final class FakeTransport implements M99ExtensionsGattClient.Transport {
        public boolean open() { return true; }
        public void close() { }
        public int mtu() { return 23; }
        public void write(final UUID c, final byte[] p) { }
    }

    @Test
    public void onSetMusicInfoDelegatesWhenWiringInstalled() {
        final int[] calls = {0};
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(
                () -> ADDRESS,
                a -> { calls[0]++; return new FakeTransport(); });
        M99ExtensionsWiring.install(m);

        final HscH20DeviceSupport support = new HscH20DeviceSupport();
        final MusicSpec spec = new MusicSpec();
        spec.setTrack("T");
        spec.setArtist("A");
        support.onSetMusicInfo(spec);

        assertEquals(1, calls[0]);
        assertNotNull(M99ExtensionsGattClient.getActiveInstance());
    }

    @Test
    public void onSetMusicStateDelegatesWhenWiringInstalled() {
        final int[] calls = {0};
        final M99ExtensionsWiringManager m = new M99ExtensionsWiringManager(
                () -> ADDRESS,
                a -> { calls[0]++; return new FakeTransport(); });
        M99ExtensionsWiring.install(m);

        final HscH20DeviceSupport support = new HscH20DeviceSupport();
        final MusicStateSpec state = new MusicStateSpec();
        state.setState((byte) MusicStateSpec.STATE_PLAYING);
        support.onSetMusicState(state);

        assertEquals(1, calls[0]);
    }

    @Test
    public void onSetMusicInfoNoCrashWhenNotInstalled() {
        M99ExtensionsWiring.clearForTest();
        final HscH20DeviceSupport support = new HscH20DeviceSupport();
        final MusicSpec spec = new MusicSpec();
        spec.setTrack("T");
        support.onSetMusicInfo(spec); // should not throw
    }
}