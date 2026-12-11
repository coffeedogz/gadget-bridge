/*  Copyright (C) 2025 Me7c7, 2026 Fabian Pegel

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

package nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiFreebudsCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.InstallHandler;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiHeadphonesCapabilities;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiFreebuds7Support;

public class HuaweiFreebuds7Coordinator extends HuaweiFreebudsCoordinator {

    @Override
    protected Pattern getSupportedDeviceName() {
        return Pattern.compile("huawei freebuds 7", Pattern.CASE_INSENSITIVE);
    }

    @Override
    public Set<HuaweiHeadphonesCapabilities> getCapabilities() {
        return new HashSet<>(Arrays.asList(
                HuaweiHeadphonesCapabilities.InEarDetection,
                HuaweiHeadphonesCapabilities.AudioModes,
                HuaweiHeadphonesCapabilities.OpenFitNoiseCancellationModes,
                HuaweiHeadphonesCapabilities.BetterAudioQuality,
                HuaweiHeadphonesCapabilities.LowLatency,
                HuaweiHeadphonesCapabilities.FindHeadphones
        ));
    }

    @Override
    public DeviceSpecificSettings getDeviceSpecificSettings(final GBDevice device) {
        final DeviceSpecificSettings settings = new DeviceSpecificSettings();
        settings.addRootScreen(DeviceSpecificSettingsScreen.AUDIO,
                R.xml.devicesettings_huawei_headphones_audio_modes,
                R.xml.devicesettings_huawei_headphones_open_fit_noise_cancelation_modes,
                R.xml.devicesettings_huawei_headphones_better_audio_quality,
                R.xml.devicesettings_headphones_low_latency,
                R.xml.devicesettings_huawei_freebuds7_audio);
        settings.addRootScreen(DeviceSpecificSettingsScreen.TOUCH_OPTIONS,
                R.xml.devicesettings_huawei_freebuds7_controls);
        settings.addRootScreen(R.xml.devicesettings_huawei_freebuds7);
        settings.addRootScreen(DeviceSpecificSettingsScreen.CONNECTION,
                R.xml.devicesettings_huawei_freebuds7_connection);
        settings.addRootScreen(DeviceSpecificSettingsScreen.CALLS_AND_NOTIFICATIONS,
                R.xml.devicesettings_headphones);
        return settings;
    }

    @Override
    public String[] getSupportedLanguageSettings(final GBDevice device) {
        // The watch language command is not supported by these earbuds.
        return null;
    }

    @Override
    public int[] getSupportedDeviceSpecificAuthenticationSettings() {
        // Local earbud controls use the Android bond, without a Huawei account.
        return new int[0];
    }

    @Override
    public boolean supportsConnectionPriority() {
        return false;
    }

    @Override
    public boolean supportsCharts(@NonNull final GBDevice device) {
        return false;
    }

    @Override
    public boolean supportsAppsManagement(@NonNull final GBDevice device) {
        return false;
    }

    @Override
    public boolean supportsAppListFetching(@NonNull final GBDevice device) {
        return false;
    }

    @Override
    public boolean supportsInstalledAppManagement(@NonNull final GBDevice device) {
        return false;
    }

    @Override
    public boolean supportsCachedAppManagement(@NonNull final GBDevice device) {
        return false;
    }

    @Override
    public DeviceSpecificSettingsCustomizer getDeviceSpecificSettingsCustomizer(final GBDevice device) {
        return new HuaweiFreebuds7SettingsCustomizer(device);
    }

    @NonNull
    @Override
    public DeviceSupport createDeviceSupport(final GBDevice device) {
        return new HuaweiFreebuds7Support();
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_huawei_freebuds_7;
    }

    @Override
    public InstallHandler findInstallHandler(final Uri uri, final Bundle options, final Context context) {
        if (options.getBoolean(Freebuds7Tone.INSTALL_OPTION, false)) {
            return new Freebuds7ToneInstallHandler(uri, context);
        }
        return super.findInstallHandler(uri, options, context);
    }
}
