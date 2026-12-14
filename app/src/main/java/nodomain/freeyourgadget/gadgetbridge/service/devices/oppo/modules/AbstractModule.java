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

import androidx.annotation.NonNull;
import android.content.Context;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.OppoUtils;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;

public abstract class AbstractModule implements OppoModule {
    private static final Logger LOG = LoggerFactory.getLogger(AbstractModule.class);
    private Context mContext;

    public AbstractModule(@NonNull final Context context) {
        mContext = context;
    }

    @NonNull
    protected Context getContext() {
        return mContext;
    }

    @NonNull
    protected List<GBDeviceEvent> ack(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return List.of();
        }

        LOG.debug("Got {}", command);
        return List.of();
    }

    protected boolean validateZeroByte(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (payload.length < 1) {
            LOG.warn("Unexpected empty payload for {}", command);
            return false;
        }

        final int zero = payload[0];
        if (zero != 0) {
            LOG.warn("Unexpected non-zero byte 0x{} for {}", OppoUtils.numberToHex(zero, 2), command);
            return false;
        }

        return true;
    }
}
