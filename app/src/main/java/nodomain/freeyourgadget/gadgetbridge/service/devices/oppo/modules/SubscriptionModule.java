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

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.oppo.OppoHeadphonesPreferences;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.OppoUtils;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.SubscriptionType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoEarbudsStatusEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoMultipointDevicesEvent;

public class SubscriptionModule extends AbstractModule {
    private static final Logger LOG = LoggerFactory.getLogger(SubscriptionModule.class);

    private final BatteryModule batteryModule;
    private final EarbudsStatusModule earbudsStatusModule;
    private final AncConfigModule ancConfigModule;
    private final MultipointDevicesModule multipointDevicesModule;

    public SubscriptionModule(@NonNull final Context context,
                              @NonNull final BatteryModule batteryModule,
                              @NonNull final EarbudsStatusModule earbudsStatusModule,
                              @NonNull final AncConfigModule ancConfigModule,
                              @NonNull final MultipointDevicesModule multipointDevicesModule) {
        super(context);
        this.batteryModule = batteryModule;
        this.earbudsStatusModule = earbudsStatusModule;
        this.ancConfigModule = ancConfigModule;
        this.multipointDevicesModule = multipointDevicesModule;
    }

    @NonNull
    @Override
    public Set<OppoCommand> commands() {
        return EnumSet.of(
            OppoCommand.SUBSCRIPTION_ACK,
            OppoCommand.SUBSCRIPTION_RET);
    }

    @NonNull
    @Override
    public List<GBDeviceEvent> decode(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        return switch (command) {
            case SUBSCRIPTION_ACK -> ack(command, payload);
            case SUBSCRIPTION_RET -> decodeRet(payload);
            default -> List.of();
        };
    }

    @NonNull
    public OppoMessage encodeSet(@NonNull final Collection<SubscriptionType> types) {
        final ByteBuffer buf = ByteBuffer.allocate(1 + types.size());
        buf.put((byte) 0x09);
        for (SubscriptionType type : types) {
            buf.put((byte) type.getCode());
        }

        return new OppoMessage(OppoCommand.SUBSCRIPTION_SET, buf.array());
    }

    @NonNull
    public List<GBDeviceEvent> decodeRet(@NonNull final byte[] payload) {
        final List<GBDeviceEvent> events = new ArrayList<>();

        if (payload.length < 1) {
            LOG.warn("Unexpected empty subscription payload");
            return events;
        }

        final int typeCode = payload[0] & 0xFF;
        final SubscriptionType type = SubscriptionType.fromCode(typeCode);
        if (type == null) {
            LOG.warn("Unknown subcription type 0x{}", OppoUtils.numberToHex(typeCode, 2));
            return events;
        }

        switch (type) {
            case BATTERY -> events.addAll(batteryModule.decodeRet(payload));
            case EARBUDS_STATUS -> events.add(
                new OppoEarbudsStatusEvent(earbudsStatusModule.decodeRet(payload)));
            case GAME_MODE -> {
                if (payload.length != 2) {
                    LOG.warn("Unexpected payload remaining: {}, expected 1", payload.length - 1);
                    return events;
                }
                final boolean isEnabled = ((payload[1] & 0xFF) == 0x01);
                LOG.debug("Got misc config for GAME_MODE = {}", isEnabled);
                events.add(new GBDeviceEventUpdatePreferences(
                    OppoHeadphonesPreferences.GAME_MODE,
                    isEnabled));
            }
            case ANC_SELECTOR -> events.add(ancConfigModule.decodeRet(payload));
            case MULTIPOINT -> events.add(
                new OppoMultipointDevicesEvent(multipointDevicesModule.decodeRet(payload)));
            default -> LOG.warn("Unhandled subscription type {}", type);
        }

        return events;
    }
}
