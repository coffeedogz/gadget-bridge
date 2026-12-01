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

import java.util.UUID;

/**
 * [OSSERVAZIONE] Valori verbatim dal brief Task 5-9: canale GATT dedicato separato dal
 * link Hisport (0000fff2/ffe3/ffe4), condiviso con la nuova APK watch.
 */
public final class M99ExtensionsConstants {
    public static final UUID SERVICE_UUID = UUID.fromString("8c1f4a2e-6b7d-4c39-9a51-2f0e6d8b74a1");
    /** [OSSERVAZIONE] phone -> watch, WRITE. */
    public static final UUID NOTIF_IN = UUID.fromString("8c1f4a2e-6b7d-4c39-9a51-2f0e6d8b74a2");
    /** [OSSERVAZIONE] watch -> phone, NOTIFY. */
    public static final UUID MEDIA_CMD_OUT = UUID.fromString("8c1f4a2e-6b7d-4c39-9a51-2f0e6d8b74a3");
    /** [OSSERVAZIONE] phone -> watch, WRITE. */
    public static final UUID MEDIA_STATE_IN = UUID.fromString("8c1f4a2e-6b7d-4c39-9a51-2f0e6d8b74a4");
    /** [OSSERVAZIONE] WRITE + NOTIFY, handshake HELLO/ACK/RESET. */
    public static final UUID CTRL = UUID.fromString("8c1f4a2e-6b7d-4c39-9a51-2f0e6d8b74a5");

    /** [OSSERVAZIONE] Versione del framing dedicato. */
    public static final byte VER = 0x01;
    /** [OSSERVAZIONE] Tipo payload notifica icona. */
    public static final byte TYPE_ICON_NOTIFICATION = 0x01;
    /** [OSSERVAZIONE] Tipo payload stato media. */
    public static final byte TYPE_MEDIA_STATE = 0x02;
    /** [OSSERVAZIONE] Tipo payload comando media. */
    public static final byte TYPE_MEDIA_CMD = 0x03;
    /** [OSSERVAZIONE] Tipo payload controllo HELLO/ACK/RESET. */
    public static final byte TYPE_CTRL = 0x04;

    /** [OSSERVAZIONE] CRC-8 polinomio 0x07, init 0x00, nessun reflection/xorout. */
    public static final int CRC8_POLYNOMIAL = 0x07;
    /** [OSSERVAZIONE] Overhead del frame: 10 byte di header + 1 byte CRC. Valore invariato. */
    public static final int FRAME_OVERHEAD = 11;
    /** [OSSERVAZIONE] MTU ATT richiesta nel HELLO; non e' la dimensione utile. */
    public static final int MTU_MAX = 512;
    /** [OSSERVAZIONE] MTU ATT predefinita quando non e' stata negoziata. */
    public static final int DEFAULT_ATT_MTU = 23;
    /** [OSSERVAZIONE] Overhead ATT: useful = MTU ATT - 3. */
    public static final int ATT_HEADER = 3;
    /** [OSSERVAZIONE] Minima dimensione utile di scrittura ATT. */
    public static final int MIN_USEFUL = 20;
    /** [OSSERVAZIONE] Massima dimensione utile di scrittura ATT: 512 - 3 = 509. */
    public static final int MAX_USEFUL = MTU_MAX - ATT_HEADER;
    /** [OSSERVAZIONE] Alias legacy di MIN_USEFUL mantenuto per compatibilita' di lettura. */
    public static final int ATT_FALLBACK_PAYLOAD = MIN_USEFUL;
    /** [OSSERVAZIONE] Timeout di riassemblaggio in millisecondi. */
    public static final int REASSEMBLY_TIMEOUT_MS = 5000;

    /** [OSSERVAZIONE] Clamp della dimensione utile al range [MIN_USEFUL, MAX_USEFUL]. */
    public static int clampUseful(final int useful) {
        return Math.max(MIN_USEFUL, Math.min(useful, MAX_USEFUL));
    }

    /**
     * [OSSERVAZIONE] Converte la MTU ATT disponibile nella massima dimensione utile di scrittura.
     * [INFERENZA] 23 -> 20, 512 -> 509, fuori range -> clamp.
     */
    public static int usefulFrom(final int attMtu) {
        return clampUseful(Math.min(attMtu, MTU_MAX) - ATT_HEADER);
    }

    private M99ExtensionsConstants() {
    }
}
