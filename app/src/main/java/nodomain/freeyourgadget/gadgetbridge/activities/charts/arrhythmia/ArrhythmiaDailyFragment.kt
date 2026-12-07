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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.AbstractCoroutineChartFragment
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartDataRange
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartDataScope
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsHost
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit

class ArrhythmiaDailyFragment : AbstractCoroutineChartFragment<ArrhythmiaDailyFragment.DailyData>() {
    class DailyData(val dayStart: Long, val records: List<ArrhythmiaRecord>)

    private lateinit var recordsView: RecyclerView
    private lateinit var adapter: ArrhythmiaDailyAdapter

    override fun getTitle(): CharSequence = getString(R.string.huawei_arrhythmia_title)

    override fun isSingleDay(): Boolean = true

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val rootView = inflater.inflate(R.layout.fragment_arrhythmia_daily, container, false)
        recordsView = rootView.findViewById(R.id.arrhythmia_records)
        adapter = ArrhythmiaDailyAdapter(requireContext()) { record -> showDetails(record) }
        recordsView.layoutManager = LinearLayoutManager(requireContext())
        recordsView.adapter = adapter
        recordsView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                chartsHost().enableSwipeRefresh(!recyclerView.canScrollVertically(-1))
            }
        })
        return rootView
    }

    override fun getAvailableDataRange(device: GBDevice, db: DBHandler): ChartDataRange? {
        return ChartDataRange.ofSamples(HuaweiArrhythmiaSampleProvider(device, db.daoSession))
    }

    override suspend fun loadChart(scope: ChartDataScope, host: ChartsHost): DailyData {
        val dayStart = dayStart(host.endDate.time)
        val dayEnd = dayStart + TimeUnit.DAYS.toMillis(1) - 1
        val records = scope.db { db ->
            ArrhythmiaSampleLoader.load(host.device, db.daoSession, dayStart, dayEnd)
        }
        return DailyData(dayStart, records)
    }

    override fun renderChart(data: DailyData) {
        adapter.setData(data.dayStart, data.records)
    }

    override fun renderError() {
        adapter.setData(dayStart(System.currentTimeMillis()), emptyList())
    }

    private fun showDetails(record: ArrhythmiaRecord) {
        val type = record.type
        val message = StringBuilder()
        message.append(DateTimeUtils.formatDateTimeRelative(requireContext(), Date(record.timestamp)))
        message.append("\n")
        message.append(
            if (record.isAutomatic) {
                getString(R.string.huawei_arrhythmia_measure_automatic)
            } else {
                getString(R.string.huawei_arrhythmia_measure_manual)
            }
        )
        message.append("\n")
        message.append(getString(R.string.huawei_arrhythmia_value, record.irregularHeartbeat))

        val builder = MaterialAlertDialogBuilder(requireContext())
            .setTitle(type.getLabel(requireContext()))
            .setPositiveButton(android.R.string.ok, null)

        val ppg = record.ppg
        val rri = ppg?.takeIf { it.hasData() }?.rriMillis
        val wave = ppg?.waveSamples
        if ((rri != null && rri.isNotEmpty()) || (wave != null && wave.isNotEmpty())) {
            val density = resources.displayMetrics.density
            val paddingH = (16 * density).toInt()
            val paddingV = (8 * density).toInt()
            val container = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
            }

            if (rri != null && rri.isNotEmpty()) {
                val min = rri.min()
                val max = rri.max()
                val avg = rri.sum() / rri.size
                message.append("\n")
                message.append(getString(R.string.huawei_arrhythmia_ppg_stats, rri.size, min, avg, max))

                val chart = RriTachogramView(requireContext())
                chart.setColor(type.getColor(requireContext()))
                chart.setValues(rri)
                chart.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (140 * density).toInt())
                chart.setPadding(paddingH, paddingV, paddingH, paddingV)
                container.addView(chart)
            }

            if (wave != null && wave.isNotEmpty()) {
                val label = TextView(requireContext()).apply {
                    setText(R.string.huawei_arrhythmia_ppg_waveform)
                    setPadding(paddingH, paddingV, paddingH, 0)
                }
                container.addView(label)
                val waveChart = RriTachogramView(requireContext())
                waveChart.setColor(type.getColor(requireContext()))
                waveChart.setValues(wave)
                waveChart.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (120 * density).toInt())
                waveChart.setPadding(paddingH, paddingV, paddingH, paddingV)
                container.addView(waveChart)
            }

            builder.setView(container)
        }

        builder.setMessage(message.toString()).show()
    }

    companion object {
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
