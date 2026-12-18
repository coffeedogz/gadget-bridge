package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutWindow
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutSampleRecordKey
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutSummaryRecordKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Date

class WorkoutDeletionSnapshotTest {
    private val workoutId = 42L
    private val workoutStart = Instant.ofEpochSecond(1_700_000_040L)
    private val workoutEnd = workoutStart.plusSeconds(30 * 60)
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", null, DeviceType.TEST)

    @Test
    fun snapshotCapturesRawPointDistanceIdsInDetailedMode() = runBlocking {
        val track = ActivityTrack().apply {
            addTrackPoint(point(workoutStart.plusSeconds(10), 25.0))
            addTrackPoint(point(workoutStart.plusSeconds(20), 50.0))
        }
        val repository = TestWorkoutRepository(track)

        val snapshot = snapshotWorkoutSummaryForDeletion(
            summary = workout(summaryWithDistance(4040)),
            device = device,
            workoutRepository = repository,
            userSettings = TestSettings(detailedWorkoutSyncEnabled = true)
        )

        assertEquals(1, repository.loadTrackCalls)
        assertEquals(
            setOf(
                distanceWorkoutSampleRecordKey(
                    workoutId,
                    workoutStart.toEpochMilli(),
                    workoutStart.plusSeconds(10).toEpochMilli()
                ),
                distanceWorkoutSampleRecordKey(
                    workoutId,
                    workoutStart.plusSeconds(10).toEpochMilli(),
                    workoutStart.plusSeconds(20).toEpochMilli()
                )
            ),
            snapshot?.distanceRecordKeys
        )
    }

    @Test
    fun snapshotUsesSummaryDistanceIdsInAggregateMode() = runBlocking {
        val repository = TestWorkoutRepository(
            ActivityTrack().apply {
                addTrackPoint(point(workoutStart.plusSeconds(10), 25.0))
            }
        )

        val snapshot = snapshotWorkoutSummaryForDeletion(
            summary = workout(summaryWithDistance(4040)),
            device = device,
            workoutRepository = repository,
            userSettings = TestSettings(detailedWorkoutSyncEnabled = false)
        )

        assertEquals(0, repository.loadTrackCalls)
        assertEquals(
            setOf(distanceWorkoutSummaryRecordKey(workoutId)),
            snapshot?.distanceRecordKeys
        )
    }

    @Test
    fun snapshotLeavesDistanceKeysEmptyWhenPublicationWouldHaveNoDistance() = runBlocking {
        val snapshot = snapshotWorkoutSummaryForDeletion(
            summary = workout(null),
            device = device,
            workoutRepository = TestWorkoutRepository(null),
            userSettings = TestSettings(detailedWorkoutSyncEnabled = true)
        )

        assertTrue(snapshot?.distanceRecordKeys.orEmpty().isEmpty())
    }

    private fun workout(summaryData: ActivitySummaryData?): BaseActivitySummary =
        BaseActivitySummary().apply {
            id = workoutId
            deviceId = 7L
            startTime = Date.from(workoutStart)
            endTime = Date.from(workoutEnd)
            activityKind = ActivityKind.RUNNING.code
            this.summaryData = summaryData?.toJson()
        }

    private fun summaryWithDistance(meters: Number): ActivitySummaryData =
        ActivitySummaryData().apply {
            add(ActivitySummaryEntries.DISTANCE_METERS, meters, ActivitySummaryEntries.UNIT_METERS)
        }

    private fun point(timestamp: Instant, distanceMeters: Double): ActivityPoint =
        ActivityPoint(Date.from(timestamp)).apply {
            distance = distanceMeters
        }

    private class TestSettings(
        private val detailedWorkoutSyncEnabled: Boolean
    ) : HealthConnectUserSettings {
        override suspend fun selectedDeviceAddresses(): Set<String> = emptySet()
        override suspend fun isDeviceSelected(address: String): Boolean = false
        override suspend fun initialSyncStartEpochSecond(): Long? = null
        override suspend fun detailedWorkoutSyncEnabled(): Boolean = detailedWorkoutSyncEnabled
        override suspend fun isHealthConnectEnabled(): Boolean = true
    }

    private class TestWorkoutRepository(
        private val track: ActivityTrack?
    ) : HealthConnectWorkoutRepository {
        var loadTrackCalls = 0
            private set

        override suspend fun findWorkouts(
            device: GBDevice,
            start: Instant,
            end: Instant
        ): List<BaseActivitySummary> = emptyList()

        override suspend fun findFailedWorkouts(
            device: GBDevice,
            retryBeforeMillis: Long
        ): List<BaseActivitySummary> = emptyList()

        override suspend fun loadActivityTrack(
            workout: BaseActivitySummary,
            device: GBDevice
        ): ActivityTrack? {
            loadTrackCalls++
            return track
        }

        override suspend fun correctElevation(
            workout: BaseActivitySummary,
            device: GBDevice,
            points: List<ActivityPoint>
        ) = Unit

        override suspend fun parseWorkoutSummaries(
            workouts: List<BaseActivitySummary>,
            device: GBDevice
        ) = Unit

        override suspend fun workoutWindows(
            device: GBDevice,
            from: Instant,
            to: Instant,
            useDetailedSync: Boolean
        ): List<WorkoutWindow> = emptyList()
    }
}
