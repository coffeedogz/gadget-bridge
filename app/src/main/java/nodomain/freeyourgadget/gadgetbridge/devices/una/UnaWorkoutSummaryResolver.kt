/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.devices.una

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitWorkoutSummary
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.GarminSport
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitLap
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitPhysiologicalMetrics
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSport
import kotlin.math.roundToLong

/** Resolves only source facts; display filtering and chart construction happen afterwards. */
internal object UnaWorkoutSummaryResolver : FitWorkoutSummary.Resolver {
    override fun resolve(
        records: List<RecordData>,
        fallbackKind: ActivityKind,
        fallbackStartMillis: Long,
        fallbackEndMillis: Long,
    ): FitWorkoutSummary? {
        val samples = records.filterIsInstance<FitRecord>()
        val sessions = records.filterIsInstance<FitSession>()
        val session = sessions.firstOrNull()
        if (session == null && samples.isEmpty()) return null

        val timestamps = samples.mapNotNull { it.computedTimestamp?.times(1000) }
        val recordStart = timestamps.minOrNull() ?: fallbackStartMillis
        val recordEnd = timestamps.maxOrNull() ?: maxOf(recordStart, fallbackEndMillis)
        val bounds = session?.let { sessionBounds(it, recordStart, recordEnd) }
            ?: Bounds(recordStart, recordEnd)
        val otherBounds = sessions.drop(1).map { sessionBounds(it) }
        val unambiguous = sessions.size <= 1 ||
            (session?.let { sessionBounds(it) } != null && otherBounds.all { it != null && !it.overlaps(bounds) })
        val selected = if (!unambiguous) emptyList() else samples.filter { sample ->
            val timestamp = sample.computedTimestamp?.times(1000)
            if (timestamp == null) sessions.size <= 1
            else bounds.contains(timestamp) && otherBounds.none { it?.contains(timestamp) == true }
        }
        val laps = records.filterIsInstance<FitLap>().filter { lap ->
            if (sessions.size <= 1) true
            else unambiguous && lap.startTime?.let { bounds.contains(it * 1000) } == true &&
                lap.timestamp?.let { bounds.contains(it * 1000) } == true
        }

        val sport = records.filterIsInstance<FitSport>().firstOrNull()
        val sportCode = session?.sport ?: sport?.sport
        val subSport = if (session?.sport != null) session.subSport else sport?.subSport
        val activityKind = sportCode?.let {
            (GarminSport.fromCodes(it, subSport ?: 0).orElse(null)
                ?: GarminSport.fromCodes(it, 0).orElse(null))?.activityKind
        } ?: fallbackKind

        val recordHeartRates = selected.mapNotNull { it.heartRate }.filter { it in 1..254 }
        val physiologicalHeartRate = if (sessions.size == 1) {
            records.filterIsInstance<FitPhysiologicalMetrics>().lastOrNull()?.averageHeartRate
                ?.toDouble()?.takeIf { it.isFinite() && it > 0 }
        } else null
        val heartRate = session?.avgHeartRate?.takeIf { it in 1..254 }?.toDouble()
            ?: physiologicalHeartRate
            ?: recordHeartRates.takeIf { it.isNotEmpty() }?.average()

        // Record distance is cumulative. A counter carried over from earlier activity cannot
        // be interpreted as this session's total without knowing its origin.
        val hasEarlierDistance = samples.any {
            it.computedTimestamp?.let { timestamp -> timestamp * 1000 < bounds.start } == true &&
                it.distance?.let { distance -> distance.isFinite() && distance > 0 } == true
        }
        val hasEarlierSession = sessions.any { it.startTime?.let { time -> time * 1000 < bounds.start } == true }
        val recordDistance = if (hasEarlierSession || hasEarlierDistance) null else
            selected.mapNotNull { it.distance }.filter { it.isFinite() && it >= 0 }.maxOrNull()
        val distance = session?.totalDistance?.takeIf { it.isFinite() && it >= 0 } ?: recordDistance

        return FitWorkoutSummary(activityKind, bounds.start, bounds.end, heartRate, distance, selected, laps)
    }

    private data class Bounds(val start: Long, val end: Long) {
        fun contains(timestamp: Long) = timestamp in start..end
        fun overlaps(other: Bounds) = start < other.end && other.start < end
    }

    private fun sessionBounds(session: FitSession, fallbackStart: Long? = null, fallbackEnd: Long? = null): Bounds? {
        val sessionStart = session.startTime?.times(1000)
        val start = sessionStart ?: fallbackStart ?: return null
        val elapsed = session.totalElapsedTime?.takeIf { it.isFinite() && it >= 0 }
        val end = if (sessionStart != null && elapsed != null) start + (elapsed * 1000).roundToLong()
            else session.timestamp?.times(1000) ?: fallbackEnd ?: return null
        return if (end >= start) Bounds(start, end) else null
    }
}
