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
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.github.mikephil.charting.charts.PieChart
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.ChartLegendView
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import java.text.DateFormat
import java.util.Date

/**
 * Single scrolling page for the arrhythmia day view: date, donut, legend and
 * stats are regular list items, followed by the events of the day.
 */
class ArrhythmiaDailyAdapter(
    private val context: Context,
    private val onRecordClick: (ArrhythmiaRecord) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Item {
        class DateHeader(val dayStart: Long) : Item()
        class Pie(val records: List<ArrhythmiaRecord>) : Item()
        object Legend : Item()
        class Stats(val records: List<ArrhythmiaRecord>) : Item()
        class Event(val record: ArrhythmiaRecord) : Item()
        object Empty : Item()
    }

    private val items = ArrayList<Item>()

    @Suppress("NotifyDataSetChanged")
    fun setData(dayStart: Long, records: List<ArrhythmiaRecord>) {
        items.clear()
        items.add(Item.DateHeader(dayStart))
        items.add(Item.Pie(records))
        items.add(Item.Legend)
        items.add(Item.Stats(records))
        if (records.isEmpty()) {
            items.add(Item.Empty)
        } else {
            records.forEach { items.add(Item.Event(it)) }
        }
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is Item.DateHeader -> VIEW_TYPE_DATE
        is Item.Pie -> VIEW_TYPE_PIE
        Item.Legend -> VIEW_TYPE_LEGEND
        is Item.Stats -> VIEW_TYPE_STATS
        is Item.Event -> VIEW_TYPE_EVENT
        Item.Empty -> VIEW_TYPE_EMPTY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_DATE -> DateViewHolder(inflater.inflate(R.layout.item_arrhythmia_date, parent, false))
            VIEW_TYPE_PIE -> PieViewHolder(inflater.inflate(R.layout.item_arrhythmia_pie, parent, false))
            VIEW_TYPE_LEGEND -> LegendViewHolder(inflater.inflate(R.layout.item_arrhythmia_legend, parent, false))
            VIEW_TYPE_STATS -> StatsViewHolder(inflater.inflate(R.layout.item_arrhythmia_stats, parent, false))
            VIEW_TYPE_EMPTY -> EmptyViewHolder(inflater.inflate(R.layout.item_arrhythmia_empty, parent, false))
            else -> EventViewHolder(inflater.inflate(R.layout.item_arrhythmia_event, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is Item.DateHeader -> (holder as DateViewHolder).text.text =
                DateTimeUtils.formatDate(Date(item.dayStart), android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY)
            is Item.Pie -> {
                val pieHolder = holder as PieViewHolder
                ArrhythmiaUi.setupPieChart(context, pieHolder.pieChart)
                ArrhythmiaUi.updatePieChart(context, pieHolder.pieChart, item.records)
            }
            Item.Legend -> ArrhythmiaUi.updateLegend(context, (holder as LegendViewHolder).legend)
            is Item.Stats -> ArrhythmiaUi.updateStats(context, (holder as StatsViewHolder).container, item.records)
            is Item.Event -> {
                val eventHolder = holder as EventViewHolder
                val record = item.record
                val type = record.type
                eventHolder.icon.imageTintList = ColorStateList.valueOf(type.getColor(context))
                eventHolder.name.text = type.getLabel(context)
                val dateTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(record.timestamp))
                val mode = context.getString(
                    if (record.isAutomatic) R.string.huawei_arrhythmia_measure_automatic
                    else R.string.huawei_arrhythmia_measure_manual
                )
                eventHolder.subtitle.text = context.getString(R.string.huawei_arrhythmia_event_subtitle, dateTime, mode)
                eventHolder.separator.visibility =
                    if (position == items.size - 1) View.GONE else View.VISIBLE
                eventHolder.itemView.setOnClickListener { onRecordClick(record) }
            }
            Item.Empty -> Unit
        }
    }

    override fun getItemCount(): Int = items.size

    private class DateViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.arrhythmia_date)
    }

    private class PieViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val pieChart: PieChart = view.findViewById(R.id.arrhythmia_pie_chart)
    }

    private class LegendViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val legend: ChartLegendView = view.findViewById(R.id.arrhythmia_legend)
    }

    private class StatsViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val container: LinearLayout = view.findViewById(R.id.arrhythmia_stats_container)
    }

    private class EmptyViewHolder(view: View) : RecyclerView.ViewHolder(view)

    private class EventViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.arrhythmia_event_icon)
        val name: TextView = view.findViewById(R.id.arrhythmia_event_name)
        val subtitle: TextView = view.findViewById(R.id.arrhythmia_event_subtitle)
        val separator: View = view.findViewById(R.id.arrhythmia_event_separator)
    }

    private companion object {
        const val VIEW_TYPE_DATE = 0
        const val VIEW_TYPE_PIE = 1
        const val VIEW_TYPE_LEGEND = 2
        const val VIEW_TYPE_STATS = 3
        const val VIEW_TYPE_EVENT = 4
        const val VIEW_TYPE_EMPTY = 5
    }
}
