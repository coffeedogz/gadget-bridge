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

import android.content.Context;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import nodomain.freeyourgadget.gadgetbridge.R;

public enum ArrhythmiaType {
    NORMAL(1, R.string.huawei_arrhythmia_type_normal, R.color.huawei_arrhythmia_normal, 0),
    PREMATURE_BEAT_RISK(5, R.string.huawei_arrhythmia_type_premature_beat_risk, R.color.huawei_arrhythmia_severity_1, 1),
    AFIB_RISK(4, R.string.huawei_arrhythmia_type_afib_risk, R.color.huawei_arrhythmia_severity_2, 2),
    PREMATURE_BEAT_SUSPECTED(2, R.string.huawei_arrhythmia_type_premature_beat_suspected, R.color.huawei_arrhythmia_severity_3, 3),
    AFIB_SUSPECTED(3, R.string.huawei_arrhythmia_type_afib_suspected, R.color.huawei_arrhythmia_severity_4, 4),
    UNKNOWN(0, R.string.unknown, R.color.huawei_arrhythmia_normal, 0);

    private final int value;
    private final int labelId;
    private final int colorId;
    private final int severity;

    ArrhythmiaType(final int value, final int labelId, final int colorId, final int severity) {
        this.value = value;
        this.labelId = labelId;
        this.colorId = colorId;
        this.severity = severity;
    }

    public int getValue() {
        return value;
    }

    public int getLabelId() {
        return labelId;
    }

    public int getColorId() {
        return colorId;
    }

    /**
     * Severity as presented on the watch, from 0 (normal) to 4 (most severe):
     * 1 normal, 5 premature beat risk, 4 A-fib risk, 2 premature beat suspected, 3 A-fib suspected.
     */
    public int getSeverity() {
        return severity;
    }

    public String getLabel(final Context context) {
        return context.getString(labelId);
    }

    @ColorInt
    public int getColor(final Context context) {
        return ContextCompat.getColor(context, colorId);
    }

    public boolean isAbnormal() {
        return this != NORMAL && this != UNKNOWN;
    }

    @NonNull
    public static ArrhythmiaType fromValue(final int value) {
        for (final ArrhythmiaType type : values()) {
            if (type.value == value) {
                return type;
            }
        }
        return UNKNOWN;
    }

    /**
     * Types in the watch severity order, without the unknown placeholder.
     */
    @NonNull
    public static ArrhythmiaType[] displayTypes() {
        return new ArrhythmiaType[]{NORMAL, PREMATURE_BEAT_RISK, AFIB_RISK, PREMATURE_BEAT_SUSPECTED, AFIB_SUSPECTED};
    }
}
