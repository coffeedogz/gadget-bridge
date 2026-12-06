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

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.AbstractCoroutineChartFragment
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartDataRange
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartDataScope
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsHost
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartLegendView
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ArrhythmiaPeriodFragment : AbstractCoroutineChartFragment<ArrhythmiaPeriodFragment.PeriodData>() {
    class DayCounts(val dayStart: Long, val counts: Map<ArrhythmiaType, Int>)

    class PeriodData(val start: Long, val end: Long, val records: List<ArrhythmiaRecord>, val perDay: List<DayCounts>)

    private var days = 7
    private lateinit var pieChart: PieChart
    private lateinit var legend: ChartLegendView
    private lateinit var statsContainer: LinearLayout
    private lateinit var barChart: BarChart
    private lateinit var dateView: TextView
    private var lastData: PeriodData? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        days = arguments?.getInt(ARG_DAYS) ?: 7
    }

    override fun getTitle(): CharSequence = getString(R.string.huawei_arrhythmia_title)

    override fun isSingleDay(): Boolean = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val rootView = inflater.inflate(R.layout.fragment_arrhythmia_period, container, false)
        rootView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            chartsHostOrNull()?.enableSwipeRefresh(scrollY == 0)
        }
        pieChart = rootView.findViewById(R.id.arrhythmia_pie_chart)
        legend = rootView.findViewById(R.id.arrhythmia_legend)
        statsContainer = rootView.findViewById(R.id.arrhythmia_stats_container)
        barChart = rootView.findViewById(R.id.arrhythmia_bar_chart)
        dateView = rootView.findViewById(R.id.arrhythmia_date)
        ArrhythmiaUi.setupPieChart(requireContext(), pieChart)
        setupBarChart()
        return rootView
    }

    private fun chartsHostOrNull(): ChartsHost? = activity as? ChartsHost

    private fun setupBarChart() {
        val secondary = MaterialColors.getColor(barChart, R.attr.textColorSecondary)
        barChart.description.isEnabled = false
        barChart.legend.isEnabled = false
        barChart.isDrawGridBackgroundEnabled = false
        barChart.isScaleXEnabled = false
        barChart.isScaleYEnabled = false
        barChart.isPinchZoomEnabled = false
        barChart.isFitBarsEnabled = true
        barChart.isDragEnabled = false
        barChart.isHighlightPerDragEnabled = false
        barChart.isHighlightPerTapEnabled = true
        barChart.isDoubleTapToZoomEnabled = false
        barChart.axisRight.isEnabled = false
        barChart.xAxis.apply {
            position = XAxis.XAxisPosition.BOTTOM
            textColor = secondary
            isDrawGridLinesEnabled = false
            granularity = 1f
            labelRotationAngle = -45f
        }
        barChart.axisLeft.apply {
            textColor = secondary
            axisMinimum = 0f
            granularity = 1f
        }
        barChart.onValueSelected(
            { },
            { entry, _ ->
                showDayDetails(entry.x.toInt())
            }
        )
    }

    private fun showDayDetails(index: Int) {
        val dayCounts = lastData?.perDay?.getOrNull(index) ?: return
        val date = SimpleDateFormat("EEEE dd MMM yyyy", Locale.getDefault()).format(Date(dayCounts.dayStart))
        val message = buildString {
            var any = false
            for (type in ArrhythmiaType.displayTypes()) {
                val count = dayCounts.counts[type] ?: 0
                if (count > 0) {
                    if (any) append("\n")
                    append("\u2022 ").append(type.getLabel(requireContext())).append(" : ").append(count)
                    any = true
                }
            }
            if (!any) {
                append(getString(R.string.huawei_arrhythmia_no_events))
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(date)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        barChart.highlightValues(emptyList())
    }

    override fun getAvailableDataRange(device: GBDevice, db: DBHandler): ChartDataRange? {
        return ChartDataRange.ofSamples(HuaweiArrhythmiaSampleProvider(device, db.daoSession))
    }

    override suspend fun loadChart(scope: ChartDataScope, host: ChartsHost): PeriodData {
        val endDay = dayStart(host.endDate.time)
        val start = endDay - TimeUnit.DAYS.toMillis((days - 1).toLong())
        val end = endDay + TimeUnit.DAYS.toMillis(1) - 1
        val records = scope.db { db ->
            ArrhythmiaSampleLoader.load(host.device, db.daoSession, start, end)
        }
        val perDay = ArrayList<DayCounts>()
        var day = start
        while (day <= endDay) {
            val dayEnd = day + TimeUnit.DAYS.toMillis(1) - 1
            perDay.add(DayCounts(day, ArrhythmiaUi.typeCounts(records.filter { it.timestamp in day..dayEnd })))
            day += TimeUnit.DAYS.toMillis(1)
        }
        return PeriodData(start, end, records, perDay)
    }

    override fun renderChart(data: PeriodData) {
        lastData = data
        val context = requireContext()
        val dateFormat = SimpleDateFormat("dd MMM", Locale.getDefault())
        dateView.text = context.getString(
            R.string.huawei_arrhythmia_period_range,
            dateFormat.format(Date(data.start)),
            dateFormat.format(Date(data.end))
        )
        ArrhythmiaUi.updatePieChart(context, pieChart, data.records)
        ArrhythmiaUi.updateLegend(context, legend)
        ArrhythmiaUi.updateStats(context, statsContainer, data.records)
        renderBarChart(data)
    }

    private fun renderBarChart(data: PeriodData) {
        val types = ArrhythmiaType.displayTypes()
        val entries = ArrayList<BarEntry<Float>>()
        val labels = ArrayList<String>()
        val dayFormat = SimpleDateFormat("dd/MM", Locale.getDefault())
        data.perDay.forEachIndexed { index, dayCounts ->
            val values = FloatArray(types.size)
            types.forEachIndexed { typeIndex, type ->
                values[typeIndex] = (dayCounts.counts[type] ?: 0).toFloat()
            }
            entries.add(BarEntry(x = index.toFloat(), stackValues = values.toList(), data = index.toFloat()))
            labels.add(dayFormat.format(Date(dayCounts.dayStart)))
        }

        if (entries.isEmpty()) {
            barChart.clear()
            barChart.invalidate()
            return
        }

        val dataSet = BarDataSet(entries, "")
        dataSet.colors = types.map { it.getColor(requireContext()) }
        dataSet.isDrawValuesEnabled = false
        barChart.data = BarData(dataSet)
        barChart.xAxis.valueFormatter = IndexAxisValueFormatter(labels)
        barChart.invalidate()
    }

    override fun renderError() {
        val now = System.currentTimeMillis()
        val endDay = dayStart(now)
        renderChart(PeriodData(endDay, endDay, emptyList(), emptyList()))
    }

    companion object {
        private const val ARG_DAYS = "days"

        @JvmStatic
        fun newInstance(days: Int): ArrhythmiaPeriodFragment {
            val fragment = ArrhythmiaPeriodFragment()
            fragment.arguments = Bundle().apply { putInt(ARG_DAYS, days) }
            return fragment
        }

        private fun dayStart(timestamp: Long): Long {
            val calendar = Calendar.getInstance()
            calendar.timeInMillis = timestamp
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            return calendar.timeInMillis
        }
    }
}
