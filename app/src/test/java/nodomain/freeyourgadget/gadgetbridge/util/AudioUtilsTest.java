/*  Copyright (C) 2026 rejunte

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
package nodomain.freeyourgadget.gadgetbridge.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class AudioUtilsTest {
    // First audio packet of a real Mi Watch Color Sport Alexa capture (2026-12-05):
    // 80 bytes, Opus TOC 0xB8, 16 kHz mono, 20 ms frame
    private static final String OPUS_PACKET =
            "b87f8e254955e597513f575819d5c50bb2f2ac62967e5ba8718e644a8a1c3164a9b737aa697019f9925ee"
            + "29eafdced699ba129e4098d9715b8efe4c7b000745309ec24342be743ed2f0f9c7c7e9e3068";

    // Ground-truth PCM of the packet above, decoded offline (libopus) from the capture:
    // 320 samples, 16 kHz mono, 16-bit little-endian. Concentus may differ by 1 LSB
    // due to per-implementation rounding, so comparisons use a small tolerance.
    private static final String EXPECTED_PCM =
            "000000000000feff0000fbfffdfffbfffcfff0fff6ffecff0100fcff0900fcffffffedfffffff4ff0300f8ff"
            + "050000001b0009000b00f5fff1fff8ff29002e005a002500410042005400360087007d0095069d068c069206ab"
            + "06ab068a06b106b506ae06bd067c06ad067c069e066a066c06520658064c06510644064e063706480631064d0640"
            + "06590651065a0661066d0677067f06830692069b06a606b206c506d706e806f80605070e0716071e0728073007380741"
            + "0749074f075207540752074e07480741073a0732072a0722071a0712070b070407ff06fb06f906fa06fc060007030707"
            + "0709070b070d071007170721072a0731073607390739073807350731072b0724071c0715070d070607ff06fa06f606f2"
            + "06ef06ed06ea06e806e506e206df06dd06dc06dd06e006e506ec06f406fc0604070a070e07120717071d0726072d0732"
            + "0734073407330730072c072707200717070d070107f506ea06e006d906d606d706db06e406ef06fc06090715071f0726"
            + "072a072d072d072c072a07270723071e0717070f0707070107fd06fc06fb06f906f506f106ed06ea06e706e506e406e5"
            + "06e706eb06f006f80602070c0715071d072207250726072707270729072c072f0732073307330730072c07260720071a"
            + "0714070f0709070307ff06fc06f706f006e906e306e106e206e706ef06f80601070a07110718071d0722072507280728"
            + "07260721071b0712070807ff06f706f006ec06e906e806e906eb06ef06f406fa06000705070c0713071d072807310736"
            + "073807360733072f072c0728072607230720071c0716070f070707fe06f606ef06e906e606e406e306e206e206e106e0"
            + "06e006e006e206e606ec06f406fb06030709070e0712071707";

    private static final int FRAME_BYTES = AudioUtils.VOICE_FRAME_SIZE * AudioUtils.VOICE_NUM_CHANNELS * 2;

    @Test
    public void decodeSingleOpusPacket() throws Exception {
        final byte[] pcm = AudioUtils.decodeOpusPackets(List.of(GB.hexStringToByteArray(OPUS_PACKET)));

        assertEquals(FRAME_BYTES, pcm.length);

        final byte[] expected = GB.hexStringToByteArray(EXPECTED_PCM);
        int maxDiff = 0;
        for (int i = 0; i < pcm.length; i++) {
            maxDiff = Math.max(maxDiff, Math.abs(pcm[i] - expected[i]));
        }
        // Concentus vs libopus differ only by rounding (measured: max 1 LSB, RMS 0.31)
        assertTrue("decoded PCM diverges from ground truth by more than 2 LSBs: " + maxDiff, maxDiff <= 2);

        // Not silence
        assertTrue(rms(pcm) > 100);
    }

    @Test
    public void decodeConcatenatesPackets() throws Exception {
        final byte[] packet = GB.hexStringToByteArray(OPUS_PACKET);

        final byte[] single = AudioUtils.decodeOpusPackets(List.of(packet));
        final byte[] doubled = AudioUtils.decodeOpusPackets(List.of(packet, packet));

        assertEquals(2 * FRAME_BYTES, doubled.length);

        // A fresh decoder is deterministic, so the first packet decodes identically
        // whether one or two packets are passed
        for (int i = 0; i < FRAME_BYTES; i++) {
            assertEquals(single[i], doubled[i]);
        }

        // The second frame is decoded with the carried-over decoder state: still audio,
        // but not bit-identical to the first one
        final byte[] secondHalf = new byte[FRAME_BYTES];
        System.arraycopy(doubled, FRAME_BYTES, secondHalf, 0, FRAME_BYTES);
        assertTrue(rms(secondHalf) > 100);
    }

    private static double rms(final byte[] pcm) {
        long sum = 0;
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            final int sample = (pcm[i] & 0xFF) | (pcm[i + 1] << 8);
            sum += (long) sample * sample;
        }
        return Math.sqrt((double) sum / (pcm.length / 2));
    }
}