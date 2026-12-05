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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.p2p.dictionarysync;

import android.content.Context;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaSample;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.p2p.HuaweiP2PDataDictionarySyncService;

/**
 * Pulse wave arrhythmia history.
 *
 * The watch exposes the history as the ARRHYTHMIA_RESULT dictionary class
 * (500007), with the following fields:
 *  - saveTime              500007278
 *  - measureType           500007088
 *  - ppgIrregularHeartbeat 2200
 */
public class HuaweiDictionarySyncArrhythmia implements HuaweiDictionarySyncInterface {
    private final Logger LOG = LoggerFactory.getLogger(HuaweiDictionarySyncArrhythmia.class);

    public static final int ARRHYTHMIA_CLASS = 500007;
    public static final int PPG_IRREGULAR_HEARTBEAT = 2200;
    public static final int MEASURE_TYPE = 500007088;
    public static final int SAVE_TIME = 500007278;

    @Override
    public int getDataClass() {
        return ARRHYTHMIA_CLASS;
    }

    @Override
    public boolean supports(HuaweiState state) {
        return state.supportsArrhythmia();
    }

    @Override
    public long getLastDataSyncTimestamp(GBDevice gbDevice) {
        try (DBHandler db = GBApplication.acquireDB()) {
            HuaweiArrhythmiaSampleProvider provider = new HuaweiArrhythmiaSampleProvider(gbDevice, db.getDaoSession());
            return provider.getLastFetchTimestamp();
        } catch (Exception e) {
            LOG.warn("Exception for getting arrhythmia start time", e);
        }
        return 0;
    }

    @Override
    public void handleData(Context context, GBDevice gbDevice, List<HuaweiP2PDataDictionarySyncService.DictData> dictData) {
        List<HuaweiArrhythmiaSample> samples = new ArrayList<>();
        for (HuaweiP2PDataDictionarySyncService.DictData dt : dictData) {
            long timestamp = dt.getStartTimestamp();
            long lastTime = Math.max(dt.getEndTimestamp(), dt.getModifyTimestamp());
            Integer measureType = null;
            Integer irregularHeartbeat = null;
            Long saveTime = null;

            for (HuaweiP2PDataDictionarySyncService.DictData.DictDataValue val : dt.getData()) {
                LOG.info("Arrhythmia value: dataType={} tag={} raw={}",
                        val.getDataType(), val.getTag(), bytesToHex(val.getValue()));
                switch (val.getDataType()) {
                    case PPG_IRREGULAR_HEARTBEAT:
                        irregularHeartbeat = (int) valueToLong(val.getValue());
                        break;
                    case MEASURE_TYPE:
                        measureType = (int) valueToLong(val.getValue());
                        break;
                    case SAVE_TIME:
                        saveTime = valueToLong(val.getValue());
                        break;
                    default:
                        LOG.info("Arrhythmia unknown data type: {}", val.getDataType());
                        break;
                }
            }

            if (timestamp <= 0 && saveTime != null && saveTime > 0) {
                timestamp = normalizeTimestamp(saveTime);
            }
            if (timestamp <= 0) {
                LOG.info("Arrhythmia record without timestamp, skipping");
                continue;
            }
            if (lastTime <= 0) {
                lastTime = timestamp;
            }
            if (irregularHeartbeat == null) {
                LOG.info("Arrhythmia record without ppgIrregularHeartbeat, skipping");
                continue;
            }

            LOG.info("Arrhythmia sample: timestamp={} lastTime={} measureType={} irregularHeartbeat={} ({})",
                    timestamp, lastTime, measureType, irregularHeartbeat,
                    irregularHeartbeatTypeName(irregularHeartbeat));

            HuaweiArrhythmiaSample sample = new HuaweiArrhythmiaSample();
            sample.setTimestamp(timestamp);
            sample.setLastTimestamp(lastTime);
            sample.setMeasureType(measureType != null ? measureType : 0);
            sample.setIrregularHeartbeat(irregularHeartbeat);
            samples.add(sample);
        }

        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            new HuaweiArrhythmiaSampleProvider(gbDevice, session).persistSamples(samples, context);
        } catch (Exception e) {
            LOG.error("Cannot save arrhythmia samples, continue", e);
        }
    }

    /**
     * ppgIrregularHeartbeat values:
     * 1 normal, 2 premature beat suspected, 3 atrial fibrillation suspected,
     * 4 atrial fibrillation risk/suspected, 5 premature beat risk/suspected.
     */
    private static String irregularHeartbeatTypeName(int value) {
        switch (value) {
            case 1:
                return "normal";
            case 2:
                return "premature beat suspected";
            case 3:
                return "atrial fibrillation suspected";
            case 4:
                return "atrial fibrillation risk/suspected";
            case 5:
                return "premature beat risk/suspected";
            default:
                return "unknown(" + value + ")";
        }
    }

    private static long normalizeTimestamp(long value) {
        // Health data timestamps are in milliseconds; tolerate seconds as well.
        if (value > 0 && value < 100000000000L) {
            return value * 1000L;
        }
        return value;
    }

    /**
     * Huawei dictionary values are sent as IEEE doubles (8 bytes) or floats
     * (4 bytes), as observed on a Watch GT 6: saveTime=0x41DAC4FBB0800000
     * (= 1796468418.0), measureType and ppgIrregularHeartbeat both
     * 0x3FF0000000000000 (= 1.0). We still fall back to integers for short
     * values or if the floating point interpretation is not plausible.
     */
    private static long valueToLong(byte[] value) {
        if (value == null || value.length == 0) {
            return 0;
        }
        ByteBuffer intBuffer = ByteBuffer.wrap(value).order(ByteOrder.BIG_ENDIAN);
        ByteBuffer floatBuffer = ByteBuffer.wrap(value).order(ByteOrder.BIG_ENDIAN);
        switch (value.length) {
            case 1:
                return value[0] & 0xffL;
            case 2:
                return intBuffer.getShort() & 0xffffL;
            case 4: {
                float asFloat = floatBuffer.getFloat();
                if (Float.isFinite(asFloat) && asFloat >= 0 && asFloat <= 10000000f) {
                    return Math.round(asFloat);
                }
                return intBuffer.getInt() & 0xffffffffL;
            }
            case 8: {
                double asDouble = floatBuffer.getDouble();
                if (Double.isFinite(asDouble) && asDouble >= 0 && asDouble < 1000000000000000d) {
                    return Math.round(asDouble);
                }
                return intBuffer.getLong();
            }
            default:
                return 0;
        }
    }

    private static String bytesToHex(byte[] bytes) {
        if (bytes == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
