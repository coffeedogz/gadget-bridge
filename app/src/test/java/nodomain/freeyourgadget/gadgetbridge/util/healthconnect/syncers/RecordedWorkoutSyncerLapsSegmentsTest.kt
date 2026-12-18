package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack.SegmentInfo
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack.SegmentIntensity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date

/**
 * Unit tests for the ActivityTrack-segment -> HC lap/segment mapping in [RecordedWorkoutSyncer].
 * These cover the pure mapping helpers (buildSanitisedSegmentBounds + buildLaps + buildSegments);
 * the >= 2 emit guard lives at the call site in processDetailedWorkout.
 */
class RecordedWorkoutSyncerLapsSegmentsTest {

    private val start: Instant = Instant.parse("2026-05-26T21:00:00Z")
    private val end: Instant = start.plusSeconds(960) // 16 min
    private val device = "test-device"

    /** A session type without a sport-specific segment type, so work segments stay UNKNOWN. */
    private val OTHER = ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT

    private fun point(secondsFromStart: Long): ActivityPoint =
        ActivityPoint(Date.from(start.plusSeconds(secondsFromStart)))

    /** Build a track from (intensity, distanceMeters?, firstSec, lastSec, isLap) segment descriptors. */
    private fun trackOf(vararg segs: SegDesc): ActivityTrack {
        val track = ActivityTrack()
        segs.forEachIndexed { i, s ->
            val info = SegmentInfo(s.intensity, s.distanceMeters, null, s.isLap)
            if (i == 0) {
                track.setCurrentSegmentInfo(info)
            } else {
                track.startNewSegment(info)
            }
            track.addTrackPoint(point(s.firstSec))
            if (s.lastSec != s.firstSec) {
                track.addTrackPoint(point(s.lastSec))
            }
        }
        return track
    }

    private data class SegDesc(
        val intensity: SegmentIntensity,
        val distanceMeters: Int?,
        val firstSec: Long,
        val lastSec: Long,
        val isLap: Boolean = true
    )

    private fun bounds(track: ActivityTrack) =
        WorkoutSegmentBuilder.buildSanitisedSegmentBounds(track, start, end, device)

    // [ACTIVE 0-420 d=1750][REST 420-540][ACTIVE 540-960]
    private fun intervalTrack() = trackOf(
        SegDesc(SegmentIntensity.ACTIVE, 1750, 0, 420),
        SegDesc(SegmentIntensity.REST, null, 420, 540),
        SegDesc(SegmentIntensity.ACTIVE, 1800, 540, 960)
    )

    @Test
    fun laps_dropRest_keepActiveWithLength() {
        val laps = WorkoutSegmentBuilder.buildLaps(bounds(intervalTrack()))
        assertEquals(2, laps.size)
        assertEquals(start, laps[0].startTime)
        assertEquals(start.plusSeconds(420), laps[0].endTime)
        assertEquals(1750.0, laps[0].length!!.inMeters, 0.001)
        assertEquals(start.plusSeconds(540), laps[1].startTime)
        assertEquals(end, laps[1].endTime)
        assertEquals(1800.0, laps[1].length!!.inMeters, 0.001)
    }

