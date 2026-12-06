/*  Copyright (C) 2023-2024 José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.watches;

import android.util.Size;

import androidx.annotation.NonNull;

import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings;
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public class MiWatchColorSportCoordinator extends XiaomiCoordinator {

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_mi_watch_color_sport;
    }

    @Override
    protected Pattern getSupportedDeviceName() {
        return Pattern.compile("^Mi ColorS [0-9A-Z]{4}$");
    }

    @Override
    public boolean isExperimental() {
        return true;
    }

    @Override
    public int getDefaultIconResource() {
        return R.drawable.ic_device_miwatch;
    }

    @Override
    public DeviceKind getDeviceKind(@NonNull GBDevice device) {
        return DeviceKind.WATCH;
    }

    @Override
    public Size getScreenSize() {
        return new Size(454, 454);
    }

    @Override
    public boolean supportsAudioRecordings(@NonNull final GBDevice device) {
        // This watch has a microphone uplink (characteristic 1314f006) used by Alexa:
        // XiaomiVoiceService passively captures the bursts
        return true;
    }

    @Override
    public DeviceSpecificSettings getDeviceSpecificSettings(@NonNull final GBDevice device) {
        final DeviceSpecificSettings deviceSpecificSettings = super.getDeviceSpecificSettings(device);

        if (supportsAudioRecordings(device)) {
            deviceSpecificSettings.addRootScreen(R.xml.devicesettings_audio_recordings);
            deviceSpecificSettings.addRootScreen(R.xml.devicesettings_voice_service);
        }

        return deviceSpecificSettings;
    }
}
