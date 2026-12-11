/* Copyright (C) 2026 Fabian Pegel

   This file is part of Gadgetbridge.

   Gadgetbridge is free software: you can redistribute it and/or modify
   it under the terms of the GNU Affero General Public License as published
   by the Free Software Foundation, either version 3 of the License, or
   (at your option) any later version.

   Gadgetbridge is distributed in the hope that it will be useful,
   but WITHOUT ANY WARRANTY; without even the implied warranty of
   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
   GNU Affero General Public License for more details.

   You should have received a copy of the GNU Affero General Public License
   along with this program. If not, see <https://www.gnu.org/licenses/>. */

package nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.util.CheckSums;

/** A short opening-case sound, encoded as 16 kHz, mono, signed 16-bit PCM. */
public class Freebuds7Tone {
    public static final String INSTALL_OPTION = "huawei_freebuds7_tone";
    public static final String PREF_UPLOAD = "huawei_freebuds7_tone_upload";
    public static final String PREF_DEFAULT = "huawei_freebuds7_tone_default";
    public static final int MAX_FILE_SIZE = 128 * 1024;
    public static final int MAX_PCM_SIZE = 96000;

    private final byte[] pcm;

    private Freebuds7Tone(final byte[] pcm) {
        this.pcm = pcm;
    }

    public static Freebuds7Tone fromWave(final byte[] wave) throws IOException {
        if (wave.length < 44 || wave.length > MAX_FILE_SIZE
                || !hasId(wave, 0, "RIFF") || !hasId(wave, 8, "WAVE")
                || Integer.toUnsignedLong(littleEndian(wave, 4, 4).getInt()) != wave.length - 8L) {
            throw new IOException("Invalid RIFF/WAVE file");
        }
        boolean formatFound = false;
        byte[] pcm = null;
        int position = 12;
        while (position < wave.length) {
            if (wave.length - position < 8) {
                throw new IOException("Truncated WAVE chunk");
            }
            final long size = Integer.toUnsignedLong(littleEndian(wave, position + 4, 4).getInt());
            final long next = position + 8L + size + (size & 1);
            if (next > wave.length) {
                throw new IOException("Invalid WAVE chunk length");
            }
            final int content = position + 8;
            if (hasId(wave, position, "fmt ")) {
                if (formatFound || size < 16) {
                    throw new IOException("Invalid WAVE format chunk");
                }
                final ByteBuffer format = littleEndian(wave, content, 16);
                if (format.getShort() != 1 || format.getShort() != 1 || format.getInt() != 16000
                        || format.getInt() != 32000 || format.getShort() != 2 || format.getShort() != 16) {
                    throw new IOException("Expected 16 kHz mono PCM with 16-bit samples");
                }
                formatFound = true;
            } else if (hasId(wave, position, "data")) {
                if (pcm != null || size == 0 || size > MAX_PCM_SIZE || (size & 1) != 0) {
                    throw new IOException("Expected one audio chunk, at most three seconds long");
                }
                pcm = Arrays.copyOfRange(wave, content, content + (int) size);
            }
            position = (int) next;
        }
        if (!formatFound || pcm == null) {
            throw new IOException("Missing WAVE format or audio data");
        }
        return new Freebuds7Tone(pcm);
    }

    private static boolean hasId(final byte[] bytes, final int offset, final String id) {
        return new String(bytes, offset, 4, StandardCharsets.US_ASCII).equals(id);
    }

    private static ByteBuffer littleEndian(final byte[] bytes, final int offset, final int size) {
        return ByteBuffer.wrap(bytes, offset, size).order(ByteOrder.LITTLE_ENDIAN);
    }

    public int getTransferSize() {
        return pcm.length + 88;
    }

    public byte[] encode(final byte[] mcuType) {
        if (mcuType.length != 2) {
            throw new IllegalArgumentException("Expected a two-byte MCU type");
        }
        final byte[] name = Arrays.copyOf("Gadgetbridge".getBytes(StandardCharsets.UTF_8), 32);
        final ByteBuffer metadata = ByteBuffer.allocate(42).order(ByteOrder.LITTLE_ENDIAN);
        metadata.putShort((short) 0x3c6e).put(new byte[]{0, 16, 0, 1}).putInt(pcm.length / 16).put(name);
        final ByteBuffer content = ByteBuffer.allocate(pcm.length + 48).order(ByteOrder.LITTLE_ENDIAN);
        content.putShort((short) CheckSums.getCRC16(metadata.array(), 0));
        content.put(metadata.array(), 0, 10).putInt(16000).put(name).put(pcm);
        try {
            return ByteBuffer.allocate(getTransferSize()).putInt(content.capacity())
                    .put(MessageDigest.getInstance("SHA-256").digest(content.array()))
                    .put(content.array()).putShort((short) 0).put(mcuType).array();
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    public static byte[] readState(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        if (!Freebuds7Setting.CASE_OPEN_SOUND.matchesResponse(packet)
                || packet.getTlv().contains(0x7f) || !packet.getTlv().contains(2)
                || !packet.getTlv().contains(1) || packet.getTlv().getBytes(1).length != 1
                || packet.getTlv().getByte(1) != 16) {
            return null;
        }
        final byte[] state = packet.getTlv().getBytes(2);
        if (state.length != 12 || state[0] != 1 || (state[1] != 0 && state[1] != 1)
                || (state[2] & 0xff) > 15) {
            throw new IllegalArgumentException("Invalid opening-sound state");
        }
        return state.clone();
    }

    public static byte[] select(final byte[] original, final boolean useDefault) {
        if (original.length != 12) {
            throw new IllegalArgumentException("Invalid opening-sound state");
        }
        final byte[] selected = original.clone();
        Arrays.fill(selected, 3, 12, (byte) 0);
        if (!useDefault) {
            // Select the uploaded sound; preserve the opening switch and volume.
            selected[9] = 3;
            selected[10] = (byte) 0xe9;
            selected[11] = 1;
        }
        return selected;
    }

    public static HuaweiPacket dataPacket(final HuaweiPacket.ParamsProvider params, final byte[] file,
                                         final int offset, final int sequence, final int unitSize,
                                         final int requestedLength) {
        final long start = offset + (long) sequence * unitSize;
        if (offset < 0 || requestedLength <= 0 || unitSize <= 0 || sequence < 0 || sequence > 255
                || start >= file.length || start >= offset + (long) requestedLength) {
            throw new IllegalArgumentException("Invalid tone file range");
        }
        final int end = (int) Math.min(file.length, Math.min(start + unitSize, offset + (long) requestedLength));
        final byte[] payload = ByteBuffer.allocate(6 + end - (int) start)
                .put((byte) 0xff).putInt(offset).put((byte) sequence)
                .put(file, (int) start, end - (int) start).array();
        return Freebuds7Setting.packet(params, 9, 4, new HuaweiTLV() {
            @Override
            public byte[] serialize() {
                return payload;
            }
        });
    }
}
