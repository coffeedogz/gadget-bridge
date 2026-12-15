/*  Copyright (C) 2026 NTeditor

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointDevice;
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public class OppoMultipointDevicesEvent extends GBDeviceEvent {
    private final List<MultipointDevice> devices;

    public OppoMultipointDevicesEvent(@NonNull final List<MultipointDevice> devices) {
        this.devices = new ArrayList<>(devices);
    }

    public List<MultipointDevice> getDevices() {
        return devices;
    }

    @Override
    public void evaluate(@NonNull final Context context, @NonNull final GBDevice device) {
        final Intent intent = new Intent(MultipointPairingActivity.ACTION_MULTIPOINT_DEVICE_LIST);
        intent.putExtra(GBDevice.EXTRA_DEVICE, device);
        intent.putParcelableArrayListExtra(
            MultipointPairingActivity.EXTRA_DEVICE_LIST,
            new ArrayList<>(devices));
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
    }
}
