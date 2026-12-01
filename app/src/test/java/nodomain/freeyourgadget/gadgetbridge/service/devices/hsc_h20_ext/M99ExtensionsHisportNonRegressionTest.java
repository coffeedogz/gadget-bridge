/*  Copyright (C) 2026 Freeyourgadget

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HsportProtocol;

/**
 * [OSSERVAZIONE] Guardie su codice invariato: verdi fin da subito, rosse solo se un opcode
 * o il framing Hisport cambia. I nomi delle costanti sono stati verificati nel sorgente.
 */
public class M99ExtensionsHisportNonRegressionTest {
    @Test
    public void hisportOpcodesUnchanged() {
        assertEquals(0x05, HsportProtocol.KEY_NOTIFICATION);
        assertEquals(0x70, HsportProtocol.CMD_NOTIFICATION);
        assertEquals(0x18, HsportProtocol.CMD_NOTICE_APP_LIST);
        assertEquals(0x20, HsportProtocol.CMD_NOTICE_SWITCH);
        assertEquals(0x04, HsportProtocol.CMD_REQUEST_STEPS);
        assertEquals(0x60, HsportProtocol.RX_HEART_RATE);
        assertEquals(0x61, HsportProtocol.RX_SPO2);
        assertEquals(0x62, HsportProtocol.RX_STEPS);
        assertEquals(0x69, HsportProtocol.RX_SYNC_REPLY);
    }

    @Test
    public void notificationFrameUnchanged() {
        final byte[] f = HsportProtocol.buildNotification("T", "com.x", "B");
        assertEquals(0x5b, f[0]);
        assertEquals(0x05, f[3]);
        assertEquals(0x70, f[4]);
        assertEquals(0x5d, f[f.length - 1]);
    }
}
