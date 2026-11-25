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

import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;

/**
 * Polar Grit X2 Pro watch.
 */
public class PolarGritX2ProCoordinator extends AbstractPolarPftpCoordinator {
    @Override
    protected Pattern getSupportedDeviceName() {
        return Pattern.compile("^Polar Grit X2 Pro [0-9A-F]{8}$");
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_polar_grit_x2_pro;
    }
}
