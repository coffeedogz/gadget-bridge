/*  Copyright (C) 2026 David Giron

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.devices;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.soundcore.protocol.impl.v1.SoundcoreProtocolImplV1;

public class SoundcoreLiberty5Protocol extends SoundcoreProtocolImplV1 {
    private static final int CASE_BATTERY_OFFSET = 37;
    private static final int WEARING_TONE_OFFSET = 127;
    private static final int LOW_BATTERY_TONE_OFFSET = 128;
    private static final int WEARING_DETECTION_OFFSET = 144;
    private static final int TOUCH_TONE_OFFSET = 145;

    public SoundcoreLiberty5Protocol(final GBDevice device) {
        super(device);
    }

    @Override
    protected GBDeviceEvent[] decodeDeviceInfo(final byte[] payload) {
        final GBDeviceEvent[] commonEvents = super.decodeDeviceInfo(payload);
        if (commonEvents.length == 0 || payload.length <= CASE_BATTERY_OFFSET) {
            return commonEvents;
        }

        final List<GBDeviceEvent> events = new ArrayList<>(Arrays.asList(commonEvents));
        final byte caseBattery = payload[CASE_BATTERY_OFFSET];
        if (caseBattery >= 0 && caseBattery <= 9) {
            events.add(buildBatteryInfo(battery_case, decodeBatteryLevel(caseBattery)));
        }

        final GBDeviceEventUpdatePreferences settings = new GBDeviceEventUpdatePreferences();
        readBoolean(payload, WEARING_TONE_OFFSET, DeviceSettingsPreferenceConst.PREF_SOUNDCORE_WEARING_TONE, settings);
        readBoolean(payload, LOW_BATTERY_TONE_OFFSET, DeviceSettingsPreferenceConst.PREF_SOUNDCORE_BATTERY_LOW_TONE, settings);
        readBoolean(payload, WEARING_DETECTION_OFFSET, DeviceSettingsPreferenceConst.PREF_SOUNDCORE_WEARING_DETECTION, settings);
        readBoolean(payload, TOUCH_TONE_OFFSET, DeviceSettingsPreferenceConst.PREF_SOUNDCORE_TOUCH_TONE, settings);
        if (!settings.preferences.isEmpty()) {
            events.add(settings);
        }

        return events.toArray(new GBDeviceEvent[0]);
    }

    private static void readBoolean(final byte[] payload, final int offset, final String preference,
                                    final GBDeviceEventUpdatePreferences settings) {
        if (offset < payload.length && (payload[offset] == 0 || payload[offset] == 1)) {
            settings.withPreference(preference, payload[offset] == 1);
        }
    }
}
