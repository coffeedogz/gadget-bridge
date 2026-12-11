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

import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.util.CheckSums;

import static org.junit.Assert.*;

public class Freebuds7ToneTest {
    private static byte[] wave(final int sampleBytes) {
        return ByteBuffer.allocate(sampleBytes + 44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(sampleBytes + 36)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000)
                .putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(sampleBytes)
                .put(new byte[sampleBytes]).array();
    }

    @Test
    public void encodesTheVerifiedSilentFileFormat() throws Exception {
        final Freebuds7Tone tone = Freebuds7Tone.fromWave(wave(32000));
        final byte[] file = tone.encode(new byte[]{0x11, 0x12});
        assertEquals(32088, tone.getTransferSize());
        assertEquals(32048, ByteBuffer.wrap(file).getInt());
        final byte[] content = Arrays.copyOfRange(file, 36, file.length - 4);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(content), Arrays.copyOfRange(file, 4, 36));
        assertArrayEquals(new byte[]{0, 0, 0x11, 0x12}, Arrays.copyOfRange(file, file.length - 4, file.length));
        assertArrayEquals(new byte[]{0x6e, 0x3c, 0, 16, 0, 1, (byte) 0xd0, 7, 0, 0, (byte) 0x80, 0x3e, 0, 0},
                Arrays.copyOfRange(content, 2, 16));
        final byte[] crcInput = ByteBuffer.allocate(42).put(content, 2, 10).put(content, 16, 32).array();
        assertEquals(CheckSums.getCRC16(crcInput, 0), ByteBuffer.wrap(content).order(ByteOrder.LITTLE_ENDIAN).getShort() & 0xffff);
    }

    @Test
    public void rejectsUnsupportedAudioFormats() {
        for (final int offset : new int[]{20, 22, 24, 28, 32, 34}) {
            final byte[] file = wave(32000);
            file[offset] ^= 2;
            assertThrows(IOException.class, () -> Freebuds7Tone.fromWave(file));
        }
        assertThrows(IOException.class, () -> Freebuds7Tone.fromWave(wave(0)));
        assertThrows(IOException.class, () -> Freebuds7Tone.fromWave(wave(96002)));
    }

    @Test
    public void rejectsTruncatedAndOverflowingChunks() {
        final byte[] valid = wave(32000);
        assertThrows(IOException.class, () -> Freebuds7Tone.fromWave(Arrays.copyOf(valid, valid.length - 1)));
        for (final int size : new int[]{-1, Integer.MAX_VALUE, 32001, 40000}) {
            final byte[] file = valid.clone();
            ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN).putInt(40, size);
            assertThrows(IOException.class, () -> Freebuds7Tone.fromWave(file));
        }
    }

    @Test
    public void acceptsPaddedMetadataBeforeAudio() throws Exception {
        final byte[] valid = wave(32000);
        final ByteBuffer extended = ByteBuffer.allocate(valid.length + 10).order(ByteOrder.LITTLE_ENDIAN);
        extended.put(valid, 0, 36).put("JUNK".getBytes(StandardCharsets.US_ASCII)).putInt(1)
                .put((byte) 42).put((byte) 0).put(valid, 36, valid.length - 36);
        extended.putInt(4, extended.capacity() - 8);
        assertArrayEquals(Freebuds7Tone.fromWave(valid).encode(new byte[]{0x11, 0x12}),
                Freebuds7Tone.fromWave(extended.array()).encode(new byte[]{0x11, 0x12}));
    }

    @Test
    public void preservesSoundSwitchAndVolumeWhenSelectingAMelody() {
        final byte[] original = {1, 0, 13, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        final byte[] selected = Freebuds7Tone.select(original, false);
        assertArrayEquals(new byte[]{1, 0, 13, 0, 0, 0, 0, 0, 0, 3, (byte) 0xe9, 1}, selected);
        assertArrayEquals(original, Freebuds7Tone.select(selected, true));
        assertEquals(0, original[11]);
    }

    @Test
    public void usesTheChunkBaseOffsetForEachSequence() throws Exception {
        final byte[] file = new byte[32088];
        Arrays.fill(file, (byte) 0x42);
        final HuaweiPacket.ParamsProvider params = new HuaweiPacket.ParamsProvider();
        final byte[] first = Freebuds7Tone.dataPacket(params, file, 30720, 0, 960, 1368).serialize().get(0);
        final byte[] last = Freebuds7Tone.dataPacket(params, file, 30720, 1, 960, 1368).serialize().get(0);
        assertEquals(974, first.length);
        assertEquals(422, last.length);
        assertArrayEquals(new byte[]{9, 4, (byte) 0xff, 0, 0, 0x78, 0, 1}, Arrays.copyOfRange(last, 4, 12));
        assertEquals(0, CheckSums.getCRC16(last, 0));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Tone.dataPacket(params, file, 30720, 2, 960, 1368));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Tone.dataPacket(params, file, Integer.MAX_VALUE, 0, 960, 1368));
    }

    @Test
    public void rejectsAcknowledgementsAndUnrelatedFeatureStates() throws Exception {
        final HuaweiPacket.ParamsProvider params = new HuaweiPacket.ParamsProvider();
        assertNull(Freebuds7Tone.readState(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 16).put(0x7f, 100000))));
        assertNull(Freebuds7Tone.readState(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 2).put(2, (byte) 1))));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Tone.readState(
                Freebuds7Setting.packet(params, 0x2b, 0xb4, new HuaweiTLV().put(1, (byte) 16).put(2, new byte[11]))));
    }
}
