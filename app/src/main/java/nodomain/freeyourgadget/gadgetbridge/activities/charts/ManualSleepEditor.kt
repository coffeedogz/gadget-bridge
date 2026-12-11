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

import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.ManualSleepSessionProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ManualSleepSessionProvider.Type
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Dialogs to correct the sleep sessions of a day, or add one the device did not record.
 */
object ManualSleepEditor {
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /**
     * @param sessions the sessions currently shown for the day, corrections included
     * @param dayEndTs end of the displayed day (epoch seconds)
     */
    @JvmStatic
    fun show(context: Context, device: GBDevice, sessions: List<SleepSession>, dayEndTs: Int, onChanged: Runnable) {
        val corrections = ManualSleepSessionProvider.load(device)
        val labels = sessions.map { describe(context, it, corrections) } +
                context.getString(R.string.manual_sleep_add)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.manual_sleep_edit)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < sessions.size) {
                    showSessionActions(context, device, sessions[which], sessions, onChanged)
                } else {
                    addSession(context, device, sessions, dayEndTs, onChanged)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun added(session: SleepSession, corrections: List<ManualSleepSessionProvider.Correction>) =
        corrections.firstOrNull { it.type == Type.ADD && abs(it.start - session.startTime) < 60_000L }

    private fun edited(session: SleepSession, corrections: List<ManualSleepSessionProvider.Correction>) =
        corrections.firstOrNull { it.type == Type.EDIT && abs(it.start - session.startTime) < 60_000L }

    private fun describe(context: Context, s: SleepSession, corrections: List<ManualSleepSessionProvider.Correction>): String {
        val duration = DateTimeUtils.formatDurationHoursMinutes(s.endTime - s.startTime, TimeUnit.MILLISECONDS)
        val base = "${time(context, s.startTime)} – ${time(context, s.endTime)}  ($duration)"
        return when {
            added(s, corrections) != null -> base + " · " + context.getString(R.string.manual_sleep_added)
            edited(s, corrections) != null -> base + " · " + context.getString(R.string.manual_sleep_edited)
            else -> base
        }
    }

    private fun showSessionActions(
        context: Context,
        device: GBDevice,
        session: SleepSession,
        sessions: List<SleepSession>,
        onChanged: Runnable,
    ) {
        val corrections = ManualSleepSessionProvider.load(device)
        val added = added(session, corrections)
        val edited = edited(session, corrections)
        // Corrections of device sessions are keyed by the start the device reported
        val original = edited?.original ?: session.startTime

        val actions = mutableListOf(
            context.getString(R.string.manual_sleep_change_times),
            context.getString(R.string.manual_sleep_delete),
        )
        if (edited != null) actions.add(context.getString(R.string.manual_sleep_restore))

        MaterialAlertDialogBuilder(context)
            .setTitle(describe(context, session, corrections))
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> pickTimes(context, session.startTime, session.endTime) { start, end ->
                        val others = sessions.filter { it !== session }
                        if (overlaps(others, start, end)) {
                            GB.toast(context, context.getString(R.string.manual_sleep_overlap), Toast.LENGTH_LONG, GB.WARN)
                        } else {
                            if (added != null) {
                                ManualSleepSessionProvider.updateAdded(device, added.start, start, end)
                            } else {
                                ManualSleepSessionProvider.setEdit(device, original, start, end)
                            }
                            onChanged.run()
                        }
                    }

                    1 -> {
                        if (added != null) {
                            ManualSleepSessionProvider.updateAdded(device, added.start, null, null)
                        } else {
                            ManualSleepSessionProvider.setDelete(device, original)
                        }
                        onChanged.run()
                    }

                    2 -> {
                        ManualSleepSessionProvider.restore(device, original)
                        onChanged.run()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addSession(
        context: Context,
        device: GBDevice,
        sessions: List<SleepSession>,
        dayEndTs: Int,
        onChanged: Runnable,
    ) {
        pickTime(context, R.string.manual_sleep_pick_start, 13, 0) { startMinutes ->
            pickTime(context, R.string.manual_sleep_pick_end, (startMinutes / 60 + 1) % 24, startMinutes % 60) { endMinutes ->
                val (start, end) = addedRange(dayEndTs, startMinutes, endMinutes)
                when {
                    end <= start -> GB.toast(context, context.getString(R.string.manual_sleep_invalid), Toast.LENGTH_LONG, GB.WARN)
                    overlaps(sessions, start, end) -> GB.toast(context, context.getString(R.string.manual_sleep_overlap), Toast.LENGTH_LONG, GB.WARN)
                    else -> {
                        ManualSleepSessionProvider.add(device, start, end)
                        onChanged.run()
                    }
                }
            }
        }
    }

    private fun overlaps(sessions: List<SleepSession>, start: Long, end: Long) =
        sessions.any { start < it.endTime && end > it.startTime }

    /** Asks for new fall-asleep and wake-up times, keeping each close to its current date. */
    private fun pickTimes(context: Context, currentStart: Long, currentEnd: Long, onPicked: (Long, Long) -> Unit) {
        val s = Calendar.getInstance().apply { timeInMillis = currentStart }
        val e = Calendar.getInstance().apply { timeInMillis = currentEnd }
        pickTime(context, R.string.manual_sleep_pick_start, s.get(Calendar.HOUR_OF_DAY), s.get(Calendar.MINUTE)) { startMinutes ->
            pickTime(context, R.string.manual_sleep_pick_end, e.get(Calendar.HOUR_OF_DAY), e.get(Calendar.MINUTE)) { endMinutes ->
                val start = nearest(currentStart, startMinutes)
                val end = nearest(currentEnd, endMinutes)
                if (end <= start || end - start > DAY_MS) {
                    GB.toast(context, context.getString(R.string.manual_sleep_invalid), Toast.LENGTH_LONG, GB.WARN)
                } else {
                    onPicked(start, end)
                }
            }
        }
    }

    /**
     * The start and end of a session added on the day ending at [dayEndTs], from the picked times of day. A wake-up
     * time not after the fall-asleep time means the sleep crossed midnight, so it started the day before.
     */
    @VisibleForTesting
    internal fun addedRange(dayEndTs: Int, startMinutes: Int, endMinutes: Int): Pair<Long, Long> {
        val day = dayEndTs * 1000L - 1000L
        val start = localTime(day, if (endMinutes <= startMinutes) -1 else 0, startMinutes)
        return start to localTime(day, 0, endMinutes)
    }

    /** The time of day [minutes] on the day before, the same day or the day after [reference], whichever is closest. */
    @VisibleForTesting
    internal fun nearest(reference: Long, minutes: Int): Long =
        listOf(-1, 0, 1).map { localTime(reference, it, minutes) }.minBy { abs(it - reference) }

    /**
     * The time of day [minutes] on the local date of [reference] moved by [dayOffset] days. Built with the calendar
     * rather than with fixed offsets from midnight, so it stays right on the days the clock changes for daylight
     * saving time.
     */
    private fun localTime(reference: Long, dayOffset: Int, minutes: Int): Long =
        Calendar.getInstance().apply {
            timeInMillis = reference
            add(Calendar.DAY_OF_MONTH, dayOffset)
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun pickTime(context: Context, titleRes: Int, hour: Int, minute: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(context, { _, h, m -> onPicked(h * 60 + m) }, hour, minute, DateFormat.is24HourFormat(context))
            .apply { setTitle(titleRes) }
            .show()
    }

    private fun time(context: Context, ts: Long): String = DateFormat.getTimeFormat(context).format(ts)
}
