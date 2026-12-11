/*  Copyright (C) 2026 Fabian Pegel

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
import org.junit.Rule;
import nodomain.freeyourgadget.gadgetbridge.devices.MockCoordinatorDependencies;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

import static org.junit.Assert.*;

public class Freebuds7SettingTest {
    @Rule
    public final MockCoordinatorDependencies coordinatorDependencies = new MockCoordinatorDependencies();
    private final HuaweiPacket.ParamsProvider params = new HuaweiPacket.ParamsProvider();

    private HuaweiPacket parse(final String hex) throws Exception {
        final byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return new HuaweiPacket(params).parse(bytes);
    }

    @Test
    public void readsCapturedAudioModeWithoutSwappingBytes() throws Exception {
        final HuaweiPacket packet = parse("5A000A002B2A0102020202010511A8");
        assertEquals(Integer.valueOf(2), Freebuds7Setting.AUDIO_MODE.read(packet));
        assertNull(Freebuds7Setting.ANC_LEVEL.read(packet));
    }

    @Test
    public void separatesFeaturesSharingTheSameCommand() throws Exception {
        final HuaweiPacket packet = parse("5A000F002BB401010B0201000301010401027D3A");
        assertEquals(Integer.valueOf(0), Freebuds7Setting.HEAD_MOTION.read(packet));
        assertEquals(Integer.valueOf(1), Freebuds7Setting.HEAD_NOD.read(packet));
        assertEquals(Integer.valueOf(2), Freebuds7Setting.HEAD_SHAKE.read(packet));
        assertNull(Freebuds7Setting.ADAPTIVE_VOLUME.read(packet));
    }

    @Test
    public void separatesPinchSlotContextAndSide() throws Exception {
        final HuaweiPacket packet = parse("5A0017002B9301010102010203010404010405060001020304FF9DE0");
        assertEquals(Integer.valueOf(4), Freebuds7Setting.PINCH_TWICE_LEFT.read(packet));
        assertEquals(Integer.valueOf(4), Freebuds7Setting.PINCH_TWICE_RIGHT.read(packet));
        assertNull(Freebuds7Setting.PINCH_ONCE_LEFT.read(packet));
        assertNull(Freebuds7Setting.PINCH_CALL_TWICE_LEFT.read(packet));
    }

    @Test
    public void doesNotInterpretAnAcknowledgementAsState() throws Exception {
        final HuaweiPacket packet = Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 2).put(0x7f, new byte[]{0, 1, (byte) 0x86, (byte) 0xa0}));
        assertNull(Freebuds7Setting.ADAPTIVE_VOLUME.read(packet));
    }

    @Test
    public void rejectsUnknownValuesAndMalformedLengths() throws Exception {
        assertNull(Freebuds7Setting.LOW_LATENCY.read(Freebuds7Setting.packet(params, 0x2b, 0x6c,
                new HuaweiTLV().put(2, (byte) 7))));
        assertNull(Freebuds7Setting.LOW_LATENCY.read(Freebuds7Setting.packet(params, 0x2b, 0x6c,
                new HuaweiTLV().put(2, new byte[]{0, 1}))));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Setting.ANC_LEVEL.write(params, 2));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Setting.LOW_LATENCY.fromPreference("true"));
    }

    @Test
    public void encodesPinchHoldWithTheNewCommand() throws Exception {
        final HuaweiPacket packet = Freebuds7Setting.PINCH_HOLD_RIGHT.write(params, 255);
        assertEquals(0x92, packet.commandId & 0xff);
        assertArrayEquals(new byte[]{3}, packet.getTlv().getBytes(1));
        assertArrayEquals(new byte[]{0}, packet.getTlv().getBytes(2));
        assertArrayEquals(new byte[]{(byte) 255}, packet.getTlv().getBytes(4));
        assertFalse(packet.getTlv().contains(3));
    }

    @Test
    public void excludesOtherModelsFromDiscovery() {
        final HuaweiFreebuds7Coordinator coordinator = new HuaweiFreebuds7Coordinator();
        assertTrue(coordinator.getSupportedDeviceName().matcher("HUAWEI FreeBuds 7").matches());
        assertFalse(coordinator.getSupportedDeviceName().matcher("HUAWEI FreeBuds 7i").matches());
        assertFalse(coordinator.getSupportedDeviceName().matcher("HUAWEI FreeBuds 6").matches());
        assertFalse(coordinator.getSupportedDeviceName().matcher("HUAWEI FreeBuds 7 Pro").matches());
    }
    @Test
    public void preservesOpeningToneMetadata() throws Exception {
        final HuaweiPacket before = parse("5A0014002BB4010110020C01000F0000000000000000000354");
        assertEquals(Integer.valueOf(0), Freebuds7Setting.CASE_OPEN_SOUND.read(before));
        final HuaweiPacket after = Freebuds7Setting.CASE_OPEN_SOUND.write(params, 1, before);
        final byte[] expected = before.getTlv().getBytes(2).clone();
        expected[1] = 1;
        assertArrayEquals(expected, after.getTlv().getBytes(2));
        assertEquals(Integer.valueOf(0), Freebuds7Setting.CASE_OPEN_SOUND.read(before));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Setting.CASE_OPEN_SOUND.write(params, 1));
    }

    @Test
    public void validatesCustomEqualizerBeforeWriting() {
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Equalizer.writePreset(params,
                new Freebuds7Equalizer.Preset(99, "Example", new byte[10])));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Equalizer.writePreset(params,
                new Freebuds7Equalizer.Preset(100, "Example", new byte[9])));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Equalizer.writePreset(params,
                new Freebuds7Equalizer.Preset(100, "Example", new byte[]{31, 0, 0, 0, 0, 0, 0, 0, 0, 0})));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Equalizer.writePreset(params,
                new Freebuds7Equalizer.Preset(100, "é".repeat(13), new byte[10])));
    }

    @Test
    public void readsCustomEqualizerSlotsAndRejectsTruncation() throws Exception {
        final byte[] record = new byte[36];
        record[0] = 101;
        record[1] = 10;
        record[2] = -30;
        record[11] = 30;
        record[12] = 'T';
        final HuaweiPacket packet = Freebuds7Setting.packet(params, 0x2b, 0x4a, new HuaweiTLV().put(8, record));
        final Freebuds7Equalizer.Preset preset = Freebuds7Equalizer.readPresets(packet).get(0);
        assertEquals(101, preset.id());
        assertEquals("T", preset.name());
        assertEquals(-30, preset.gains()[0]);
        assertEquals(30, preset.gains()[9]);
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Equalizer.readPresets(
                Freebuds7Setting.packet(params, 0x2b, 0x4a, new HuaweiTLV().put(8, new byte[35]))));
    }

    @Test
    public void preservesOpeningSoundWhileChangingVolume() throws Exception {
        final HuaweiPacket before = parse("5A0014002BB4010110020C01000F0000000000000000000354");
        assertEquals(Integer.valueOf(15), Freebuds7Setting.CASE_OPEN_VOLUME.read(before));
        final HuaweiPacket after = Freebuds7Setting.CASE_OPEN_VOLUME.write(params, 14, before);
        assertEquals(Integer.valueOf(0), Freebuds7Setting.CASE_OPEN_SOUND.read(after));
        assertEquals(Integer.valueOf(14), Freebuds7Setting.CASE_OPEN_VOLUME.read(after));
        assertEquals(14, Freebuds7Setting.CASE_OPEN_VOLUME.toPreference(14));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Setting.CASE_OPEN_VOLUME.write(params, 16, before));
    }

    @Test
    public void distinguishesSavingAndDeletingCustomEqualizers() throws Exception {
        final Freebuds7Equalizer.Preset preset = new Freebuds7Equalizer.Preset(101, "Example", new byte[10]);
        assertArrayEquals(new byte[]{1}, Freebuds7Equalizer.writePreset(params, preset).getTlv().getBytes(5));
        assertArrayEquals(new byte[]{2}, Freebuds7Equalizer.deletePreset(params, preset).getTlv().getBytes(5));
        assertArrayEquals(new byte[]{101}, Freebuds7Equalizer.deletePreset(params, preset).getTlv().getBytes(1));
    }

    @Test
    public void recognizesCapturedUnavailableOpeningSoundState() throws Exception {
        final HuaweiPacket packet = parse("5A0014002BB4010110020C00000F0000000000000000000021");
        assertTrue(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(packet));
        assertTrue(Freebuds7Setting.CASE_OPEN_VOLUME.isUnavailable(packet));
        assertNull(Freebuds7Setting.CASE_OPEN_SOUND.read(packet));
        assertNull(Freebuds7Setting.CASE_OPEN_VOLUME.read(packet));
        assertFalse(Freebuds7Setting.ADAPTIVE_VOLUME.isUnavailable(packet));
        assertFalse(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(
                parse("5A0014002BB4010110020C01000F0000000000000000000354")));
    }

    @Test
    public void rejectsAcknowledgedOrMalformedUnavailableStates() throws Exception {
        final byte[] state = {0, 0, 15, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        assertFalse(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 16).put(2, state).put(0x7f, 100000))));
        assertFalse(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 2).put(2, state))));
        assertFalse(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 16).put(2, new byte[11]))));
        state[2] = 16;
        assertFalse(Freebuds7Setting.CASE_OPEN_SOUND.isUnavailable(Freebuds7Setting.packet(params, 0x2b, 0xb4,
                new HuaweiTLV().put(1, (byte) 16).put(2, state))));
    }

}
