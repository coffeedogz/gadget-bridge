/*  This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.gloryfitpro

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GenericSleepStageSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GenericSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GloryFitStepsSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHeartRateSample
import nodomain.freeyourgadget.gadgetbridge.entities.GenericSleepStageSample
import nodomain.freeyourgadget.gadgetbridge.entities.GenericSpo2Sample
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSample
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSampleDao
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.LinkedList

/**
 * Downloads stored history from a GloryFit Pro watch. Protocol observed in Bluetooth HCI logs of a
 * Moto Watch 120 syncing with its vendor app, and verified against the values shown on the watch.
 *
 * Activity (per-minute records, one request per local day):
 *   count: `01 c5 aa 04 08 <from u32> <to u32>`            -> `01 c5 aa 04 01 <pages>`
 *   page:  `01 c6 aa 01 0a <from u32> <to u32> <page u16>` -> `01 c6 aa 01 <seq> <data...>` ... `01 c6 aa 01 fd <ck>`
 *   page data: `<page u16> <dayStart u32>` then records `<minuteOfDay u16> <flags u8> ...`:
 *     flags & 0x80 -> one heart-rate sub-flag byte follows the flags
 *     flags & 0x01 -> steps u8, & 0x02 -> active kcal u8, & 0x04 -> distance m u16
 *     then, if 0x80: 4 HR bytes when subflag & 0x08, plus one byte per other subflag bit;
 *     subflag 0x01 = SpO2 at index 3 ("hr hr hr spo2 hr"); subflag 0x10 = trailing byte of unknown meaning
 *   The per-minute steps add up exactly to the watch's daily total (01 c3).
 *
 * Sleep: `01 c6 aa 04 08 <from u32> <to u32>` -> data `<page u16> <len u8>` then records
 *   `<start u32> <minutes u16> <stage u8>` (1 deep, 2 light, 3 awake, 4 REM; 7/8 are markers).
 *
 * All integers are big-endian, timestamps are unix seconds.
 */
class GloryFitProHistoryFetcher(private val support: GloryFitProSupport) {
    private sealed class Task {
        data class ActivityCount(val from: Int, val to: Int) : Task()
        data class ActivityPage(val from: Int, val to: Int, val page: Int) : Task()
        data class Sleep(val from: Int, val to: Int) : Task()
    }

    private val queue = LinkedList<Task>()
    private var current: Task? = null
    private val buffer = ByteArrayOutputStream()
    private var onDone: (() -> Unit)? = null

    /** Days of activity whose old step samples were already cleared during this fetch. */
    private val clearedDays = HashSet<Long>()

    /**
     * Step samples stored during this fetch, by timestamp. The watch sometimes emits two records
     * for the same minute (even across pages); samples are keyed by timestamp in the database, so
     * those are summed here instead of letting the later one overwrite the earlier.
     */
    private val stepsByTimestamp = HashMap<Long, GloryFitStepsSample>()

    val isRunning: Boolean get() = current != null

    fun start(days: Int, onDone: () -> Unit) {
        queue.clear()
        clearedDays.clear()
        stepsByTimestamp.clear()
        this.onDone = onDone

        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        val day = GregorianCalendar.getInstance()
        day.set(Calendar.HOUR_OF_DAY, 0)
        day.set(Calendar.MINUTE, 0)
        day.set(Calendar.SECOND, 0)
        day.set(Calendar.MILLISECOND, 0)
        day.add(Calendar.DATE, -(days - 1))

        for (i in 0 until days) {
            // Local days are 23 or 25 hours long on daylight saving changes, so bounds come from the calendar.
            val start = (day.timeInMillis / 1000L).toInt()
            val end = minOf(nextDayStart(start.toLong()).toInt() - 1, nowSec)
            queue.add(Task.ActivityCount(start, end))
            // Sleep for the night ending on this day: 20:00 the previous evening until 20:00.
            queue.add(Task.Sleep(atHour(start.toLong(), -1, 20).toInt(), minOf(atHour(start.toLong(), 0, 20).toInt(), nowSec)))
            day.add(Calendar.DATE, 1)
        }
        next()
    }

    /** Start (unix seconds) of the local day after the one starting at [dayStartSec]. */
    private fun nextDayStart(dayStartSec: Long): Long = atHour(dayStartSec, 1, 0)

