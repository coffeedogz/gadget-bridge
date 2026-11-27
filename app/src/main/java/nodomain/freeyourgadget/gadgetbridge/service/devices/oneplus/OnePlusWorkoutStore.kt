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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.entities.Device
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHeartRateSample
import nodomain.freeyourgadget.gadgetbridge.entities.User
import nodomain.freeyourgadget.gadgetbridge.export.GPXExporter
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.GPSCoordinate
import org.slf4j.LoggerFactory
import java.io.File
import java.util.Date
import kotlin.math.abs

/**
 * Stores a [OnePlusWorkout.Record] in Gadgetbridge: a workout summary (time, kind, totals), the route as a GPX file
 * with heart rate and cadence on each point, and the workout's heart-rate series as heart-rate samples so the
 * charts show it for workouts without GPS too. A record with the same start time replaces the earlier one.
 */
object OnePlusWorkoutStore {
    private val LOG = LoggerFactory.getLogger(OnePlusWorkoutStore::class.java)

    /** Directory for the raw record files and the GPX tracks. */
    fun directory(gbDevice: GBDevice): File =
        File(gbDevice.deviceCoordinator.getWritableExportDirectory(gbDevice, true), "oneplus_workouts").also { it.mkdirs() }

    fun store(gbDevice: GBDevice, record: OnePlusWorkout.Record, rawPath: String?) {
        val start = record.startTime
        // The watch's end time is kept as is: it knows when the workout stopped. The series can run past it.
        val end = if (record.endTime > start) record.endTime else start + record.totalTime
        // drop GPS points with broken timestamps (one seen ~36 years off)
        val seriesEnd = maxOf(end, start + record.totalTime, record.samples.maxOfOrNull { it.timestamp } ?: 0L)
        record.gps.removeAll { it.timestamp < start - 600 || it.timestamp > seriesEnd + 600 }
        OnePlusDatabase.acquire(GBApplication.getContext()).use { db ->
            val session = db.daoSession
            val device = DBHelper.getDevice(gbDevice, session)
            val user = DBHelper.getUser(session)
            val dao = session.baseActivitySummaryDao
            val summary = dao.queryBuilder()
                .where(BaseActivitySummaryDao.Properties.DeviceId.eq(device.id), BaseActivitySummaryDao.Properties.StartTime.eq(Date(start * 1000)))
                .unique() ?: BaseActivitySummary()

            val kind = OnePlusWorkout.activityKind(record.sportType)
            summary.startTime = Date(start * 1000)
            summary.endTime = Date(end * 1000)
            summary.activityKind = kind.code
            summary.name = record.sportName?.takeIf { it.isNotBlank() }
            summary.device = device
            summary.user = user
            summary.rawDetailsPath = rawPath

            summary.gpxTrack = if (record.gps.isNotEmpty()) {
                try {
                    writeGpx(gbDevice, device, user, record)
                } catch (e: Exception) {
                    LOG.warn("GPX export failed for workout at {}", start, e)
                    null
                }
            } else null

            summary.summaryData = summaryData(record, summary.gpxTrack != null).toJson()
            dao.insertOrReplace(summary)

            val hr = record.samples.filter { (it.heartRate ?: 0) in 30..250 }
                .map { GenericHeartRateSample(it.timestamp * 1000, device.id!!, user.id!!, it.heartRate!!) }
            if (hr.isNotEmpty()) GenericHeartRateSampleProvider(gbDevice, session).addSamples(hr)

            LOG.info("Stored workout: kind={} {} hr samples={} gps points={}", kind, record, hr.size, record.gps.size)
        }
    }

