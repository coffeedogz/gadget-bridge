/*  Copyright (C) 2026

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.shokz;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.btbr.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.serial.AbstractHeadphoneSerialDeviceSupportV2;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

public class ShokzOpenRunProSupport extends AbstractHeadphoneSerialDeviceSupportV2<ShokzOpenRunProProtocol> {
    private static final Logger LOG = LoggerFactory.getLogger(ShokzOpenRunProSupport.class);

    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");

    public static final String PREF_BATTERY_STATUS = "pref_shokz_orp_battery_status";
    public static final String PREF_UNKNOWN_7004 = "pref_shokz_orp_unknown_7004";
    public static final String PREF_UNKNOWN_7006 = "pref_shokz_orp_unknown_7006";
    public static final String PREF_UNKNOWN_7007 = "pref_shokz_orp_unknown_7007";
    public static final String PREF_UNKNOWN_7009 = "pref_shokz_orp_unknown_7009";
    public static final String PREF_UNKNOWN_700D = "pref_shokz_orp_unknown_700d";
    public static final String PREF_UNKNOWN_7010 = "pref_shokz_orp_unknown_7010";
    public static final String PREF_UNKNOWN_7012 = "pref_shokz_orp_unknown_7012";

    public static final String PREF_MEDIA_PLAY = "pref_shokz_orp_media_play";
    public static final String PREF_MEDIA_PAUSE = "pref_shokz_orp_media_pause";
    public static final String PREF_MEDIA_NEXT = "pref_shokz_orp_media_next";
    public static final String PREF_MEDIA_PREVIOUS = "pref_shokz_orp_media_previous";

    public static final String PREF_LANGUAGE_ENGLISH = "pref_shokz_orp_language_english";
    public static final String PREF_LANGUAGE_CHINESE = "pref_shokz_orp_language_chinese";
    public static final String PREF_LANGUAGE_JAPANESE = "pref_shokz_orp_language_japanese";
    public static final String PREF_LANGUAGE_KOREAN = "pref_shokz_orp_language_korean";

    public static final String PREF_MODE_STANDARD = "pref_shokz_orp_mode_standard";
    public static final String PREF_MODE_BOOSTER = "pref_shokz_orp_mode_booster";

    public static final String PREF_MULTIPOINT_DISABLE = "pref_shokz_orp_multipoint_disable";
    public static final String PREF_MULTIPOINT_ENABLE = "pref_shokz_orp_multipoint_enable";

    public static final String PREF_VOLUME_OFF = "pref_shokz_orp_volume_off";
    public static final String PREF_VOLUME_LOW = "pref_shokz_orp_volume_low";
    public static final String PREF_VOLUME_MEDIUM = "pref_shokz_orp_volume_medium";
    public static final String PREF_VOLUME_HIGH = "pref_shokz_orp_volume_high";
    public static final String PREF_VOLUME_MAX = "pref_shokz_orp_volume_max";

    private static final String HEX_BATTERY_STATUS = "ff010000000a0302"; // battery voltage?
    private static final String HEX_UNKNOWN_7004 = "ff010000000a7004";
    private static final String HEX_UNKNOWN_7006 = "ff010000000a7006";
    private static final String HEX_UNKNOWN_7007 = "ff010000000a7007";
    private static final String HEX_UNKNOWN_7009 = "ff010000000a7009";
    private static final String HEX_UNKNOWN_700D = "ff010000000a700d";
    private static final String HEX_UNKNOWN_7010 = "ff010000000a7010";
    private static final String HEX_UNKNOWN_7012 = "ff010000000a7012";

    private static final String HEX_MEDIA_PLAY = "ff010001000a021f44";
    private static final String HEX_MEDIA_PAUSE = "ff010001000a021f46";
    private static final String HEX_MEDIA_NEXT = "ff010001000a021f4b";
    private static final String HEX_MEDIA_PREVIOUS = "ff010001000a021f4c";

    private static final String HEX_LANGUAGE_ENGLISH = "ff010001000a700800";
    private static final String HEX_LANGUAGE_CHINESE = "ff010001000a700801";
    private static final String HEX_LANGUAGE_JAPANESE = "ff010001000a700802";
    private static final String HEX_LANGUAGE_KOREAN = "ff010001000a700803";

    private static final String HEX_MODE_STANDARD = "ff010001000a700a00";
    private static final String HEX_MODE_BOOSTER = "ff010001000a700a01";

    private static final String HEX_MULTIPOINT_DISABLE = "ff010001000a700e00";
    private static final String HEX_MULTIPOINT_ENABLE = "ff010001000a700e01";

    private static final String HEX_VOLUME_OFF = "ff010001000a701100";
    private static final String HEX_VOLUME_LOW = "ff010001000a701105";
    private static final String HEX_VOLUME_MEDIUM = "ff010001000a701108";
    private static final String HEX_VOLUME_HIGH = "ff010001000a70110b";
    private static final String HEX_VOLUME_MAX = "ff010001000a70110f";


    public ShokzOpenRunProSupport() {
        addSupportedService(SPP_UUID);
    }

    @Override
    protected ShokzOpenRunProProtocol createDeviceProtocol() {
        return new ShokzOpenRunProProtocol(getDevice());
    }

    @Override
    public void onConnectionEstablished() {
        getDevice().setUpdateState(GBDevice.State.INITIALIZED, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
    }

    @Override
    protected UUID getSupportedService() {
        return SPP_UUID;
    }

    @Override
    public void onSendConfiguration(final String config) {
        switch (config) {
            case PREF_BATTERY_STATUS:
                sendHex(HEX_BATTERY_STATUS, "battery status");
                return;
            case PREF_UNKNOWN_7004:
                sendHex(HEX_UNKNOWN_7004, "unknown 0x7004");
                return;
            case PREF_UNKNOWN_7006:
                sendHex(HEX_UNKNOWN_7006, "unknown 0x7006");
                return;
            case PREF_UNKNOWN_7007:
                sendHex(HEX_UNKNOWN_7007, "unknown 0x7007");
                return;
            case PREF_UNKNOWN_7009:
                sendHex(HEX_UNKNOWN_7009, "unknown 0x7009");
                return;
            case PREF_UNKNOWN_700D:
                sendHex(HEX_UNKNOWN_700D, "unknown 0x700d");
                return;
            case PREF_UNKNOWN_7010:
                sendHex(HEX_UNKNOWN_7010, "unknown 0x7010");
                return;
            case PREF_UNKNOWN_7012:
                sendHex(HEX_UNKNOWN_7012, "unknown 0x7012");
                return;
            case PREF_MEDIA_PLAY:
                sendHex(HEX_MEDIA_PLAY, "play");
                return;
            case PREF_MEDIA_PAUSE:
                sendHex(HEX_MEDIA_PAUSE, "pause");
                return;
            case PREF_MEDIA_NEXT:
                sendHex(HEX_MEDIA_NEXT, "next video");
                return;
            case PREF_MEDIA_PREVIOUS:
                sendHex(HEX_MEDIA_PREVIOUS, "previous video");
                return;
            case PREF_LANGUAGE_ENGLISH:
                sendHex(HEX_LANGUAGE_ENGLISH, "language English");
                return;
            case PREF_LANGUAGE_CHINESE:
                sendHex(HEX_LANGUAGE_CHINESE, "language Chinese");
                return;
            case PREF_LANGUAGE_JAPANESE:
                sendHex(HEX_LANGUAGE_JAPANESE, "language Japanese");
                return;
            case PREF_LANGUAGE_KOREAN:
                sendHex(HEX_LANGUAGE_KOREAN, "language Korean");
                return;
            case PREF_MODE_STANDARD:
                sendHex(HEX_MODE_STANDARD, "standard mode");
                return;
            case PREF_MODE_BOOSTER:
                sendHex(HEX_MODE_BOOSTER, "booster mode");
                return;
            case PREF_MULTIPOINT_DISABLE:
                sendHex(HEX_MULTIPOINT_DISABLE, "multipoint disable");
                return;
            case PREF_MULTIPOINT_ENABLE:
                sendHex(HEX_MULTIPOINT_ENABLE, "multipoint enable");
                return;
            case PREF_VOLUME_OFF:
                sendHex(HEX_VOLUME_OFF, "volume off");
                return;
            case PREF_VOLUME_LOW:
                sendHex(HEX_VOLUME_LOW, "volume low");
                return;
            case PREF_VOLUME_MEDIUM:
                sendHex(HEX_VOLUME_MEDIUM, "volume medium");
                return;
            case PREF_VOLUME_HIGH:
                sendHex(HEX_VOLUME_HIGH, "volume high");
                return;
            case PREF_VOLUME_MAX:
                sendHex(HEX_VOLUME_MAX, "volume max");
                return;
            default:
                super.onSendConfiguration(config);
        }
    }

    private void sendHex(String hex, String label) {
        if (hex == null || hex.isEmpty()) {
            LOG.warn("No hex configured for {}", label);
            return;
        }
        try {
            byte[] bytes = GB.hexStringToByteArray(hex);
            LOG.info("Sending {} ({} bytes): {}", label, bytes.length, GB.hexdump(bytes, 0, bytes.length));
            final TransactionBuilder builder = createTransactionBuilder("send " + label);
            builder.write(bytes);
            builder.queue();
        } catch (final Exception e) {
            LOG.error("Failed to send {}: {}", label, hex, e);
        }
    }
}
