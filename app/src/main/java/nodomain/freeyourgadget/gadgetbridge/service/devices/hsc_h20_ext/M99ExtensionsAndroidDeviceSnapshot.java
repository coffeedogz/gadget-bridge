/*  Copyright (C) 2026 Freeyourgadget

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;

/**
 * [OSSERVAZIONE] Snapshot Android dei device GB: solo lettura da DeviceManager, nessun intent,
 * nessun servizio avviato, nessuna connect().
 */
public final class M99ExtensionsAndroidDeviceSnapshot
        implements M99ExtensionsProductionH20Presence.DeviceSnapshot {

    @Override
    public List<String> connectedAddresses() {
        final List<GBDevice> devices = GBApplication.app().getDeviceManager().getDevices();
        final List<String> addresses = new ArrayList<>();
        for (final GBDevice device : devices) {
            if (device != null && device.isConnected()) {
                addresses.add(device.getAddress());
            }
        }
        return addresses;
    }

    @Override
    public boolean isH20(final String address) {
        if (address == null) {
            return false;
        }
        for (final GBDevice device : GBApplication.app().getDeviceManager().getDevices()) {
            if (device != null && address.equals(device.getAddress())) {
                return device.getType() == DeviceType.HSC_H20;
            }
        }
        return false;
    }
}
