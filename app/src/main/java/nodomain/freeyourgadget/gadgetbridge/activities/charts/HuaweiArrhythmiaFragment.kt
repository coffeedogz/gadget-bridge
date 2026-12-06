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
package nodomain.freeyourgadget.gadgetbridge.activities.charts

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.util.Locale

class HuaweiArrhythmiaFragment : AbstractCoroutineChartFragment<List<HuaweiArrhythmiaFragment.ArrhythmiaRecord>>() {
    private lateinit var recordsView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var summaryView: TextView
    private lateinit var adapter: ArrhythmiaListAdapter

    class ArrhythmiaRecord(
        val timestamp: Long,
        val measureType: Int,
        val irregularHeartbeat: Int
    )

    override fun getTitle(): CharSequence = getString(R.string.huawei_arrhythmia_title)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val rootView = inflater.inflate(R.layout.fragment_arrhythmia_list, container, false)
        recordsView = rootView.findViewById(R.id.arrhythmia_records)
        emptyView = rootView.findViewById(R.id.arrhythmia_records_empty)
        summaryView = rootView.findViewById(R.id.arrhythmia_summary)
        adapter = ArrhythmiaListAdapter(requireContext())
        recordsView.layoutManager = LinearLayoutManager(requireContext())
        recordsView.adapter = adapter
        recordsView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                chartsHost().enableSwipeRefresh(!recyclerView.canScrollVertically(-1))
            }
        })
        return rootView
    }

    override fun isSingleDay(): Boolean = false

    override fun getAvailableDataRange(device: GBDevice, db: DBHandler): ChartDataRange? {
        return ChartDataRange.ofSamples(HuaweiArrhythmiaSampleProvider(device, db.daoSession))
    }

    override suspend fun loadChart(scope: ChartDataScope, host: ChartsHost): List<ArrhythmiaRecord> = scope.db { db ->
        val provider = HuaweiArrhythmiaSampleProvider(host.device, db.daoSession)
        provider.getAllSamples(host.startDate.time, host.endDate.time)
            .map { sample: HuaweiArrhythmiaSample ->
                ArrhythmiaRecord(sample.timestamp, sample.measureType, sample.irregularHeartbeat)
            }
            .sortedByDescending { it.timestamp }
    }

    override fun renderChart(data: List<ArrhythmiaRecord>) {
        adapter.setRecords(data)
        emptyView.visibility = if (data.isEmpty()) View.VISIBLE else View.GONE
        summaryView.text = if (data.isEmpty()) {
            ""
        } else {
            getString(
                R.string.huawei_arrhythmia_summary,
                data.size,
                data.count { it.irregularHeartbeat != 1 }
            )
        }
        summaryView.visibility = if (data.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun renderError() {
        renderChart(emptyList())
    }
}
