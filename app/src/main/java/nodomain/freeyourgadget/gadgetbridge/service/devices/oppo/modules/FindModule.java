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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules;

import android.content.Context;

import androidx.annotation.NonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.OppoUtils;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;

public class FindModule extends AbstractModule {
    private static final Logger LOG = LoggerFactory.getLogger(FindModule.class);

    public FindModule(@NonNull final Context context) {
        super(context);
    }

    @NonNull
    public OppoMessage encodeFindDevice(final boolean start) {
        return new OppoMessage(
            OppoCommand.FIND_DEVICE_REQ,
            new byte[]{(byte) (start ? 0x01 : 0x00)});
    }

    @NonNull
    public GBDeviceEventFindPhone decodeRet(@NonNull final byte[] payload) {
        final GBDeviceEventFindPhone event = new GBDeviceEventFindPhone();

        if (payload.length < 1) {
            LOG.warn("Unexpected empty payload for FIND_PHONE");
            return event;
        }

        final int eventCode = payload[0];
        if (eventCode == 0x05) {
            event.event = GBDeviceEventFindPhone.Event.START;
        } else if (eventCode == 0x06) {
            event.event = GBDeviceEventFindPhone.Event.STOP;
        } else {
            LOG.warn("Unexpected byte 0x{} for FIND_PHONE", OppoUtils.numberToHex(eventCode, 2));
        }

        return event;
    }
}