    /** Unix seconds of [hour]:00 local time, [dayOffset] days after the local day starting at [dayStartSec]. */
    private fun atHour(dayStartSec: Long, dayOffset: Int, hour: Int): Long {
        val cal = GregorianCalendar.getInstance()
        cal.timeInMillis = dayStartSec * 1000L
        cal.add(Calendar.DATE, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis / 1000L
    }

    fun abort() {
        queue.clear()
        current = null
        buffer.reset()
        onDone = null
    }

    private fun next() {
        buffer.reset()
        current = queue.poll()
        val task = current
        if (task == null) {
            val done = onDone
            onDone = null
            done?.invoke()
            return
        }
        LOG.debug("History fetch: {}", task)
        val cmd = when (task) {
            is Task.ActivityCount -> header(CMD_HISTORY_COUNT, FIELD_ACTIVITY_COUNT, 8) + be32(task.from) + be32(task.to)
            is Task.ActivityPage -> header(CMD_HISTORY_DATA, FIELD_ACTIVITY, 10) + be32(task.from) + be32(task.to) + be16(task.page)
            is Task.Sleep -> header(CMD_HISTORY_DATA, FIELD_SLEEP, 8) + be32(task.from) + be32(task.to)
        }
        support.sendData("history $task", cmd)
    }

    /** @return true if the packet belonged to the history protocol. */
    fun handlePacket(value: ByteArray): Boolean {
        val cmd = value[1]
        if (cmd != CMD_HISTORY_COUNT && cmd != CMD_HISTORY_DATA) return false
        val task = current ?: return true
        if (value.size < 5) return true

        if (cmd == CMD_HISTORY_COUNT) {
            if (task is Task.ActivityCount) {
                val pages = if (value.size >= 6 && value[4] == 0x01.toByte()) value[5].toInt() and 0xff else 0
                LOG.debug("Activity {}: {} pages", task, pages)
                for (p in 0 until pages) queue.addFirst(Task.ActivityPage(task.from, task.to, pages - 1 - p))
                // A single reply without terminator; move on right away.
                next()
            }
            return true
        }

        // CMD_HISTORY_DATA: "01 c6 aa <field> <seq> <data...>" or terminator "01 c6 aa <field> fd <ck>"
        if (value[4] == GloryFitProSupport.PKT_TERMINATOR) { // "fd <ck>" or "fd fd <ck>"
            try {
                when (task) {
                    is Task.ActivityPage -> parseActivityPage(buffer.toByteArray())
                    is Task.Sleep -> parseSleep(buffer.toByteArray())
                    else -> LOG.warn("Unexpected history terminator during {}", task)
                }
            } catch (e: Exception) {
                LOG.error("Failed to parse history for {}", task, e)
            }
            next()
            return true
        }
        buffer.write(value, 5, value.size - 5)
        return true
    }

    private fun parseActivityPage(data: ByteArray) {
        if (data.size < 6) {
            LOG.debug("Empty activity page")
            return
        }
        val dayStart = u32(data, 2)
        val hrSamples = ArrayList<GenericHeartRateSample>()
        val stepSamples = ArrayList<GloryFitStepsSample>()
        val spo2Samples = ArrayList<GenericSpo2Sample>()
        var i = 6
        while (i + 3 <= data.size) {
            val minute = u16(data, i)
            val flags = data[i + 2].toInt() and 0xff
            i += 3
            var hrFlags = -1
            if (flags and 0x80 != 0) hrFlags = data[i++].toInt() and 0xff
            var steps = 0
            var kcal = 0
            var distanceM = 0
            if (flags and 0x01 != 0) steps = data[i++].toInt() and 0xff
            if (flags and 0x02 != 0) kcal = data[i++].toInt() and 0xff
            if (flags and 0x04 != 0) {
                distanceM = u16(data, i)
                i += 2
                // Seen 0xffxx values on some records: treat anything beyond ~1 km per minute as invalid.
                if (distanceM > 1000) {
                    LOG.debug("Ignoring implausible distance {} m at minute {}", distanceM, minute)
                    distanceM = 0
                }
            }
            val ts = (dayStart.toLong() + minute * 60L) * 1000L
            // Some records carry a "minute" beyond the day (not per-minute data); still consume
            // their bytes below, but do not store anything from them.
            val validMinute = minute < 1440
            if (!validMinute) LOG.debug("Record with out-of-day minute {} flags 0x{}", minute, Integer.toHexString(flags))
            if (hrFlags >= 0 && !validMinute) {
                i += (if (hrFlags and 0x08 != 0) 4 else 0) + Integer.bitCount(hrFlags and 0x08.inv() and 0xff)
            } else if (hrFlags >= 0) {
                val n = (if (hrFlags and 0x08 != 0) 4 else 0) + Integer.bitCount(hrFlags and 0x08.inv() and 0xff)
                if (n > 0 && i < data.size) {
                    val hr = data[i].toInt() and 0xff
                    if (hr in 1..254) {
                        val s = GenericHeartRateSample()
                        s.timestamp = ts
                        s.heartRate = hr
                        hrSamples.add(s)
                    }
                }
                // Sub-flag 0x01: SpO2 sits after the first three HR bytes, e.g. "4e 4e 4e 62 4e" = 98%.
                // (Sub-flag 0x10 appends a trailing value of unknown meaning, ~55-65 at rest.)
                if (hrFlags and 0x01 != 0 && hrFlags and 0x08 != 0 && i + 3 < data.size) {
                    val spo2 = data[i + 3].toInt() and 0xff
                    if (spo2 in 70..100) {
                        val s = GenericSpo2Sample()
                        s.timestamp = ts
                        s.spo2 = spo2
                        spo2Samples.add(s)
                    }
                }
                i += n
            }
            if (validMinute && (steps > 0 || kcal > 0 || distanceM > 0)) {
                val existing = stepsByTimestamp[ts]
                if (existing != null) {
                    existing.totalSteps += steps
                    existing.activeCalories = (existing.activeCalories ?: 0) + kcal
                    existing.distanceCm = (existing.distanceCm ?: 0) + distanceM * 100
                    if (existing !in stepSamples) stepSamples.add(existing)
                    continue
                }
                val s = GloryFitStepsSample()
                s.timestamp = ts
                s.totalSteps = steps
                s.activeCalories = kcal
                s.distanceCm = distanceM * 100
                s.runningStart = 0
                s.runningEnd = 0
                s.runningSteps = 0
                s.walkingStart = 0
                s.walkingEnd = 0
                s.walkingSteps = 0
                stepsByTimestamp[ts] = s
                stepSamples.add(s)
            }
        }
        if (i != data.size) {
            LOG.warn("Activity page parse ended at {} of {} bytes, format may differ", i, data.size)
        }
        LOG.info("Activity page: {} HR samples, {} SpO2 samples, {} step samples ({} steps, {} kcal, {} m)", hrSamples.size, spo2Samples.size, stepSamples.size,
            stepSamples.sumOf { it.totalSteps }, stepSamples.sumOf { it.activeCalories ?: 0 }, stepSamples.sumOf { it.distanceCm ?: 0 } / 100)

        GBApplication.acquireDB().use { handler ->
            val session = handler.daoSession
            val stepsProvider = GloryFitStepsSampleProvider(support.device, session)
            if (clearedDays.add(dayStart)) {
                // Drop only the live daily-total deltas of this day (stored at arbitrary times, never on a
                // whole minute) so steps are not counted twice. Per-minute samples are kept: the watch may
                // hold only part of the day (e.g. after it was reset), and its minutes simply replace or
                // add to the stored ones.
                val dbDevice = DBHelper.findDevice(support.device, session)
                if (dbDevice != null) {
                    session.database.execSQL(
                        "DELETE FROM " + GloryFitStepsSampleDao.TABLENAME +
                            " WHERE " + GloryFitStepsSampleDao.Properties.DeviceId.columnName + " = ?" +
                            " AND " + GloryFitStepsSampleDao.Properties.Timestamp.columnName + " >= ?" +
                            " AND " + GloryFitStepsSampleDao.Properties.Timestamp.columnName + " < ?" +
                            " AND " + GloryFitStepsSampleDao.Properties.Timestamp.columnName + " % 60000 != 0",
                        arrayOf<Any>(dbDevice.id!!, dayStart * 1000L, nextDayStart(dayStart) * 1000L)
                    )
                    session.clear()
                }
            }
            stepsProvider.persistSamples(stepSamples, support.context)
            GenericHeartRateSampleProvider(support.device, session).persistSamples(hrSamples, support.context)
            GenericSpo2SampleProvider(support.device, session).persistSamples(spo2Samples, support.context)
        }
    }

    private fun parseSleep(data: ByteArray) {
        if (data.size < 3) {
            LOG.debug("Empty sleep page")
            return
        }
        val samples = ArrayList<GenericSleepStageSample>()
        var i = 3
        while (i + 7 <= data.size) {
            val start = u32(data, i)
            val minutes = u16(data, i + 4)
            val stage = data[i + 6].toInt() and 0xff
            i += 7
            if (minutes == 0 || stage !in 1..4) continue // 7/8 are session markers
            val s = GenericSleepStageSample()
            s.timestamp = start * 1000L
            s.duration = minutes
            s.stage = stage
            samples.add(s)
        }
        LOG.info("Sleep: {} stage samples, {} minutes", samples.size, samples.sumOf { it.duration })
        if (samples.isEmpty()) return
        GBApplication.acquireDB().use { handler ->
            GenericSleepStageSampleProvider(support.device, handler.daoSession).persistSamples(samples, support.context)
        }
    }

    private fun header(cmd: Byte, field: Byte, len: Int) =
        byteArrayOf(GloryFitProSupport.PKT_HEADER, cmd, GloryFitProSupport.MODE_GET, field, len.toByte())

    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
    private fun u16(d: ByteArray, o: Int) = ((d[o].toInt() and 0xff) shl 8) or (d[o + 1].toInt() and 0xff)
    private fun u32(d: ByteArray, o: Int): Long =
        ((d[o].toLong() and 0xff) shl 24) or ((d[o + 1].toLong() and 0xff) shl 16) or
            ((d[o + 2].toLong() and 0xff) shl 8) or (d[o + 3].toLong() and 0xff)

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(GloryFitProHistoryFetcher::class.java)

        const val CMD_HISTORY_COUNT: Byte = 0xc5.toByte()
        const val CMD_HISTORY_DATA: Byte = 0xc6.toByte()
        const val FIELD_ACTIVITY: Byte = 0x01
        const val FIELD_ACTIVITY_COUNT: Byte = 0x04
        const val FIELD_SLEEP: Byte = 0x04
    }
}
