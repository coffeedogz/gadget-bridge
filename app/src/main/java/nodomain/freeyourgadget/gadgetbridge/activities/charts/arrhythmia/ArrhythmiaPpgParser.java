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
package nodomain.freeyourgadget.gadgetbridge.activities.charts.arrhythmia;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

/**
 * Decodes the summary block of a pulse wave arrhythmia sequence record.
 *
 * The summary is a TLV tree. Each field is a container holding:
 * tag 3 = field id, tag 4 = value format, tag 5 = value bytes.
 */
public final class ArrhythmiaPpgParser {
    private static final int TAG_FIELD_ID = 0x03;
    private static final int TAG_FIELD_VALUE = 0x05;

    public static final int FIELD_WAVE_CLASS = 700004095;
    public static final int FIELD_RRI_ARRAY = 700004616;
    public static final int FIELD_RRI_ARRAY_LEN = 700004347;
    public static final int FIELD_FIRST_VALLEY = 700004809;
    public static final int FIELD_ACC_STATUS = 700004667;

    private ArrhythmiaPpgParser() {
    }

    public static class PpgData {
        /** Size of one raw waveform block: 2 int headers + 5 samples. */
        private static final int DETAIL_BLOCK_SIZE = 28;
        private static final int DETAIL_BLOCK_SAMPLES = 5;

        private byte[] rriArray;
        private byte[] waveClass;
        private int rriArrayLen;
        private int firstValley;
        private String accStatus;
        private byte[] details;

        public byte[] getRriArray() {
            return rriArray;
        }

        public byte[] getWaveClass() {
            return waveClass;
        }

        public int getRriArrayLen() {
            return rriArrayLen;
        }

        public int getFirstValley() {
            return firstValley;
        }

        @Nullable
        public String getAccStatus() {
            return accStatus;
        }

        @Nullable
        public byte[] getDetails() {
            return details;
        }

        /**
         * Raw waveform samples from the details block. Each 28 byte block holds
         * a timestamp, a constant and 5 little endian 32 bit samples.
         */
        @NonNull
        public int[] getWaveSamples() {
            if (details == null || details.length < DETAIL_BLOCK_SIZE) {
                return new int[0];
            }
            final int blocks = details.length / DETAIL_BLOCK_SIZE;
            final int[] samples = new int[blocks * DETAIL_BLOCK_SAMPLES];
            int out = 0;
            for (int block = 0; block < blocks; block++) {
                final int offset = block * DETAIL_BLOCK_SIZE + 8;
                for (int i = 0; i < DETAIL_BLOCK_SAMPLES; i++) {
                    final int p = offset + i * 4;
                    samples[out++] = (details[p] & 0xff)
                            | ((details[p + 1] & 0xff) << 8)
                            | ((details[p + 2] & 0xff) << 16)
                            | ((details[p + 3] & 0xff) << 24);
                }
            }
            return samples;
        }

        /**
         * R-R intervals in milliseconds, as little endian 16 bit values.
         */
        @NonNull
        public int[] getRriMillis() {
            if (rriArray == null) {
                return new int[0];
            }
            final int count = rriArrayLen > 0 ? Math.min(rriArrayLen, rriArray.length / 2) : rriArray.length / 2;
            final int[] values = new int[count];
            for (int i = 0; i < count; i++) {
                values[i] = (rriArray[i * 2] & 0xff) | ((rriArray[i * 2 + 1] & 0xff) << 8);
            }
            return values;
        }

        public boolean hasData() {
            return rriArray != null && rriArray.length > 0;
        }
    }

    @NonNull
    public static PpgData fromStored(@Nullable final byte[] rriArray,
                                     @Nullable final byte[] waveClass,
                                     final int rriArrayLen,
                                     final int firstValley,
                                     @Nullable final String accStatus,
                                     @Nullable final byte[] details) {
        final PpgData data = new PpgData();
        data.rriArray = rriArray;
        data.waveClass = waveClass;
        data.rriArrayLen = rriArrayLen;
        data.firstValley = firstValley;
        data.accStatus = accStatus;
        data.details = details;
        return data;
    }

    @Nullable
    public static PpgData parseSummary(@Nullable final byte[] summary) {
        if (summary == null || summary.length == 0) {
            return null;
        }
        final HuaweiTLV tlv;
        try {
            tlv = new HuaweiTLV().parse(summary);
        } catch (final Exception e) {
            return null;
        }
        if (tlv == null) {
            return null;
        }

        final List<HuaweiTLV> fields = new ArrayList<>();
        collectFieldContainers(tlv, fields, 0);

        if (fields.isEmpty()) {
            return null;
        }

        final PpgData data = new PpgData();
        boolean found = false;
        for (final HuaweiTLV field : fields) {
            if (!field.contains(TAG_FIELD_ID) || !field.contains(TAG_FIELD_VALUE)) {
                continue;
            }
            final int fieldId;
            final byte[] value;
            try {
                fieldId = field.getInteger(TAG_FIELD_ID);
                value = field.getBytes(TAG_FIELD_VALUE);
            } catch (final Exception e) {
                continue;
            }
            switch (fieldId) {
                case FIELD_RRI_ARRAY:
                    data.rriArray = value;
                    found = true;
                    break;
                case FIELD_WAVE_CLASS:
                    data.waveClass = value;
                    break;
                case FIELD_RRI_ARRAY_LEN:
                    data.rriArrayLen = toInt(value);
                    break;
                case FIELD_FIRST_VALLEY:
                    data.firstValley = toInt(value);
                    break;
                case FIELD_ACC_STATUS:
                    data.accStatus = value == null ? null : new String(value, StandardCharsets.UTF_8);
                    break;
                default:
                    break;
            }
        }
        return found ? data : null;
    }

    private static void collectFieldContainers(final HuaweiTLV tlv, final List<HuaweiTLV> out, final int depth) {
        if (depth > 4) {
            return;
        }
        for (final HuaweiTLV child : tlv.getAllContainerObjects()) {
            if (child.contains(TAG_FIELD_ID)) {
                out.add(child);
            } else {
                collectFieldContainers(child, out, depth + 1);
            }
        }
    }

    private static int toInt(@Nullable final byte[] value) {
        if (value == null || value.length == 0) {
            return 0;
        }
        int result = 0;
        for (final byte b : value) {
            result = (result << 8) | (b & 0xff);
        }
        return result;
    }
}
