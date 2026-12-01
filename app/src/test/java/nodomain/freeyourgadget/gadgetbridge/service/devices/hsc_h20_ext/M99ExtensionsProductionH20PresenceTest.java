package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class M99ExtensionsProductionH20PresenceTest {
    private static final class Snap implements M99ExtensionsProductionH20Presence.DeviceSnapshot {
        final List<String> addresses = new ArrayList<>();
        final Set<String> h20 = new HashSet<>();
        public List<String> connectedAddresses() { return addresses; }
        public boolean isH20(final String a) { return h20.contains(a); }
    }

    @Test public void picksOnlyConnectedH20() {
        final Snap s = new Snap();
        s.addresses.add("11:11"); s.addresses.add("22:22"); s.addresses.add("33:33");
        s.h20.add("22:22"); s.h20.add("33:33");
        assertEquals("22:22", new M99ExtensionsProductionH20Presence(s).connectedH20Address());
    }

    @Test public void returnsNullWhenNoConnectedH20() {
        final Snap s = new Snap();
        s.addresses.add("11:11");
        assertNull(new M99ExtensionsProductionH20Presence(s).connectedH20Address());
        assertNull(new M99ExtensionsProductionH20Presence(new Snap()).connectedH20Address());
    }
}
