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

import java.util.HashMap;
import java.util.Map;

/**
 * [INFERENZA] Riassemblaggio dei frame con dedup su (type, seq, index) e timeout misurato
 * dal primo chunk accettato. Consegna il messaggio solo al chunk finale.
 */
public final class M99ExtensionsReassembler {
    private final int timeoutMs;
    private final Map<Integer, byte[]> chunks = new HashMap<>();

    private boolean active;
    private byte activeType;
    private int activeSeq;
    private int total;
    private long firstChunkMillis;

    /** [OSSERVAZIONE] Timeout in ms misurato dal primo chunk accettato. */
    public M99ExtensionsReassembler(final int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    /**
     * [OSSERVAZIONE] Accetta un chunk e gestisce dedup, timeout e cambi di stream.
     * @return il messaggio completo solo quando tutti i chunk sono arrivati, altrimenti null.
     */
    public byte[] accept(final byte[] packet, final long nowMillis) {
        final M99ExtensionsCodec.Frame frame = M99ExtensionsCodec.decode(packet);
        if (frame == null || frame.total <= 0 || frame.index < 0 || frame.index >= frame.total) {
            return null;
        }
        if (active) {
            // [OSSERVAZIONE] total diverso a pari (type, seq) => nuovo stream.
            final boolean differentMessage = frame.type != activeType
                    || frame.seq != activeSeq
                    || frame.total != total;
            final boolean expired = nowMillis - firstChunkMillis > timeoutMs;
            if (differentMessage || expired) {
                reset();
            }
        }
        if (!active) {
            active = true;
            activeType = frame.type;
            activeSeq = frame.seq;
            total = frame.total;
            firstChunkMillis = nowMillis;
        }
        if (chunks.containsKey(frame.index)) {
            return null;
        }
        chunks.put(frame.index, frame.payload);
        if (chunks.size() != total) {
            return null;
        }
        int length = 0;
        for (final byte[] chunk : chunks.values()) {
            length += chunk.length;
        }
        final byte[] message = new byte[length];
        int offset = 0;
        for (int index = 0; index < total; index++) {
            final byte[] chunk = chunks.get(index);
            if (chunk == null) {
                return null;
            }
            System.arraycopy(chunk, 0, message, offset, chunk.length);
            offset += chunk.length;
        }
        reset();
        return message;
    }

    /** [INFERENZA] Azzera sequenze e frammenti su CTRL/RESET. */
    public void reset() {
        chunks.clear();
        active = false;
        activeType = 0;
        activeSeq = 0;
        total = 0;
        firstChunkMillis = 0L;
    }
}
