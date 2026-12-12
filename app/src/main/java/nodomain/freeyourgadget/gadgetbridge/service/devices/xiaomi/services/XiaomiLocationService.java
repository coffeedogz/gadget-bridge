/*  Copyright (C) 2026 Cleo Menezes Jr.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import android.location.Location;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.LocationInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.PhoneLocation;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;
import nodomain.freeyourgadget.gadgetbridge.webview.CurrentPosition;

public class XiaomiLocationService extends AbstractXiaomiService {
    private static final Logger LOG = LoggerFactory.getLogger(XiaomiLocationService.class);

    public static final int COMMAND_TYPE = 16;

    private static final int CMD_LOCATION_SEND = 2;
    private static final int CMD_LOCATION_REQUEST = 3;

    public XiaomiLocationService(final XiaomiSupport support) {
        super(support);
    }

    @Override
    public void handleCommand(final XiaomiProto.Command cmd) {
        switch (cmd.getSubtype()) {
            case CMD_LOCATION_REQUEST:
                handleLocationRequest();
                return;
        }

        LOG.warn("Unknown location command {}", cmd.getSubtype());
    }

    private void handleLocationRequest() {
        final CurrentPosition currentPosition = new CurrentPosition();
        final Location location = currentPosition.getLastKnownLocation();

        if (location.getLatitude() == 0 && location.getLongitude() == 0) {
            LOG.debug("Got location request, but no location is available");
            return;
        }

        if (currentPosition.isFromPreferences() &&
                GBApplication.getPrefs().getBoolean("use_updated_location_if_available", false)) {
            LOG.debug("Got location request, but no fresh location is available");
            return;
        }

        LOG.debug("Got location request, sending location");

        final long timeMillis = location.getTime() > 0 ? location.getTime() : System.currentTimeMillis();

        final PhoneLocation.Builder phoneLocation = PhoneLocation.newBuilder()
                .setTimestamp((int) (timeMillis / 1000L))
                .setLongitude(location.getLongitude())
                .setLatitude(location.getLatitude());

        if (location.hasAltitude()) {
            phoneLocation.setAltitude(location.getAltitude());
        }

        getSupport().sendCommand(
                "send location",
                XiaomiProto.Command.newBuilder()
                        .setType(COMMAND_TYPE)
                        .setSubtype(CMD_LOCATION_SEND)
                        .setLocationInfo(LocationInfo.newBuilder().setPhoneLocation(phoneLocation))
                        .build()
        );
    }
}
