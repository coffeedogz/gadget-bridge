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
package nodomain.freeyourgadget.gadgetbridge.activities.charts;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;

class ArrhythmiaListAdapter extends RecyclerView.Adapter<ArrhythmiaListAdapter.RecordViewHolder> {
    private final Context context;
    private List<HuaweiArrhythmiaFragment.ArrhythmiaRecord> records = new ArrayList<>();

    ArrhythmiaListAdapter(final Context context) {
        this.context = context;
    }

    @SuppressWarnings("NotifyDataSetChanged")
    void setRecords(final List<HuaweiArrhythmiaFragment.ArrhythmiaRecord> records) {
        this.records = records;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public RecordViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType) {
        final View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_workout_row, parent, false);
        return new RecordViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull final RecordViewHolder holder, final int position) {
        final HuaweiArrhythmiaFragment.ArrhythmiaRecord record = records.get(position);

        holder.icon.setImageResource(R.drawable.ic_heart);
        holder.icon.setImageTintList(ColorStateList.valueOf(arrhythmiaColor(record.getIrregularHeartbeat())));

        holder.name.setText(arrhythmiaTypeName(record.getIrregularHeartbeat()));
        holder.subtitle.setText(record.getMeasureType() == 0
                ? R.string.huawei_arrhythmia_measure_automatic
                : R.string.huawei_arrhythmia_measure_manual);

        final Date date = new Date(record.getTimestamp());
        final Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        holder.date.setText(DateTimeUtils.formatDate(date));
        holder.time.setText(DateTimeUtils.formatTime(calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE)));

        holder.separator.setVisibility(position == records.size() - 1 ? View.GONE : View.VISIBLE);
    }

    @Override
    public int getItemCount() {
        return records.size();
    }

    private String arrhythmiaTypeName(final int value) {
        switch (value) {
            case 1:
                return context.getString(R.string.huawei_arrhythmia_type_normal);
            case 2:
                return context.getString(R.string.huawei_arrhythmia_type_premature_beat_suspected);
            case 3:
                return context.getString(R.string.huawei_arrhythmia_type_afib_suspected);
            case 4:
                return context.getString(R.string.huawei_arrhythmia_type_afib_risk);
            case 5:
                return context.getString(R.string.huawei_arrhythmia_type_premature_beat_risk);
            default:
                return String.format(Locale.getDefault(), context.getString(R.string.huawei_arrhythmia_type_unknown), value);
        }
    }

    @ColorInt
    private int arrhythmiaColor(final int value) {
        switch (value) {
            case 2:
            case 5:
                return ContextCompat.getColor(context, R.color.huawei_arrhythmia_warning);
            case 3:
            case 4:
                return ContextCompat.getColor(context, R.color.huawei_arrhythmia_alert);
            default:
                return ContextCompat.getColor(context, R.color.huawei_arrhythmia_normal);
        }
    }

    static class RecordViewHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView subtitle;
        final TextView date;
        final TextView time;
        final View separator;

        RecordViewHolder(@NonNull final View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.workout_row_icon);
            name = itemView.findViewById(R.id.workout_row_name);
            subtitle = itemView.findViewById(R.id.workout_row_subtitle);
            date = itemView.findViewById(R.id.workout_row_date);
            time = itemView.findViewById(R.id.workout_row_time);
            separator = itemView.findViewById(R.id.workout_row_separator);
        }
    }
}
