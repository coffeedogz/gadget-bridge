/*  Copyright (C) 2026 Freeyourgadget

    This file is part of GadgetBridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20;

import org.junit.Assert;
import org.junit.Test;

/** Wire-level guard for the key=1/cmd=4 empty-payload steps request. */
public class HsportProtocolStepsRequestTest {
    @Test
    public void buildsExactVendorStepsRequestFrame() {
        final byte[] frame = HsportProtocol.buildFrame(
                new byte[0], HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_REQUEST_STEPS
        );
        Assert.assertArrayEquals(
                new byte[]{0x5b, 0x00, 0x00, 0x01, 0x04, 0x5d}, frame
        );
        // The six-byte request frame is deliberately not parseable by parseFrame(),
        // which rejects frames shorter than seven bytes; compare the wire bytes above.
        Assert.assertNull(HsportProtocol.parseFrame(frame));
    }
}
