/*  Copyright (C) 2024 José Rebelo
    Copyright (C) 2026 NTeditor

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

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;

public class BatteryModule extends AbstractModule {
    private static final Logger LOG = LoggerFactory.getLogger(BatteryModule.class);

    public BatteryModule(@NonNull final Context context) {
        super(context);
    }

    @NonNull
    @Override
    public Set<OppoCommand> commands() {
        return EnumSet.of(OppoCommand.BATTERY_RET);
    }

    @NonNull
    @Override
    public List<GBDeviceEvent> decode(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return List.of();
        }

        final List<GBDeviceEvent> events = new ArrayList<>();
        events.addAll(decodeRet(payload));
        return events;
    }

    @NonNull
    public OppoMessage encodeReq() {
        return new OppoMessage(OppoCommand.BATTERY_REQ, new byte[0]);
    }

    @NonNull
    public List<GBDeviceEventBatteryInfo> decodeRet(@NonNull final byte[] payload) {
        final List<GBDeviceEventBatteryInfo> events = new ArrayList<>();

        if (payload.length < 2) {
            LOG.warn("Unexpected battery ret payload length {}, expected >=2", payload.length);
            return events;
        }

        for (int i = 2; i + 1 < payload.length; i += 2) {
            if ((payload[i] & 0xff) == 0xff) {
                continue;
            }
            final int batteryIndex = payload[i] - 1;
            if (batteryIndex < 0 || batteryIndex > 2) {
                LOG.error("Unknown battery index {}", payload[i]);
                break;
            }

            final int batteryLevel = payload[i + 1] & 0x7f;
            if (batteryIndex == 2 && batteryLevel == 0) {
                continue;
            }
            final BatteryState batteryState = (payload[i + 1] & 0x80) != 0 ? BatteryState.BATTERY_CHARGING
                : BatteryState.BATTERY_NORMAL;

            LOG.debug("Got battery {}: {}%, {}", batteryIndex, batteryLevel, batteryState);

            final GBDeviceEventBatteryInfo eventBatteryInfo = new GBDeviceEventBatteryInfo();
            eventBatteryInfo.batteryIndex = batteryIndex;
            eventBatteryInfo.level = batteryLevel;
            eventBatteryInfo.state = batteryState;
            events.add(eventBatteryInfo);
        }

        final List<Integer> processedBatteries = events.stream()
            .map(event -> event.batteryIndex)
            .toList();

        for (int i = 0; i < 3; i++) {
            if (processedBatteries.contains(i)) {
                continue;
            }

            final GBDeviceEventBatteryInfo eventBatteryInfo = new GBDeviceEventBatteryInfo();
            eventBatteryInfo.batteryIndex = i;
            eventBatteryInfo.level = -1;
            eventBatteryInfo.state = BatteryState.UNKNOWN;
            events.add(eventBatteryInfo);
        }

        return events;
    }
}
