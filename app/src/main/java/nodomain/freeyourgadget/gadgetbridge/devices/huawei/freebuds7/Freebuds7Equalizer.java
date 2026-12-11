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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

public class Freebuds7Equalizer {
    public static final int BAND_COUNT = 10;
    public static final int FIRST_CUSTOM_ID = 100;
    public static final int LAST_CUSTOM_ID = 102;
    private static final int RECORD_LENGTH = 36;

    public record Preset(int id, String name, byte[] gains) {
        public Preset {
            gains = gains.clone();
        }

        @Override
        public byte[] gains() {
            return gains.clone();
        }
    }

    public static String preferenceKey(final int id, final String field) {
        return "huawei_freebuds7_eq_" + id + "_" + field;
    }

    public static List<Preset> readPresets(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        final List<Preset> presets = new ArrayList<>();
        if ((packet.serviceId & 0xff) != 0x2b || (packet.commandId & 0xff) != 0x4a
                || packet.getTlv().contains(0x7f) || !packet.getTlv().contains(8)) {
            return presets;
        }
        final byte[] records = packet.getTlv().getBytes(8);
        if (records.length % RECORD_LENGTH != 0) {
            throw new IllegalArgumentException("Invalid custom equalizer record length");
        }
        for (int offset = 0; offset < records.length; offset += RECORD_LENGTH) {
            final int id = records[offset] & 0xff;
            if (id < FIRST_CUSTOM_ID || id > LAST_CUSTOM_ID || records[offset + 1] != BAND_COUNT
                    || presets.stream().anyMatch(preset -> preset.id() == id)) {
                throw new IllegalArgumentException("Invalid custom equalizer slot");
            }
            final byte[] gains = Arrays.copyOfRange(records, offset + 2, offset + 12);
            validateGains(gains);
            int nameEnd = offset + 12;
            while (nameEnd < offset + RECORD_LENGTH && records[nameEnd] != 0) {
                nameEnd++;
            }
            presets.add(new Preset(id, new String(records, offset + 12, nameEnd - offset - 12,
                    StandardCharsets.UTF_8), gains));
        }
        return presets;
    }

    public static HuaweiPacket writePreset(final HuaweiPacket.ParamsProvider params, final Preset preset) {
        return presetPacket(params, preset, 1);
    }

    public static HuaweiPacket deletePreset(final HuaweiPacket.ParamsProvider params, final Preset preset) {
        return presetPacket(params, preset, 2);
    }

    private static HuaweiPacket presetPacket(final HuaweiPacket.ParamsProvider params, final Preset preset, final int operation) {
        if (preset.id() < FIRST_CUSTOM_ID || preset.id() > LAST_CUSTOM_ID) {
            throw new IllegalArgumentException("Invalid custom equalizer slot");
        }
        final byte[] name = preset.name().trim().getBytes(StandardCharsets.UTF_8);
        if (name.length == 0 || name.length > 24) {
            throw new IllegalArgumentException("Equalizer name must contain 1 to 24 UTF-8 bytes");
        }
        validateGains(preset.gains());
        return Freebuds7Setting.packet(params, 0x2b, 0x49, new HuaweiTLV()
                .put(1, (byte) preset.id()).put(2, (byte) BAND_COUNT).put(5, (byte) operation)
                .put(3, preset.gains()).put(4, name));
    }

    private static void validateGains(final byte[] gains) {
        if (gains.length != BAND_COUNT) {
            throw new IllegalArgumentException("Expected ten equalizer bands");
        }
        for (final byte gain : gains) {
            if (gain < -30 || gain > 30) {
                throw new IllegalArgumentException("Equalizer gain must be between -6 and 6 dB");
            }
        }
    }
}
