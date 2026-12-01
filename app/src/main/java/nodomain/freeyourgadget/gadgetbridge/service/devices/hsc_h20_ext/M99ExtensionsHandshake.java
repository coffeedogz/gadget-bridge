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

/**
 * [OSSERVAZIONE] Ruling del ledger sul formato CTRL: 4 byte tag=0x01, ctrl, valore LE a 16 bit.
 * [OSSERVAZIONE] HELLO porta la MTU ATT richiesta (512); ACK/RESET portano la useful (20..509).
 * [OSSERVAZIONE] RESET usa ctrl=0x03 e azzera le sequenze.
 */
public final class M99ExtensionsHandshake {
    public static final byte CTRL_HELLO = 0x01;
    public static final byte CTRL_ACK = 0x02;
    public static final byte CTRL_RESET = 0x03;
    private static final byte TAG = 0x01;
    private static final int PAYLOAD_SIZE = 4;

    private M99ExtensionsHandshake() {
    }

    /** [OSSERVAZIONE] Costruisce HELLO con la MTU ATT richiesta. */
    public static byte[] hello(final int mtu) {
        return M99ExtensionsPayloads.encodeCtrl(CTRL_HELLO, mtu);
    }

    /** [OSSERVAZIONE] Costruisce ACK con la dimensione utile negoziata. */
    public static byte[] ack(final int useful) {
        return M99ExtensionsPayloads.encodeCtrl(CTRL_ACK, useful);
    }

    /** [OSSERVAZIONE] Costruisce RESET con la dimensione utile corrente. */
    public static byte[] reset(final int useful) {
        return M99ExtensionsPayloads.encodeCtrl(CTRL_RESET, useful);
    }

    /**
     * [OSSERVAZIONE] Decodifica il payload CTRL senza cambiare il formato a 4 byte.
     * @return null se il payload non e' un messaggio CTRL valido.
     */
    public static Message parse(final byte[] payload) {
        if (payload == null || payload.length != PAYLOAD_SIZE || payload[0] != TAG) {
            return null;
        }
        final int mtu = (payload[2] & 0xff) | ((payload[3] & 0xff) << 8);
        return new Message(payload[1], mtu);
    }

    /** [OSSERVAZIONE] Messaggio CTRL decodificato. */
    public static final class Message {
        /** [OSSERVAZIONE] Tipo di controllo (HELLO/ACK/RESET). */
        public final byte ctrl;
        /** [OSSERVAZIONE] Valore a 16 bit: MTU ATT per HELLO, useful per ACK/RESET. */
        public final int mtu;

        /** [OSSERVAZIONE] Costruttore value-object dei campi decodificati. */
        Message(final byte ctrl, final int mtu) {
            this.ctrl = ctrl;
            this.mtu = mtu;
        }

        /** [OSSERVAZIONE] @return true se il messaggio e' HELLO. */
        public boolean isHello() {
            return ctrl == CTRL_HELLO;
        }

        /** [OSSERVAZIONE] @return true se il messaggio e' ACK. */
        public boolean isAck() {
            return ctrl == CTRL_ACK;
        }

        /** [OSSERVAZIONE] @return true se il messaggio e' RESET. */
        public boolean isReset() {
            return ctrl == CTRL_RESET;
        }
    }
}
