package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.entries.ActivitySummaryEntry
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.entries.ActivitySummarySimpleEntry
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

class RecordedWorkoutSyncerElevationTest {

    private val start = Instant.ofEpochSecond(1_700_000_000L)
    private val end = start.plusSeconds(600)
    private val metadata = Metadata.unknownRecordingMethod()
    private val permissions = setOf(HealthPermission.getWritePermission(ElevationGainedRecord::class))

    private fun pt(altitude: Double? = null, offsetSeconds: Long = 0L): ActivityPoint {
        val p = ActivityPoint(Date.from(start.plusSeconds(offsetSeconds)))
        if (altitude != null) {
            p.altitude = altitude
        }
        return p
    }

    private fun summaryRecords(elevationGain: Number): List<Record> {
        val records = mutableListOf<Record>()
        val entries = linkedMapOf<String, ActivitySummaryEntry>(
            ActivitySummaryEntries.ELEVATION_GAIN to ActivitySummarySimpleEntry(elevationGain, ActivitySummaryEntries.UNIT_METERS)
        )
        val summaryData = ActivitySummaryData(entries)
        WorkoutElevationBuilder.addSummaryRecord(
            summaryData, start, end, ZoneOffset.UTC, ZoneOffset.UTC, metadata, 1L, 1L,
            permissions, records, "Test"
        )
        return records
    }

    private fun trackRecords(vararg altitudes: Double): List<Record> {
        return trackRecordsAt(
            *altitudes.mapIndexed { index, altitude ->
                pt(altitude, index * 60L)
            }.toTypedArray()
        )
    }

    private fun trackRecordsAt(vararg points: ActivityPoint): List<Record> {
        val records = mutableListOf<Record>()
        WorkoutElevationBuilder.addFromPoints(
            points.toList(), start, end, ZoneOffset.UTC, ZoneOffset.UTC, metadata, 1L, 1L,
            permissions, records, "Test"
        )
        return records
    }

    @Test
    fun empty_isZero() {
        assertEquals(0.0, WorkoutElevationBuilder.cumulativeElevationGain(emptyList()), 0.0)
    }

    @Test
    fun single_isZero() {
        assertEquals(0.0, WorkoutElevationBuilder.cumulativeElevationGain(listOf(pt(100.0))), 0.0)
    }

    @Test
    fun monotonicIncrease_sumsDeltas() {
        assertEquals(
            30.0,
            WorkoutElevationBuilder.cumulativeElevationGain(listOf(pt(100.0), pt(110.0), pt(130.0))),
            1e-6
        )
    }

    @Test
    fun upsAndDowns_onlyPositiveDeltasCounted() {
        assertEquals(
            25.0,
            WorkoutElevationBuilder.cumulativeElevationGain(listOf(pt(100.0), pt(110.0), pt(105.0), pt(120.0))),
            1e-6
        )
    }

    @Test
    fun unknownAltitude_skippedWithoutBreakingComparison() {
        // The middle point has no altitude; 100 -> 130 across the gap counts once.
        assertEquals(
            30.0,
            WorkoutElevationBuilder.cumulativeElevationGain(listOf(pt(100.0), pt(), pt(130.0))),
            1e-6
        )
    }

    @Test
    fun allUnknown_isZero() {
        assertEquals(0.0, WorkoutElevationBuilder.cumulativeElevationGain(listOf(pt(), pt(), pt())), 0.0)
    }

    @Test
    fun summaryAndTrackElevationAcceptHealthConnectMaximum() {
        assertEquals(
            1_000_000.0,
            summaryRecords(1_000_000.0).filterIsInstance<ElevationGainedRecord>().single().elevation.inMeters,
            0.0
        )
        assertEquals(
            1_000_000.0,
            trackRecords(0.0, 1_000_000.0).filterIsInstance<ElevationGainedRecord>().single().elevation.inMeters,
            0.0
        )
    }

    @Test
    fun summaryAndTrackElevationRejectValuesAboveHealthConnectMaximum() {
        assertTrue(summaryRecords(1_000_001.0).none { it is ElevationGainedRecord })
        assertTrue(trackRecords(0.0, 1_000_001.0).none { it is ElevationGainedRecord })
    }

