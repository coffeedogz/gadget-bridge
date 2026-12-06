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
package nodomain.freeyourgadget.gadgetbridge.activities.charts.arrhythmia

import android.content.Context
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.data.PieData
import com.github.mikephil.charting.data.PieDataSet
import com.github.mikephil.charting.data.PieEntry
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartLegendView
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.StatTileData
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.addStatTileGrid
import java.util.Locale

/**
 * Shared rendering for the arrhythmia charts: donut, legend and stat tiles.
 */
object ArrhythmiaUi {

    fun typeCounts(records: List<ArrhythmiaRecord>): Map<ArrhythmiaType, Int> {
        val counts = LinkedHashMap<ArrhythmiaType, Int>()
        for (type in ArrhythmiaType.displayTypes()) {
            counts[type] = 0
        }
        for (record in records) {
            val type = record.type
            if (type != ArrhythmiaType.UNKNOWN) {
                counts[type] = (counts[type] ?: 0) + 1
            }
        }
        return counts
    }

    fun setupPieChart(context: Context, pieChart: PieChart) {
        val textColor = MaterialColors.getColor(pieChart, R.attr.textColorPrimary)
        val secondaryColor = MaterialColors.getColor(pieChart, R.attr.textColorSecondary)
        pieChart.description.isEnabled = false
        pieChart.entryLabelColor = secondaryColor
        pieChart.noDataText = ""
        pieChart.noDataTextColor = secondaryColor
        pieChart.isTouchEnabled = false
        pieChart.centerTextColor = textColor
        pieChart.centerTextSize = 18f
        pieChart.holeColor = ContextCompat.getColor(context, R.color.transparent)
        pieChart.holeRadius = 87f
        pieChart.isDrawEntryLabelsEnabled = false
        pieChart.legend.isEnabled = false
    }

    fun updatePieChart(context: Context, pieChart: PieChart, records: List<ArrhythmiaRecord>) {
        val counts = typeCounts(records)
        val entries = ArrayList<PieEntry<Nothing>>()
        val colors = ArrayList<Int>()
        for ((type, count) in counts) {
            if (count > 0) {
                entries.add(PieEntry(count.toFloat(), type.getLabel(context)))
                colors.add(type.getColor(context))
            }
        }

        if (entries.isEmpty()) {
            pieChart.clear()
            pieChart.centerText = centerText(pieChart, "-", context.getString(R.string.huawei_arrhythmia_events))
            pieChart.invalidate()
            return
        }

        val dataSet = PieDataSet(entries, "")
        dataSet.colors = colors
        dataSet.sliceSpace = 2f
        dataSet.valueTextColor = ContextCompat.getColor(context, android.R.color.transparent)
        dataSet.isDrawValuesEnabled = false
        pieChart.data = PieData(dataSet)

        val abnormal = records.count { it.type.isAbnormal }
        val value = if (abnormal > 0) abnormal.toString() else records.size.toString()
        val label = if (abnormal > 0) {
            context.getString(R.string.huawei_arrhythmia_abnormal_events)
        } else {
            context.getString(R.string.huawei_arrhythmia_events)
        }
        pieChart.centerText = centerText(pieChart, value, label)
        pieChart.invalidate()
    }

    private fun centerText(pieChart: PieChart, value: String, label: String): SpannableString {
        val text = SpannableString("$value\n$label")
        text.setSpan(RelativeSizeSpan(1.75f), 0, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(RelativeSizeSpan(0.72f), value.length + 1, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(
            ForegroundColorSpan(MaterialColors.getColor(pieChart, R.attr.textColorSecondary)),
            value.length + 1, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return text
    }

    fun updateLegend(context: Context, legend: ChartLegendView) {
        legend.setSeries(
            ArrhythmiaType.displayTypes().map {
                ChartLegendView.squareItem(it.getLabel(context), it.getColor(context))
            }
        )
    }

    fun updateStats(context: Context, container: LinearLayout, records: List<ArrhythmiaRecord>) {
        val counts = typeCounts(records)
        val tiles = ArrayList<StatTileData>()
        for ((type, count) in counts) {
            tiles.add(
                StatTileData(
                    String.format(Locale.ROOT, "%d", count),
                    type.getLabel(context),
                    null, null, null, null,
                    type.getColor(context)
                )
            )
        }
        container.removeAllViews()
        addStatTileGrid(container, context, tiles, 0)
    }
}
