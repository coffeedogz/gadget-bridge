/*  Copyright (C) 2026 David Giron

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.devices;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.protocol.impl.v1.SoundcoreProtocolImplV1;

public class SoundcoreLibertyBuds2Protocol extends SoundcoreProtocolImplV1 {
    private static final int TAG_LEFT_BATTERY = 0x03;
    private static final int TAG_RIGHT_BATTERY = 0x04;
    private static final int TAG_LEFT_FIRMWARE = 0x05;
    private static final int TAG_RIGHT_FIRMWARE = 0x06;
    private static final int TAG_CASE_BATTERY = 0x08;

    private static final Pattern FIRMWARE_VERSION = Pattern.compile("[0-9]{2}\\.[0-9]{2}");

    public SoundcoreLibertyBuds2Protocol(final GBDevice device) {
        super(device);
    }

    @Override
    protected GBDeviceEvent[] decodeDeviceInfo(final byte[] payload) {
        if (payload == null) {
            return new GBDeviceEvent[0];
        }

        final List<GBDeviceEvent> events = new ArrayList<>();
        String leftFirmware = null;
        String rightFirmware = null;
        int offset = 0;

        // The device-info payload is a sequence of TLV records.
        while (offset < payload.length) {
            if (payload.length - offset < 2) {
                return new GBDeviceEvent[0];
            }

            final int tag = payload[offset++] & 0xff;
            final int length = payload[offset++] & 0xff;
            if (length > payload.length - offset) {
                return new GBDeviceEvent[0];
            }

            switch (tag) {
                case TAG_LEFT_BATTERY -> addBatteryInfo(events, payload, offset, length, battery_earphone_left);
                case TAG_RIGHT_BATTERY -> addBatteryInfo(events, payload, offset, length, battery_earphone_right);
                case TAG_CASE_BATTERY -> addBatteryInfo(events, payload, offset, length, battery_case);
                case TAG_LEFT_FIRMWARE, TAG_RIGHT_FIRMWARE -> {
                    if (length == 5) {
                        final String firmware = readString(payload, offset, length);
                        if (FIRMWARE_VERSION.matcher(firmware).matches()) {
                            if (tag == TAG_LEFT_FIRMWARE) {
                                leftFirmware = firmware;
                            } else {
                                rightFirmware = firmware;
                            }
                        }
                    }
                }
                default -> {
                    // Skip tags not used by Gadgetbridge.
                }
            }
            offset += length;
        }

        final String firmware = leftFirmware != null ? leftFirmware : rightFirmware;
        if (firmware != null) {
            events.add(buildVersionInfo(firmware, rightFirmware, null));
        }
        return events.toArray(new GBDeviceEvent[0]);
    }

    private void addBatteryInfo(final List<GBDeviceEvent> events, final byte[] payload,
                                final int offset, final int length, final int batteryIndex) {
        // The battery record starts with the charging flag followed by the raw level.
        if (length < 2) {
            return;
        }
        final byte rawLevel = payload[offset + 1];
        if (rawLevel < 0 || rawLevel > 9) {
            return;
        }

        final GBDeviceEventBatteryInfo battery = buildBatteryInfo(batteryIndex, decodeBatteryLevel(rawLevel));
        battery.state = switch (payload[offset]) {
            case 0x00 -> BatteryState.BATTERY_NORMAL;
            case 0x01 -> BatteryState.BATTERY_CHARGING;
            default -> BatteryState.UNKNOWN;
        };
        events.add(battery);
    }
}
