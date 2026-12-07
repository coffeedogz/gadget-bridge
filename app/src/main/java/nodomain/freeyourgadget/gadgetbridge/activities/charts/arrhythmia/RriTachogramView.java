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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;

import nodomain.freeyourgadget.gadgetbridge.R;

/**
 * Minimal R-R interval tachogram: one point per heartbeat, the y axis being
 * the interval in milliseconds.
 */
public class RriTachogramView extends View {
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int[] values = new int[0];

    public RriTachogramView(final Context context) {
        this(context, null);
    }

    public RriTachogramView(final Context context, @Nullable final AttributeSet attrs) {
        super(context, attrs);
        final int textColor = MaterialColors.getColor(this, R.attr.textColorSecondary);
        final int color = MaterialColors.getColor(this, R.attr.textColorPrimary);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(1.5f));
        linePaint.setColor(color);

        pointPaint.setStyle(Paint.Style.FILL);
        pointPaint.setColor(color);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dp(0.5f));
        gridPaint.setColor(ColorUtils.setAlphaComponent(textColor, 60));
    }

    public void setValues(@Nullable final int[] values) {
        this.values = values != null ? values : new int[0];
        invalidate();
    }

    public void setColor(@ColorInt final int color) {
        linePaint.setColor(color);
        pointPaint.setColor(color);
        invalidate();
    }

    private float dp(final float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    @Override
    protected void onDraw(final Canvas canvas) {
        super.onDraw(canvas);
        if (values.length < 2) {
            return;
        }

        final float left = getPaddingLeft();
        final float top = getPaddingTop();
        final float right = getWidth() - getPaddingRight();
        final float bottom = getHeight() - getPaddingBottom();
        if (right <= left || bottom <= top) {
            return;
        }

        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (final int value : values) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        // Keep a minimum span so a flat signal is not drawn as a single line
        if (max - min < 100) {
            final int center = (max + min) / 2;
            min = center - 50;
            max = center + 50;
        }
        final float range = max - min;

        for (int i = 0; i <= 2; i++) {
            final float y = top + (bottom - top) * i / 2f;
            canvas.drawLine(left, y, right, y, gridPaint);
        }

        final Path path = new Path();
        for (int i = 0; i < values.length; i++) {
            final float x = left + (right - left) * i / (values.length - 1f);
            final float y = bottom - (bottom - top) * (values[i] - min) / range;
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        canvas.drawPath(path, linePaint);

        if (values.length <= 120) {
            for (int i = 0; i < values.length; i++) {
                final float x = left + (right - left) * i / (values.length - 1f);
                final float y = bottom - (bottom - top) * (values[i] - min) / range;
                canvas.drawCircle(x, y, dp(1.5f), pointPaint);
            }
        }
    }
}
