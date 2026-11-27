/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.devices.polar;

import androidx.annotation.NonNull;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.PolarPftpDeviceSupport;

/**
 * Base for the Polar watches that talk Polar's PFTP file protocol, such as the Ignite 3.
 *
 * <p>Unlike the H9/H10 chest straps they are driven by {@link PolarPftpDeviceSupport}. The
 * watches require an encrypted, bonded LE link.
 */
public abstract class AbstractPolarPftpCoordinator extends AbstractBLEDeviceCoordinator {
    @Override
    public int getBondingStyle() {
        return BONDING_STYLE_BOND;
    }

    @Override
    public boolean isExperimental() {
        return true;
    }

    @Override
    public String getManufacturer() {
        return "Polar";
    }

    @NonNull
    @Override
    public DeviceSupport createDeviceSupport(@NonNull final GBDevice device) {
        return new PolarPftpDeviceSupport();
    }

    @Override
    public boolean supportsMusicInfo(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public int getCannedRepliesSlotCount(final GBDevice device) {
        return PolarPftpDeviceSupport.CANNED_REPLY_SLOTS;
    }

    @Override
    public DeviceSpecificSettingsCustomizer getDeviceSpecificSettingsCustomizer(final GBDevice device) {
        return new PolarSettingsCustomizer();
    }

    @Override
    public int[] getSupportedDeviceSpecificSettings(final GBDevice device) {
        return new int[]{
                R.xml.devicesettings_polar_watch_notifications,
                R.xml.devicesettings_canned_reply_16,
                R.xml.devicesettings_ak102_dnd,
                R.xml.devicesettings_polar_continuous_hr,
                R.xml.devicesettings_inactivity_noshed,
                R.xml.devicesettings_timeformat,
        };
    }

    @Override
    public DeviceKind getDeviceKind(@NonNull final GBDevice device) {
        return DeviceKind.WATCH;
    }
}
