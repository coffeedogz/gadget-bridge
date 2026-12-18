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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant

internal data class WorkoutSegmentBound(
    val start: Instant, val end: Instant, val info: ActivityTrack.SegmentInfo
)

internal object WorkoutSegmentBuilder {
    private val LOG = LoggerFactory.getLogger(WorkoutSegmentBuilder::class.java)

    /** HC's ExerciseLap accepts a length in the range 0..1,000,000 m; clamp to the upper bound. */
    private const val LAP_MAX_LENGTH_METERS = 1_000_000

    /** Largest gap between consecutive segments still treated as sample spacing, not a pause. */
    private val SEGMENT_GAP_TOLERANCE: Duration = Duration.ofSeconds(10)

    /**
     * Derive sanitised, HC-safe interval boundaries from the track's segments. Both the lap and
     * segment lists are built from these, so the clamping/ordering work happens once here.
     * HC requires each list to be sorted, non-overlapping and within the workout bounds; a
     * violation throws and fails the whole insert. Mirrors the defensive approach of the route builder.
     */
    internal fun buildSanitisedSegmentBounds(
        track: ActivityTrack, workoutStartInstant: Instant, workoutEndInstant: Instant, deviceName: String
    ): List<WorkoutSegmentBound> {
        return try {
            val segments = track.segments
            val infos = track.segmentInfos
            val bounds = ArrayList<WorkoutSegmentBound>()
            var lastEnd: Instant? = null
            var skippedSegmentSinceLastBound = false
            var droppedEmpty = 0
            var droppedNonLap = 0
            var droppedNoTime = 0
            var droppedDegenerate = 0
            var clamped = 0

            for (i in segments.indices) {
                val segment = segments[i]
                if (segment.isEmpty()) {
                    droppedEmpty++
                    skippedSegmentSinceLastBound = true
                    continue
                }
                val info = if (i < infos.size) infos[i] else ActivityTrack.SegmentInfo()
                // Only genuine lap/interval boundaries (Xiaomi rowing phases, FIT lap
                // messages) become HC laps/segments. Incidental recording breaks — GPX
                // <trkseg> gaps, auto-pauses — carry lap=false and are skipped, so a
                // paused recording does not turn into phantom laps.
                if (!info.isLap) {
                    droppedNonLap++
                    skippedSegmentSinceLastBound = true
                    continue
                }
                var start: Instant? = null
                var end: Instant? = null
                for (point in segment) {
                    val pointTime = point.time?.toInstant() ?: continue
                    if (start == null || pointTime.isBefore(start)) start = pointTime
                    if (end == null || pointTime.isAfter(end)) end = pointTime
                }
                if (start == null || end == null) {
                    droppedNoTime++
                    skippedSegmentSinceLastBound = true
                    continue
                }
                if (start.isBefore(workoutStartInstant)) {
                    start = workoutStartInstant
                    clamped++
                }
                if (end.isAfter(workoutEndInstant)) {
                    end = workoutEndInstant
                    clamped++
                }
                val previousEnd = lastEnd
                if (previousEnd != null && start.isBefore(previousEnd)) {
                    start = previousEnd
                    clamped++
                }
                if (!start.isBefore(end)) {
                    droppedDegenerate++
                    skippedSegmentSinceLastBound = true
                    continue
                }
                if (previousEnd != null &&
                    !skippedSegmentSinceLastBound &&
                    Duration.between(previousEnd, start) <= SEGMENT_GAP_TOLERANCE
                ) {
                    bounds[bounds.lastIndex] = bounds.last().copy(end = start)
                }
                bounds.add(WorkoutSegmentBound(start, end, info))
                lastEnd = end
                skippedSegmentSinceLastBound = false
            }

            if (droppedEmpty > 0 || droppedNonLap > 0 || droppedNoTime > 0 || droppedDegenerate > 0 || clamped > 0) {
                LOG.info(
                    "[HC_SYNC] Segment sanitisation for device '{}': dropped {} empty, {} non-lap, {} without timestamps, {} degenerate; clamped {}; kept {}.",
                    deviceName,
                    droppedEmpty,
                    droppedNonLap,
                    droppedNoTime,
                    droppedDegenerate,
                    clamped,
                    bounds.size
                )
            }
            bounds
        } catch (e: Exception) {
            LOG.error(
                "[HC_SYNC] Failed to build segment boundaries for device '{}': {}. Skipping laps/segments.",
                deviceName,
                e.message,
                e
            )
            emptyList()
        }
    }

    /** Work-interval laps omit REST boundaries, which are represented as gaps. */
    internal fun buildLaps(bounds: List<WorkoutSegmentBound>): List<ExerciseLap> {
        val laps = ArrayList<ExerciseLap>(bounds.size)
        for (bound in bounds) {
            if (bound.info.intensity == ActivityTrack.SegmentIntensity.REST) {
                continue
            }
            val distanceMeters = bound.info.distanceMeters
            val length = if (distanceMeters != null && distanceMeters > 0) {
                Length.meters(distanceMeters.coerceAtMost(LAP_MAX_LENGTH_METERS).toDouble())
            } else {
                null
            }
            laps.add(ExerciseLap(startTime = bound.start, endTime = bound.end, length = length))
        }
        return laps
    }

    /** Build the full typed phase list, including REST intervals. */
    internal fun buildSegments(bounds: List<WorkoutSegmentBound>, exerciseType: Int): List<ExerciseSegment> {
        val workType = workSegmentType(exerciseType)
        val segments = ArrayList<ExerciseSegment>(bounds.size)
        for (bound in bounds) {
            val segmentType = if (bound.info.intensity == ActivityTrack.SegmentIntensity.REST) {
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST
            } else {
                workType
            }
            segments.add(ExerciseSegment(startTime = bound.start, endTime = bound.end, segmentType = segmentType))
        }
        return segments
    }

    /**
     * Segment type of a session's working phases. Only map session types with one sport;
     * universal segments are used for unsupported or ambiguous types.
     */
    private val WORK_SEGMENT_TYPES: Map<Int, Int> = mapOf(
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING_STATIONARY,
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL to ExerciseSegment.EXERCISE_SEGMENT_TYPE_ELLIPTICAL,
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING,
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PILATES,
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING_TREADMILL,
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_STAIR_CLIMBING,
        ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_STAIR_CLIMBING_MACHINE,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_OPEN_WATER,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING,
        ExerciseSessionRecord.EXERCISE_TYPE_WHEELCHAIR to ExerciseSegment.EXERCISE_SEGMENT_TYPE_WHEELCHAIR,
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA to ExerciseSegment.EXERCISE_SEGMENT_TYPE_YOGA,
    )

    internal fun workSegmentType(exerciseType: Int): Int =
        WORK_SEGMENT_TYPES[exerciseType] ?: ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN
}
