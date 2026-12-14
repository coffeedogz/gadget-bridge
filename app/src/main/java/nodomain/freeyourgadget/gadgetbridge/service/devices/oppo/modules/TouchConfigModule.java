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
import java.nio.ByteOrder;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.oppo.OppoHeadphonesPreferences;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.OppoUtils;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigSide;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigValue;

public class TouchConfigModule extends AbstractModule {
    private static final Logger LOG = LoggerFactory.getLogger(TouchConfigModule.class);

    public TouchConfigModule(@NonNull final Context context) {
        super(context);
    }

    @NonNull
    @Override
    public Set<OppoCommand> commands() {
        return EnumSet.of(
            OppoCommand.TOUCH_CONFIG_ACK,
            OppoCommand.TOUCH_CONFIG_RET);
    }

    @NonNull
    @Override
    public List<GBDeviceEvent> decode(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        return switch (command) {
            case TOUCH_CONFIG_ACK -> ack(command, payload);
            case TOUCH_CONFIG_RET -> validateZeroByte(command, payload)
                ? List.of(decodeRet(payload))
                : List.of();
            default -> List.of();
        };
    }

    @NonNull
    public OppoMessage encodeReq() {
        return new OppoMessage(OppoCommand.TOUCH_CONFIG_REQ, new byte[]{0x02, 0x03, 0x01});
    }

    @NonNull
    public OppoMessage encodeSet(@NonNull final TouchConfigSide side,
                                 @NonNull final TouchConfigType type,
                                 @NonNull final TouchConfigValue value) {
        final ByteBuffer buf = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN);
        buf.put((byte) 0x01);
        buf.put((byte) side.getCode());
        buf.putShort((short) type.getCode());
        buf.put((byte) value.getCode());

        LOG.debug("Send {} {} = {}", side, type, value);
        return new OppoMessage(OppoCommand.TOUCH_CONFIG_SET, buf.array());
    }

    @NonNull
    public GBDeviceEventUpdatePreferences decodeRet(@NonNull final byte[] payload) {
        final GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();

        if ((payload.length - 2) % 4 != 0) {
            LOG.warn("Unexpected touch config ret payload size {}", payload.length);
            return eventUpdatePreferences;
        }

        for (int i = 2; i < payload.length; i += 4) {
            final int sideCode = payload[i] & 0xff;
            final int typeCode = BLETypeConversions.toUint16(payload, i + 1);
            final int valueCode = payload[i + 3] & 0xff;
            final TouchConfigSide side = TouchConfigSide.fromCode(sideCode);
            final TouchConfigType type = TouchConfigType.fromCode(typeCode);
            final TouchConfigValue value = TouchConfigValue.fromCode(valueCode);

            if (side == null) {
                LOG.warn("Unknown touch side code 0x{}", OppoUtils.numberToHex(sideCode, 2));
                continue;
            }
            if (type == null) {
                LOG.warn("Unknown touch type code 0x{}", OppoUtils.numberToHex(typeCode, 4));
                continue;
            }
            if (value == null) {
                LOG.warn("Unknown touch value code 0x{}", OppoUtils.numberToHex(valueCode, 2));
                continue;
            }

            LOG.debug("Got touch config for {} {} = {}", side, type, value);

            eventUpdatePreferences.withPreference(
                OppoHeadphonesPreferences.getTouchKey(side, type),
                value.name().toLowerCase(Locale.ROOT));
        }

        return eventUpdatePreferences;
    }
}
