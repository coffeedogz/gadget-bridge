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

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

/** Settings for the FreeBuds 7 (000174), separate from the 7i. */
public enum Freebuds7Setting {
    AUDIO_MODE(0x2b, 0x2a, 0x04, 1, 1, false, 0, 1, 2),
    ANC_LEVEL(0x2b, 0x2a, 0x04, 1, 1, false, 0, 1, 3),
    WEAR_DETECTION(0x2b, 0x11, 0x10, 1, 1, true, 0, 1),
    HIGH_QUALITY(0x2b, 0xa3, 0xa2, 2, 1, true, 0, 1),
    LOW_LATENCY(0x2b, 0x6c, 0x6c, 2, 1, true, 0, 1),
    MULTIPOINT(0x2b, 0x2f, 0x2e, 1, 1, true, 0, 1),
    CASE_SOUND(0x2b, 0xb1, 0xb1, 2, 1, true, 0, 1),

    ADAPTIVE_VOLUME(0x02, 2, true, 0, 1),
    SINGLE_EAR_ANC(0x05, 2, true, 0, 1),
    DROP_REMINDER(0x07, 2, true, 0, 1),
    HEAD_MOTION(0x0b, 2, true, 0, 1),
    HEAD_NOD(0x0b, 3, false, 0, 1, 2),
    HEAD_SHAKE(0x0b, 4, false, 0, 1, 2),
    SPATIAL_AUDIO(0x18, 2, false, 0, 1, 2),
    SPATIAL_ROOM(0x18, 3, false, 0, 1, 2, 3),
    CASE_OPEN_SOUND(0x10, 2, true, 0, 1),
    CASE_OPEN_VOLUME(0x10, 2, false, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
    EQUALIZER_PRESET(0x2b, 0x4a, 0x49, 2, 1, false, 2, 5, 9, 13, 14, 15, 16, 100, 101, 102, 201),

    DOUBLE_TAP_LEFT(0x01, 0x20, 0x1f, 1, 1, false, 1, 255),
    DOUBLE_TAP_RIGHT(0x01, 0x20, 0x1f, 2, 2, false, 1, 255),
    DOUBLE_TAP_CALL(0x01, 0x20, 0x1f, 4, 4, false, 0, 255),
    TRIPLE_TAP_LEFT(0x01, 0x26, 0x25, 1, 1, false, 2, 7, 255),
    TRIPLE_TAP_RIGHT(0x01, 0x26, 0x25, 2, 2, false, 2, 7, 255),
    SWIPE_LEFT(0x2b, 0x1f, 0x1e, 1, 1, false, 0, 255),
    SWIPE_RIGHT(0x2b, 0x1f, 0x1e, 2, 2, false, 0, 255),
    LONG_PRESS_LEFT(0x2b, 0x17, 0x16, 1, 1, false, 0, 255),
    LONG_PRESS_RIGHT(0x2b, 0x17, 0x16, 2, 2, false, 0, 255),
    NOISE_CYCLE_LEFT(0x2b, 0x19, 0x18, 1, 1, false, 1, 2, 3, 4),
    NOISE_CYCLE_RIGHT(0x2b, 0x19, 0x18, 2, 2, false, 1, 2, 3, 4),

    PINCH_ONCE_LEFT(0, 2, 3, 2, 255),
    PINCH_ONCE_RIGHT(0, 2, 4, 2, 255),
    PINCH_TWICE_LEFT(1, 2, 3, 4, 255),
    PINCH_TWICE_RIGHT(1, 2, 4, 4, 255),
    PINCH_THREE_TIMES_LEFT(2, 2, 3, 3, 255),
    PINCH_THREE_TIMES_RIGHT(2, 2, 4, 3, 255),
    PINCH_CALL_ONCE_LEFT(0, 1, 3, 0, 255),
    PINCH_CALL_ONCE_RIGHT(0, 1, 4, 0, 255),
    PINCH_CALL_TWICE_LEFT(1, 1, 3, 1, 255),
    PINCH_CALL_TWICE_RIGHT(1, 1, 4, 1, 255),
    PINCH_HOLD_LEFT(3, 0, 3, 6, 255),
    PINCH_HOLD_RIGHT(3, 0, 4, 6, 255);

    public static final String PREF_REFRESH = "huawei_freebuds7_refresh";
    private final int service;
    private final int queryCommand;
    private final int setCommand;
    private final int readTag;
    private final int writeTag;
    private final boolean booleanPreference;
    private final int[] allowedValues;
    private int feature = -1;
    private int slot = -1;
    private int context = -1;

    Freebuds7Setting(int service, int queryCommand, int setCommand, int readTag, int writeTag,
                    boolean booleanPreference, int... allowedValues) {
        this.service = service;
        this.queryCommand = queryCommand;
        this.setCommand = setCommand;
        this.readTag = readTag;
        this.writeTag = writeTag;
        this.booleanPreference = booleanPreference;
        this.allowedValues = allowedValues;
    }

    Freebuds7Setting(int feature, int tag, boolean booleanPreference, int... allowedValues) {
        this(0x2b, 0xb4, 0xb4, tag, tag, booleanPreference, allowedValues);
        this.feature = feature;
    }

    Freebuds7Setting(int slot, int context, int tag, int... allowedValues) {
        this(0x2b, 0x93, 0x92, tag, tag, false, allowedValues);
        this.slot = slot;
        this.context = context;
    }

    public String getPreferenceKey() {
        return switch (this) {
            case AUDIO_MODE -> DeviceSettingsPreferenceConst.PREF_HUAWEI_FREEBUDS_AUDIOMODE;
            case ANC_LEVEL -> DeviceSettingsPreferenceConst.PREF_HUAWEI_FREEBUDS_ANC_MODE;
            case WEAR_DETECTION -> DeviceSettingsPreferenceConst.PREF_HUAWEI_FREEBUDS_INEAR;
            case HIGH_QUALITY -> DeviceSettingsPreferenceConst.PREF_HUAWEI_FREEBUDS_BETTER_AUDIO_QUALITY;
            case LOW_LATENCY -> DeviceSettingsPreferenceConst.PREF_HEADPHONES_LOW_LATENCY;
            default -> "huawei_freebuds7_" + name().toLowerCase(Locale.ROOT);
        };
    }

    public String getAvailableKey() {
        return getPreferenceKey() + "_available";
    }

    public boolean isBooleanPreference() {
        return booleanPreference;
    }

    public Object toPreference(int value) {
        validate(value);
        if (booleanPreference) {
            return value == 1;
        }
        if (this == CASE_OPEN_VOLUME) {
            return value;
        }
        if (this == AUDIO_MODE) {
            return new String[]{"off", "anc", "transparency"}[value];
        }
        if (this == ANC_LEVEL) return switch (value) {
            case 0 -> "normal";
            case 1 -> "comfort";
            case 3 -> "dynamic";
            default -> throw new IllegalArgumentException("Unsupported ANC level");
        };
        return Integer.toString(value);
    }

    public int fromPreference(Object value) {
        if (booleanPreference) {
            if (!(value instanceof Boolean)) {
                throw new IllegalArgumentException("Expected a boolean setting");
            }
            return (Boolean) value ? 1 : 0;
        }
        if (this == AUDIO_MODE) return switch (String.valueOf(value)) {
            case "off" -> 0;
            case "anc" -> 1;
            case "transparency" -> 2;
            default -> throw new IllegalArgumentException("Unsupported audio mode");
        };
        if (this == ANC_LEVEL) return switch (String.valueOf(value)) {
            case "normal" -> 0;
            case "comfort" -> 1;
            case "dynamic" -> 3;
            default -> throw new IllegalArgumentException("Unsupported ANC level");
        };
        final int result = Integer.parseInt(String.valueOf(value));
        validate(result);
        return result;
    }

    private void validate(int value) {
        if (Arrays.stream(allowedValues).noneMatch(allowed -> allowed == value)) {
            throw new IllegalArgumentException("Unsupported value for " + name());
        }
    }

    private HuaweiTLV prefix() {
        final HuaweiTLV tlv = new HuaweiTLV();
        if (feature >= 0) {
            tlv.put(1, (byte) feature);
        }
        if (slot >= 0) {
            tlv.put(1, (byte) slot).put(2, (byte) context);
        }
        return tlv;
    }

    public String getQueryKey() {
        return service + ":" + queryCommand + ":" + feature + ":" + slot + ":" + context;
    }

    public boolean matchesResponse(final HuaweiPacket packet) {
        return (packet.serviceId & 0xff) == service && (packet.commandId & 0xff) == queryCommand;
    }

    public HuaweiPacket query(HuaweiPacket.ParamsProvider params) {
        final HuaweiTLV tlv = prefix();
        if (slot < 0 && this != HIGH_QUALITY) {
            tlv.put(readTag);
        }
        return packet(params, service, queryCommand, tlv);
    }

    public HuaweiPacket write(HuaweiPacket.ParamsProvider params, int value) {
        return write(params, value, null);
    }

    public HuaweiPacket write(HuaweiPacket.ParamsProvider params, int value, @Nullable HuaweiPacket previous) {
        validate(value);
        final HuaweiTLV tlv = prefix();
        if (this == AUDIO_MODE) {
            tlv.put(1, new byte[]{(byte) value, value == 1 ? (byte) 0xff : (byte) value});
        } else if (this == ANC_LEVEL) {
            tlv.put(1, new byte[]{1, (byte) value});
        } else if (this == CASE_OPEN_SOUND || this == CASE_OPEN_VOLUME) {
            if (previous == null) {
                throw new IllegalArgumentException("Opening tone state must be read before writing");
            }
            try {
                final byte[] state = previous.getTlv().getBytes(2).clone();
                if (state.length != 12) {
                    throw new IllegalArgumentException("Unsupported opening tone state");
                }
                state[this == CASE_OPEN_SOUND ? 1 : 2] = (byte) value;
                tlv.put(2, state);
            } catch (final HuaweiPacket.ParseException e) {
                throw new IllegalArgumentException("Invalid opening tone state", e);
            }
        } else if (this == EQUALIZER_PRESET && value >= 100 && value <= 102) {
            if (previous == null) {
                throw new IllegalArgumentException("Custom preset must be read before selection");
            }
            try {
                for (final Freebuds7Equalizer.Preset preset : Freebuds7Equalizer.readPresets(previous)) {
                    if (preset.id() == value) {
                        return Freebuds7Equalizer.writePreset(params, preset);
                    }
                }
            } catch (final HuaweiPacket.ParseException e) {
                throw new IllegalArgumentException("Invalid equalizer state", e);
            }
            throw new IllegalArgumentException("Custom preset is not stored on the earbuds");
        } else if (this == EQUALIZER_PRESET && value == 201) {
            tlv.put(1, (byte) 201).put(2, (byte) 10).put(5, (byte) 1)
                    .put(3, new byte[]{-5, 20, 30, 10, 0, 0, -25, -10, 10, 0})
                    .put(4, new byte[]{'2', '0', '1'});
        } else {
            tlv.put(writeTag, (byte) value);
        }
        return packet(params, service, setCommand, tlv);
    }

    /** A write acknowledgement or an unrelated feature must never become a setting value. */
    @Nullable
    public Integer read(HuaweiPacket packet) throws HuaweiPacket.ParseException {
        if ((packet.serviceId & 0xff) != service || (packet.commandId & 0xff) != queryCommand) {
            return null;
        }
        final HuaweiTLV tlv = packet.getTlv();
        if (tlv == null || tlv.contains(0x7f)) {
            return null;
        }
        if (feature >= 0 && !Integer.valueOf(feature).equals(singleByte(tlv, 1))) {
            return null;
        }
        if (slot >= 0 && (!Integer.valueOf(slot).equals(singleByte(tlv, 1))
                || !Integer.valueOf(context).equals(singleByte(tlv, 2)))) {
            return null;
        }
        final Integer value;
        if (this == AUDIO_MODE || this == ANC_LEVEL) {
            if (!tlv.contains(1)) {
                return null;
            }
            final byte[] state = tlv.getBytes(1);
            if (state.length != 2 || (this == ANC_LEVEL && state[1] != 1)) {
                return null;
            }
            value = state[this == AUDIO_MODE ? 1 : 0] & 0xff;
        } else if (this == CASE_OPEN_SOUND || this == CASE_OPEN_VOLUME) {
            if (!tlv.contains(2)) {
                return null;
            }
            final byte[] state = tlv.getBytes(2);
            if (state.length != 12 || state[0] != 1) {
                return null;
            }
            value = state[this == CASE_OPEN_SOUND ? 1 : 2] & 0xff;
        } else {
            value = singleByte(tlv, readTag);
        }
        if (value == null || Arrays.stream(allowedValues).noneMatch(allowed -> allowed == value)) {
            return null;
        }
        return value;
    }

    public boolean isUnavailable(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        if ((this != CASE_OPEN_SOUND && this != CASE_OPEN_VOLUME) || !matchesResponse(packet)) {
            return false;
        }
        final HuaweiTLV tlv = packet.getTlv();
        if (tlv == null || tlv.contains(0x7f) || !Integer.valueOf(feature).equals(singleByte(tlv, 1))
                || !tlv.contains(2)) {
            return false;
        }
        final byte[] state = tlv.getBytes(2);
        return state.length == 12 && state[0] == 0 && (state[1] == 0 || state[1] == 1)
                && (state[2] & 0xff) <= 15;
    }

    @Nullable
    private static Integer singleByte(HuaweiTLV tlv, int tag) throws HuaweiPacket.ParseException {
        if (!tlv.contains(tag)) {
            return null;
        }
        final byte[] data = tlv.getBytes(tag);
        return data.length == 1 ? data[0] & 0xff : null;
    }

    public static HuaweiPacket packet(HuaweiPacket.ParamsProvider params, int service, int command, HuaweiTLV tlv) {
        final HuaweiPacket packet = new HuaweiPacket(params);
        packet.serviceId = (byte) service;
        packet.commandId = (byte) command;
        packet.setTlv(tlv);
        packet.setEncryption(false);
        packet.setSliced(false);
        packet.complete = true;
        return packet;
    }
}
