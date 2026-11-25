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

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCardAction;
import nodomain.freeyourgadget.gadgetbridge.devices.InstallHandler;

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

    // ---- routes ----

    @Override
    public InstallHandler findInstallHandler(final Uri uri, final Bundle options,
                                            final Context context) {
        final PolarGpxRouteInstallHandler handler = new PolarGpxRouteInstallHandler(uri, context);
        return handler.isValid() ? handler : null;
    }

    @Override
    public List<DeviceCardAction> getCustomActions() {
        return Collections.singletonList(manageRoutesAction());
    }

    private DeviceCardAction manageRoutesAction() {
        return DeviceCardAction.forActivity(R.drawable.ic_map,
                R.string.polar_routes_title, PolarRoutesActivity.class);
    }
}