    private fun summaryData(r: OnePlusWorkout.Record, hasGps: Boolean): ActivitySummaryData {
        val data = ActivitySummaryData()
        fun add(key: String, value: Number, unit: String) {
            if (value.toDouble() > 0) data.add(null, key, value, unit)
        }
        add(ActivitySummaryEntries.ACTIVE_SECONDS, r.totalTime, ActivitySummaryEntries.UNIT_SECONDS)
        add(ActivitySummaryEntries.DISTANCE_METERS, r.totalDistance, ActivitySummaryEntries.UNIT_METERS)
        add(ActivitySummaryEntries.CALORIES_BURNT, r.totalCalories, ActivitySummaryEntries.UNIT_KCAL)
        add(ActivitySummaryEntries.STEPS, r.totalSteps, ActivitySummaryEntries.UNIT_STEPS)
        add(ActivitySummaryEntries.ELEVATION_GAIN, r.totalHeight, ActivitySummaryEntries.UNIT_METERS)
        add(ActivitySummaryEntries.HR_AVG, r.avgHeartRate, ActivitySummaryEntries.UNIT_BPM)
        val hr = r.samples.mapNotNull { it.heartRate }.filter { it in 30..250 }
        if (r.maxHeartRate > 0) {
            add(ActivitySummaryEntries.HR_MAX, r.maxHeartRate, ActivitySummaryEntries.UNIT_BPM)
            if (hr.isNotEmpty()) add(ActivitySummaryEntries.HR_MIN, hr.min(), ActivitySummaryEntries.UNIT_BPM)
        } else if (hr.isNotEmpty()) {
            add(ActivitySummaryEntries.HR_MAX, hr.max(), ActivitySummaryEntries.UNIT_BPM)
            add(ActivitySummaryEntries.HR_MIN, hr.min(), ActivitySummaryEntries.UNIT_BPM)
        }
        add(ActivitySummaryEntries.PACE_AVG_SECONDS_KM, r.avgPace, ActivitySummaryEntries.UNIT_SECONDS_PER_KM)
        if (r.totalTime > 0 && r.totalDistance > 0) {
            add(ActivitySummaryEntries.SPEED_AVG, r.totalDistance.toFloat() / r.totalTime, ActivitySummaryEntries.UNIT_METERS_PER_SECOND)
        }
        val maxSpeed = r.gps.maxOfOrNull { it.speed } ?: 0
        add(ActivitySummaryEntries.SPEED_MAX, maxSpeed / 3.6f, ActivitySummaryEntries.UNIT_METERS_PER_SECOND)
        add(ActivitySummaryEntries.STEP_RATE_AVG, r.avgCadence, ActivitySummaryEntries.UNIT_SPM)
        val cadence = r.samples.mapNotNull { it.cadence }
        if (cadence.isNotEmpty()) add(ActivitySummaryEntries.STEP_RATE_MAX, cadence.max(), ActivitySummaryEntries.UNIT_SPM)
        if (r.totalSteps > 0 && r.totalDistance > 0) {
            add(ActivitySummaryEntries.STRIDE_AVG, Math.round(r.totalDistance * 100f / r.totalSteps), ActivitySummaryEntries.UNIT_CM)
        }
        data.setHasGps(hasGps)
        return data
    }

    /** GPX with a new segment after a gap of more than a minute (pause); heart rate and cadence from the nearest sample. */
    private fun writeGpx(gbDevice: GBDevice, device: Device, user: User, r: OnePlusWorkout.Record): String {
        val track = ActivityTrack()
        track.setBaseTime(Date(r.startTime * 1000))
        track.setName(r.sportName ?: OnePlusWorkout.activityKind(r.sportType).name)
        track.setDevice(device)
        track.setUser(user)
        val samples = r.samples.sortedBy { it.timestamp }
        var last = -1L
        var paused = false
        for (p in r.gps.sortedBy { it.timestamp }) {
            if (p.latitude == 0.0 && p.longitude == 0.0) continue
            val s = nearest(samples, p.timestamp)
            // sample state 1 = workout paused: leave those points out and start a new segment after the pause
            if (s?.state == 1) {
                paused = true
                continue
            }
            if (last >= 0 && (paused || p.timestamp - last > 60)) track.startNewSegment()
            paused = false
            last = p.timestamp
            val point = ActivityPoint(Date(p.timestamp * 1000))
            val elevation = s?.elevation
            point.location = if (elevation != null) GPSCoordinate(p.longitude, p.latitude, elevation / 10.0)
            else GPSCoordinate(p.longitude, p.latitude)
            s?.heartRate?.takeIf { it in 30..250 }?.let { point.heartRate = it }
            s?.cadence?.takeIf { it > 0 }?.let { point.cadence = it }
            point.speed = p.speed / 3.6f // km/h -> m/s
            track.addTrackPoint(point)
        }
        val file = File(directory(gbDevice), "oneplus_${r.startTime}.gpx")
        GPXExporter().performExport(track, file, null)
        return file.absolutePath
    }

    private fun nearest(samples: List<OnePlusWorkout.Sample>, t: Long): OnePlusWorkout.Sample? {
        if (samples.isEmpty()) return null
        var lo = 0
        var hi = samples.size - 1
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (samples[mid].timestamp < t) lo = mid + 1 else hi = mid
        }
        val best = listOfNotNull(samples.getOrNull(lo), samples.getOrNull(lo - 1)).minBy { abs(it.timestamp - t) }
        return if (abs(best.timestamp - t) <= 10) best else null
    }
}
