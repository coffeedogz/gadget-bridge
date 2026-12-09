/*  Copyright (C) 2026 Daniel Vergien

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
package nodomain.freeyourgadget.gadgetbridge.devices.oplayer;

import java.util.UUID;

public final class OPlayerConstants {
    private OPlayerConstants() {}

    /** Sent via onSendConfiguration() before the device is deleted in Gadgetbridge. */
    public static final String ACTION_UNBIND = "oplayer_unbind";

    private static UUID uuid16(final int short16) {
        return UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", short16));
    }

    // Vendor service (advertised as 16-bit alias 0xBAA0), carries the OPlayer protocol
    public static final UUID UUID_SERVICE_BAA0 = UUID.fromString("4cdabaa0-2cea-c0c1-b38d-a0481ae60a97");
    public static final UUID UUID_CHAR_BAA1_WRITE  = UUID.fromString("4cdabaa1-2cea-c0c1-b38d-a0481ae60a97"); // WRITE NO RESPONSE
    public static final UUID UUID_CHAR_BAA2_NOTIFY = UUID.fromString("4cdabaa2-2cea-c0c1-b38d-a0481ae60a97"); // NOTIFY, READ

    // Second vendor service, not used by the vendor app during normal operation (possibly OTA).
    // Do not write to it.
    public static final UUID UUID_SERVICE_FF00 = uuid16(0xFF00);
    public static final UUID UUID_CHAR_FF01 = uuid16(0xFF01); // NOTIFY, READ, WRITE, WRITE NO RESPONSE
    public static final UUID UUID_CHAR_FF02 = uuid16(0xFF02); // READ, WRITE
    public static final UUID UUID_CHAR_FF03 = uuid16(0xFF03); // READ, WRITE, WRITE NO RESPONSE (+CCCD)

    // WeChat sport profile (Tencent)
    public static final UUID UUID_SERVICE_FEE7 = uuid16(0xFEE7);
    public static final UUID UUID_CHAR_FEA1_PEDOMETER = uuid16(0xFEA1); // NOTIFY, READ: steps/distance/kcal
    public static final UUID UUID_CHAR_FEC9_MAC = uuid16(0xFEC9);       // READ: MAC address
}
