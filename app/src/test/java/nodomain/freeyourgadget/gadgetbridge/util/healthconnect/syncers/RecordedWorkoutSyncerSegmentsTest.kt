package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.ExerciseCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class RecordedWorkoutSyncerSegmentsTest {

    private val device = GBDevice("00:11:22:33:44:55", "Testie", "Testie Alias", "Test Folder", DeviceType.TEST)
    private val metadata = Metadata.unknownRecordingMethod(
        Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test")
    )

    @Test
    fun detailedWorkoutKeepsSetSegmentsOnTheSessionRecord() {
        val start = Instant.ofEpochSecond(1000)
        val end = Instant.ofEpochSecond(3000)
        val workout = BaseActivitySummary()
        workout.name = "Legs"
        val records = WorkoutRecordBuilder.buildDetailed(
            WorkoutBuildContext(
                workout = workout,
                activityTrack = ActivityTrack(),
                activityPoints = listOf(ActivityPoint()),
                sets = listOf(ActivityTrack.SetInfo(1100L, 60.0, 10, null, 1, null, 0, ExerciseCategory.CATEGORY_SQUAT, null)),
                startTime = start,
                endTime = end,
                startOffset = ZoneOffset.UTC,
                endOffset = ZoneOffset.UTC,
                metadata = metadata,
                workoutId = 1L,
                recordVersion = 0L,
                grantedPermissions = emptySet(),
                device = device,
                activityKind = ActivityKind.STRENGTH_TRAINING,
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                stringProvider = SyncerTestFactory.stringProvider
            )
        )

        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, session.segments.size)
        assertEquals(Instant.ofEpochSecond(1100), session.segments[0].startTime)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, session.segments[0].segmentType)
        assertEquals(10, session.segments[0].repetitions)
    }

    @Test
    fun aggregateWorkoutKeepsSetSegmentsOnTheSessionRecord() {
        val start = Instant.ofEpochSecond(1000)
        val end = Instant.ofEpochSecond(3000)
        val workout = BaseActivitySummary()
        workout.name = "Legs"
        val records = WorkoutRecordBuilder.buildAggregate(
            WorkoutBuildContext(
                workout = workout,
                activityTrack = null,
                activityPoints = emptyList(),
                sets = listOf(ActivityTrack.SetInfo(1100L, 60.0, 10, null, 1, null, 0, ExerciseCategory.CATEGORY_SQUAT, null)),
                startTime = start,
                endTime = end,
                startOffset = ZoneOffset.UTC,
                endOffset = ZoneOffset.UTC,
                metadata = metadata,
                workoutId = 1L,
                recordVersion = 0L,
                grantedPermissions = emptySet(),
                device = device,
                activityKind = ActivityKind.STRENGTH_TRAINING,
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                stringProvider = SyncerTestFactory.stringProvider
            )
        )

        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, session.segments.size)
        assertEquals(Instant.ofEpochSecond(1100), session.segments[0].startTime)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, session.segments[0].segmentType)
    }

    @Test
    fun aggregateModeDoesNotPassLoadedTrackPointsToPointBasedBuilders() {
        val points = listOf(ActivityPoint())

        assertTrue(
            activityPointsForProcessingMode(
                WorkoutProcessingMode.AGGREGATE,
                points
            ).isEmpty()
        )
        assertEquals(
            points,
            activityPointsForProcessingMode(
                WorkoutProcessingMode.DETAILED,
                points
            )
        )
    }

    @Test
    fun `given blank workout name when building records then uses activity label as title`() {
        val start = Instant.ofEpochSecond(1000)
        val end = Instant.ofEpochSecond(3000)
        val workout = BaseActivitySummary().apply { name = " \t " }
        val expectedTitle = SyncerTestFactory.stringProvider.getString(ActivityKind.STRENGTH_TRAINING.label)
        val context = WorkoutBuildContext(
            workout = workout,
            activityTrack = ActivityTrack(),
            activityPoints = emptyList(),
            sets = emptyList(),
            startTime = start,
            endTime = end,
            startOffset = ZoneOffset.UTC,
            endOffset = ZoneOffset.UTC,
            metadata = metadata,
            workoutId = 1L,
            recordVersion = 0L,
            grantedPermissions = emptySet(),
            device = device,
            activityKind = ActivityKind.STRENGTH_TRAINING,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            stringProvider = SyncerTestFactory.stringProvider
        )

        val detailedTitle = WorkoutRecordBuilder.buildDetailed(context)
            .filterIsInstance<ExerciseSessionRecord>().single().title
        val aggregateTitle = WorkoutRecordBuilder.buildAggregate(context.copy(activityTrack = null))
            .filterIsInstance<ExerciseSessionRecord>().single().title

        assertEquals(expectedTitle, detailedTitle)
        assertEquals(expectedTitle, aggregateTitle)
    }
}