    @Test
    fun summaryAndTrackElevationRejectNonFiniteValues() {
        assertTrue(summaryRecords(Double.POSITIVE_INFINITY).none { it is ElevationGainedRecord })
        assertTrue(trackRecords(0.0, Double.POSITIVE_INFINITY).none { it is ElevationGainedRecord })
    }

    @Test
    fun invalidSummaryElevationFallsBackToNextSummaryValue() {
        val summaryData = ActivitySummaryData(
            linkedMapOf(
                ActivitySummaryEntries.ELEVATION_GAIN to
                    ActivitySummarySimpleEntry(Double.NaN, ActivitySummaryEntries.UNIT_METERS),
                ActivitySummaryEntries.TOTAL_ASCENT to
                    ActivitySummarySimpleEntry(42.0, ActivitySummaryEntries.UNIT_METERS)
            )
        )

        assertEquals(42.0, WorkoutElevationBuilder.summaryElevationGain(summaryData)!!, 0.0)
    }

    @Test
    fun oversizedAndNegativeSummaryElevationCandidatesFallThroughToValidValue() {
        val summaryData = ActivitySummaryData(
            linkedMapOf(
                ActivitySummaryEntries.ELEVATION_GAIN to
                    ActivitySummarySimpleEntry(1_000_001.0, ActivitySummaryEntries.UNIT_METERS),
                ActivitySummaryEntries.TOTAL_ASCENT to
                    ActivitySummarySimpleEntry(-1.0, ActivitySummaryEntries.UNIT_METERS),
                ActivitySummaryEntries.ASCENT_METERS to
                    ActivitySummarySimpleEntry(17.0, ActivitySummaryEntries.UNIT_METERS)
            )
        )

        assertEquals(17.0, WorkoutElevationBuilder.summaryElevationGain(summaryData)!!, 0.0)
    }

    @Test
    fun validZeroSummaryElevationIsAuthoritativeAndBlocksTrackFallback() {
        val summaryData = ActivitySummaryData(
            linkedMapOf(
                ActivitySummaryEntries.ELEVATION_GAIN to
                    ActivitySummarySimpleEntry(0.0, ActivitySummaryEntries.UNIT_METERS)
            )
        )
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = object : GBDevice(
            "00:11:22:33:44:55",
            "Test",
            "Test",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsActiveCalories(device)).thenReturn(true)
        val workout = BaseActivitySummary().apply {
            activityKind = ActivityKind.RUNNING.code
            this.summaryData = summaryData.toJson()
        }

        val records = WorkoutRecordBuilder.buildDetailed(
            WorkoutBuildContext(
                workout = workout,
                activityTrack = null,
                activityPoints = listOf(pt(0.0, 0L), pt(100.0, 60L)),
                sets = emptyList(),
                startTime = start,
                endTime = end,
                startOffset = ZoneOffset.UTC,
                endOffset = ZoneOffset.UTC,
                metadata = metadata,
                workoutId = 1L,
                recordVersion = 1L,
                grantedPermissions = permissions,
                device = device,
                activityKind = ActivityKind.RUNNING,
                exerciseType = androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                stringProvider = SyncerTestFactory.stringProvider
            )
        )

        assertTrue(records.none { it is ElevationGainedRecord })
    }

    @Test
    fun trackElevationFiltersToWorkoutWindowAndSortsByTimestamp() {
        val records = trackRecordsAt(
            pt(100.0, 60L),
            pt(1_000.0, 601L),
            pt(0.0, 0L),
            pt(50.0, 120L)
        )

        assertEquals(
            100.0,
            records.filterIsInstance<ElevationGainedRecord>().single().elevation.inMeters,
            0.0
        )
    }

    @Test
    fun nonFiniteTrackAltitudeDoesNotPoisonFiniteGain() {
        val records = trackRecordsAt(
            pt(0.0, 0L),
            pt(Double.POSITIVE_INFINITY, 60L),
            pt(Double.NaN, 90L),
            pt(100.0, 120L)
        )

        assertEquals(
            100.0,
            records.filterIsInstance<ElevationGainedRecord>().single().elevation.inMeters,
            0.0
        )
    }
}