    @Test
    fun segments_keepAll_typed() {
        val segments = WorkoutSegmentBuilder.buildSegments(bounds(intervalTrack()), OTHER)
        assertEquals(3, segments.size)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN, segments[0].segmentType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, segments[1].segmentType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN, segments[2].segmentType)
        // contiguous, sorted, non-overlapping, within session bounds
        assertEquals(start, segments[0].startTime)
        assertEquals(segments[0].endTime, segments[1].startTime)
        assertEquals(segments[1].endTime, segments[2].startTime)
        assertEquals(end, segments[2].endTime)
        assertTrue(!segments[0].startTime.isBefore(start))
        assertTrue(!segments[2].endTime.isAfter(end))
    }

    @Test
    fun segments_workTypedAsSessionSport() {
        val segments = WorkoutSegmentBuilder.buildSegments(
            bounds(intervalTrack()),
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
        )
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE, segments[0].segmentType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, segments[1].segmentType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE, segments[2].segmentType)
    }

    @Test
    fun workSegmentType_acceptedByHcForEverySessionType() {
        // ExerciseSessionRecord's constructor rejects a segment type its exercise type does not allow.
        // Every HC session type is checked, not only those an ActivityKind maps to today.
        val sessionTypes = ExerciseSessionRecord::class.java.fields
            .filter { it.name.startsWith("EXERCISE_TYPE_") && it.type == Int::class.javaPrimitiveType }
            .map { it.getInt(null) }
            .toSet()
        assertTrue(sessionTypes.size > 50)
        val restStart = start.plusSeconds(420)
        for (sessionType in sessionTypes) {
            val segments = listOf(
                ExerciseSegment(start, restStart, WorkoutSegmentBuilder.workSegmentType(sessionType)),
                ExerciseSegment(restStart, end, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST)
            )
            ExerciseSessionRecord(
                startTime = start,
                startZoneOffset = null,
                endTime = end,
                endZoneOffset = null,
                exerciseType = sessionType,
                segments = segments,
                metadata = Metadata.unknownRecordingMethod()
            )
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun hcRejectsIncompatibleSegmentType() {
        ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = null,
            endTime = end,
            endZoneOffset = null,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
            segments = listOf(ExerciseSegment(start, end, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE)),
            metadata = Metadata.unknownRecordingMethod()
        )
    }

    @Test
    fun workSegmentType_sportWhereHcHasOne() {
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING, WorkoutSegmentBuilder.workSegmentType(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING, WorkoutSegmentBuilder.workSegmentType(ExerciseSessionRecord.EXERCISE_TYPE_HIKING))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_POOL, WorkoutSegmentBuilder.workSegmentType(ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN, WorkoutSegmentBuilder.workSegmentType(ExerciseSessionRecord.EXERCISE_TYPE_ROWING))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN, WorkoutSegmentBuilder.workSegmentType(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING))
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN, WorkoutSegmentBuilder.workSegmentType(OTHER))
    }

    @Test
    fun unknownIntensity_keptAsUnknownInBothLists() {
        // Garmin-style plain distance laps: no explicit intensity -> UNKNOWN, all kept.
        val track = trackOf(
            SegDesc(SegmentIntensity.UNKNOWN, null, 0, 300),
            SegDesc(SegmentIntensity.UNKNOWN, null, 300, 600),
            SegDesc(SegmentIntensity.UNKNOWN, null, 600, 900)
        )
        val b = bounds(track)
        assertEquals(3, WorkoutSegmentBuilder.buildLaps(b).size)
        val segments = WorkoutSegmentBuilder.buildSegments(b, OTHER)
        assertEquals(3, segments.size)
        assertTrue(segments.all { it.segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_UNKNOWN })
    }

    @Test
    fun singleSegment_oneBound() {
        val track = trackOf(SegDesc(SegmentIntensity.ACTIVE, null, 0, 960))
        val b = bounds(track)
        assertEquals(1, b.size) // call-site >= 2 guard then suppresses emission
        assertEquals(1, WorkoutSegmentBuilder.buildLaps(b).size)
        assertEquals(1, WorkoutSegmentBuilder.buildSegments(b, OTHER).size)
    }

    @Test
    fun degenerateSegment_dropped() {
        // Middle segment is a single point (firstSec == lastSec) -> start == end -> dropped.
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, null, 0, 300),
            SegDesc(SegmentIntensity.ACTIVE, null, 300, 300),
            SegDesc(SegmentIntensity.ACTIVE, null, 300, 900)
        )
        val b = bounds(track)
        assertEquals(2, b.size)
        assertEquals(2, WorkoutSegmentBuilder.buildSegments(b, OTHER).size)
    }

    @Test
    fun lapWithoutDistance_hasNullLength() {
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, null, 0, 300),
            SegDesc(SegmentIntensity.ACTIVE, null, 300, 900)
        )
        val laps = WorkoutSegmentBuilder.buildLaps(bounds(track))
        assertEquals(2, laps.size)
        assertNull(laps[0].length)
        assertNull(laps[1].length)
    }

    @Test
    fun emptyTrack_noBounds() {
        // Fresh track has a single empty segment -> no usable bounds.
        val b = bounds(ActivityTrack())
        assertTrue(b.isEmpty())
        assertTrue(WorkoutSegmentBuilder.buildLaps(b).isEmpty())
        assertTrue(WorkoutSegmentBuilder.buildSegments(b, OTHER).isEmpty())
    }

    @Test
    fun nonLapSegments_excluded() {
        // GPX <trkseg> gaps / auto-pauses arrive as untagged (lap=false) segments and
        // must never become HC laps/segments, even when there are several.
        val track = trackOf(
            SegDesc(SegmentIntensity.UNKNOWN, null, 0, 300, isLap = false),
            SegDesc(SegmentIntensity.UNKNOWN, null, 300, 600, isLap = false),
            SegDesc(SegmentIntensity.UNKNOWN, null, 600, 900, isLap = false)
        )
        val b = bounds(track)
        assertTrue(b.isEmpty())
        assertTrue(WorkoutSegmentBuilder.buildLaps(b).isEmpty())
        assertTrue(WorkoutSegmentBuilder.buildSegments(b, OTHER).isEmpty())
    }

    @Test
    fun mixedLapAndPause_keepsOnlyLaps() {
        // Lap-structured track that also contains a recording pause: only the laps survive,
        // the pause becomes a gap between them.
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, 1000, 0, 300),
            SegDesc(SegmentIntensity.UNKNOWN, null, 300, 420, isLap = false),
            SegDesc(SegmentIntensity.ACTIVE, 1000, 420, 720)
        )
        val b = bounds(track)
        assertEquals(2, b.size)
        assertEquals(start.plusSeconds(300), b[0].end)
        assertEquals(start.plusSeconds(420), b[1].start)
        assertEquals(2, WorkoutSegmentBuilder.buildLaps(b).size)
        assertEquals(2, WorkoutSegmentBuilder.buildSegments(b, OTHER).size)
    }

    @Test
    fun sampleSpacingGap_closedToNextStart() {
        // Xiaomi phases: each phase's last 1 Hz sample is one second before the next phase's first.
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, null, 0, 419),
            SegDesc(SegmentIntensity.REST, null, 420, 539),
            SegDesc(SegmentIntensity.ACTIVE, null, 540, 960)
        )
        val segments = WorkoutSegmentBuilder.buildSegments(bounds(track), OTHER)
        assertEquals(3, segments.size)
        assertEquals(segments[1].startTime, segments[0].endTime)
        assertEquals(segments[2].startTime, segments[1].endTime)
        assertEquals(end, segments[2].endTime)
    }

    @Test
    fun shortNonLapPauseRemainsAGap() {
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, 1000, 0, 300),
            SegDesc(SegmentIntensity.UNKNOWN, null, 300, 305, isLap = false),
            SegDesc(SegmentIntensity.ACTIVE, 1000, 305, 600)
        )

        val b = bounds(track)

        assertEquals(2, b.size)
        assertEquals(start.plusSeconds(300), b[0].end)
        assertEquals(start.plusSeconds(305), b[1].start)
    }

    @Test
    fun segmentBoundsUseMinimumAndMaximumTimestamps() {
        val track = ActivityTrack()
        track.setCurrentSegmentInfo(SegmentInfo(SegmentIntensity.ACTIVE, null, null, true))
        track.addTrackPoint(point(300))
        track.addTrackPoint(point(0))
        track.addTrackPoint(point(180))

        val b = bounds(track)

        assertEquals(1, b.size)
        assertEquals(start, b.single().start)
        assertEquals(start.plusSeconds(300), b.single().end)
    }

    @Test
    fun outOfWindowSegment_clampedIntoBounds() {
        // A segment straddling the session end gets clamped to `end`.
        val track = trackOf(
            SegDesc(SegmentIntensity.ACTIVE, null, 0, 300),
            SegDesc(SegmentIntensity.ACTIVE, null, 300, 1200) // 1200s > 960s session end
        )
        val segments = WorkoutSegmentBuilder.buildSegments(bounds(track), OTHER)
        assertEquals(2, segments.size)
        assertEquals(end, segments[1].endTime)
    }
}
