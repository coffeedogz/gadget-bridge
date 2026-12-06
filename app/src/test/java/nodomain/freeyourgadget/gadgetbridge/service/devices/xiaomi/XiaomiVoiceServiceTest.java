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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.util.GB;

public class XiaomiVoiceServiceTest {
    // Recording start marker, as sent by the Mi Watch Color Sport on the voice channel
    private static final String CONTROL_MESSAGE = "0001000100";
    // Session end marker
    private static final String END_MESSAGE = "00040000";
    // First audio packet of a real capture (2026-12-05, Alexa burst), 80 bytes, Opus TOC 0xB8
    private static final String AUDIO_PACKET =
            "b87f8e254955e597513f575819d5c50bb2f2ac62967e5ba8718e644a8a1c3164a9b737aa697019f9925ee"
            + "29eafdced699ba129e4098d9715b8efe4c7b000745309ec24342be743ed2f0f9c7c7e9e3068";
    // The same packet framed as a VoiceModel audio message (type 2, length 0x0050)
    private static final String AUDIO_MESSAGE = "00020050" + AUDIO_PACKET;
    // A real 240-byte audio message from the same capture: three concatenated 80-byte Opus
    // packets (TOC 0xB8 at offsets 0, 80 and 160). Audio messages carry whole packets with no
    // per-packet framing, so they must be split before decoding or all but the first frame is lost.
    private static final String AUDIO_MESSAGE_3_PACKETS =
            "000200f0"
            + "b8086fd03074ed2e17475b2849fd764372886b147ad43862cc7a66f0085e3fa424324aa511b24507dab0d721"
            + "7c5b5f3f50763bb75f983fb8f38b40ab61f6579f2c9f92cb03ee3253d8801a87646a845db80821e6c005"
            + "ef66d6b3c010918c72ad364cdeff9da837a733553812c778be6b2c6b9374f26fc4908894e1f3dafdd7db2c"
            + "cd92f5184584b2a10f900693a0e099ab6ce371cdc9768bda15db14439c33fdb81a9ec45e71002e04e37dbb8"
            + "8e5668ad9f6e623914460f4c580e5ecad8a9c94981904d65a92c83b8f8184a34bc6937b5105d768690d856a"
            + "5d25ca26c37b374b3548edee3d8f81325b575924e7c9a8c7";

    @Test
    public void parseControlAudioEndSequence() {
        final byte[] payload = GB.hexStringToByteArray(CONTROL_MESSAGE + AUDIO_MESSAGE + END_MESSAGE);

        final List<XiaomiVoiceService.VoiceMessage> messages = XiaomiVoiceService.parseVoiceModelMessages(payload);

        assertEquals(3, messages.size());
        assertEquals(1, messages.get(0).type);
        assertArrayEquals(new byte[]{0}, messages.get(0).data);
        assertEquals(2, messages.get(1).type);
        assertArrayEquals(GB.hexStringToByteArray(AUDIO_PACKET), messages.get(1).data);
        assertEquals(4, messages.get(2).type);
        assertEquals(0, messages.get(2).data.length);
    }

    @Test
    public void parseStopsAtTruncatedMessage() {
        final String truncated = CONTROL_MESSAGE + "00020050" + AUDIO_PACKET.substring(0, 40);

        final List<XiaomiVoiceService.VoiceMessage> messages =
                XiaomiVoiceService.parseVoiceModelMessages(GB.hexStringToByteArray(truncated));

        // Only the complete control message survives; the truncated audio message is dropped
        assertEquals(1, messages.size());
        assertEquals(1, messages.get(0).type);
    }

    @Test
    public void parseStopsAtInvalidMagic() {
        final byte[] payload = GB.hexStringToByteArray("01000002" + AUDIO_PACKET);

        final List<XiaomiVoiceService.VoiceMessage> messages = XiaomiVoiceService.parseVoiceModelMessages(payload);

        assertTrue(messages.isEmpty());
    }

    @Test
    public void parseEmptyPayload() {
        final List<XiaomiVoiceService.VoiceMessage> messages =
                XiaomiVoiceService.parseVoiceModelMessages(new byte[0]);

        assertTrue(messages.isEmpty());
    }

    @Test
    public void splitSinglePacketMessage() {
        final List<byte[]> packets =
                XiaomiVoiceService.splitOpusPackets(GB.hexStringToByteArray(AUDIO_PACKET));

        assertEquals(1, packets.size());
        assertArrayEquals(GB.hexStringToByteArray(AUDIO_PACKET), packets.get(0));
    }

    @Test
    public void splitMultiPacketMessage() {
        // Real 240-byte audio message from a 2026-12-05 capture: three 80-byte Opus packets
        final List<XiaomiVoiceService.VoiceMessage> messages =
                XiaomiVoiceService.parseVoiceModelMessages(
                        GB.hexStringToByteArray(CONTROL_MESSAGE + AUDIO_MESSAGE_3_PACKETS + END_MESSAGE));

        assertEquals(3, messages.size());
        final List<byte[]> packets = XiaomiVoiceService.splitOpusPackets(messages.get(1).data);
        assertEquals(3, packets.size());
        for (final byte[] packet : packets) {
            assertEquals(80, packet.length);
            // every packet is a 20 ms frame: Opus TOC 0xB8
            assertEquals((byte) 0xB8, packet[0]);
        }
    }

    @Test
    public void splitDropsIncompleteTrailingPacket() {
        // 80 + 30 stray bytes: only the complete packet must survive
        final byte[] data = new byte[110];
        final List<byte[]> packets = XiaomiVoiceService.splitOpusPackets(data);

        assertEquals(1, packets.size());
        assertEquals(80, packets.get(0).length);
    }

    @Test
    public void splitEmptyMessage() {
        assertTrue(XiaomiVoiceService.splitOpusPackets(new byte[0]).isEmpty());
    }
}