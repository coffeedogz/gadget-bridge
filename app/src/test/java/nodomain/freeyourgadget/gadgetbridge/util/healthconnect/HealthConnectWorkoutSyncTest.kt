/*  Copyright (C) 2026 Dany Mestas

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailure
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSleepSessionDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SleepSessionRow
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.util.Date

class HealthConnectWorkoutSyncTest : TestBase() {
    private val failureRepository = DatabaseHealthConnectWorkoutFailureRepository()

    @Before
    override fun setUp() {
        super.setUp()
        daoSession.healthConnectSyncStateDao.deleteAll()
        daoSession.healthConnectSleepSessionDao.deleteAll()
        daoSession.healthConnectWorkoutSyncFailureDao.deleteAll()
        dbHandler?.close()
        dbHandler = null
    }

    private fun summary(id: Long?, deviceId: Long) =
        BaseActivitySummary().apply {
            this.id = id
            this.deviceId = deviceId
            startTime = Date(1_000_000)
            endTime = Date(2_000_000)
        }

    @Test
    fun workoutWithoutFailureIsNotListed() = runBlocking {
        assertEquals(emptySet<Long>(), failureRepository.failedIds(setOf(10)))
    }

    @Test
    fun failureIsListedUntilCleared() = runBlocking {
        val workout = summary(10, 1)
        val other = summary(11, 1)
        failureRepository.recordFailure(10, 1, 1_000_000L, "boom")

        assertEquals(setOf(10L), failureRepository.failedIds(setOf(10, 11)))
        assertEquals("boom", failureRepository.failureOf(10)?.error)

        failureRepository.clearFailure(10)
        assertEquals(emptySet<Long>(), failureRepository.failedIds(setOf(10, 11)))
        assertNull(failureRepository.failureOf(10))
    }

    @Test
    fun onlyFailuresOfTheGivenSummariesAreListed() = runBlocking {
        failureRepository.recordFailure(10, 1, 1_000_000L, "boom")
        assertEquals(emptySet<Long>(), failureRepository.failedIds(setOf(11)))
    }

    @Test
    fun `given failed workout older than cursor when loading retries then returns only its device workouts`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:11")
        val otherDevice = createDummyGDevice("00:00:00:00:00:12")
        val (deviceId, otherDeviceId) = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(device, db.daoSession).id!! to
                DBHelper.getDevice(otherDevice, db.daoSession).id!!
        }
        val failedWorkout = summary(null, deviceId).apply {
            startTime = Date.from(Instant.parse("2020-01-01T00:00:00Z"))
            endTime = Date.from(Instant.parse("2020-01-01T00:30:00Z"))
        }
        val otherWorkout = summary(null, otherDeviceId).apply {
            startTime = Date.from(Instant.parse("2020-01-02T00:00:00Z"))
            endTime = Date.from(Instant.parse("2020-01-02T00:30:00Z"))
        }
        GBApplication.acquireDB().use { db ->
            db.daoSession.baseActivitySummaryDao.insert(failedWorkout)
            db.daoSession.baseActivitySummaryDao.insert(otherWorkout)
        }
        failureRepository.recordFailure(failedWorkout.id!!, deviceId, 1_000_000L, "boom")
        failureRepository.recordFailure(otherWorkout.id!!, otherDeviceId, 1_000_000L, "boom")

        val workoutRepository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))
        val retries = workoutRepository.findFailedWorkouts(
            device,
            System.currentTimeMillis() - WORKOUT_RETRY_BACKOFF_MS
        )

        assertEquals(listOf(failedWorkout.id), retries.map { it.id })
    }

    @Test
    fun `given recent failed workout when loading retries then defers it`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:13")
        val deviceId = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(device, db.daoSession).id!!
        }
        val now = Instant.parse("2025-01-02T00:00:00Z").toEpochMilli()
        val retryBefore = now - WORKOUT_RETRY_BACKOFF_MS
        val workout = summary(null, deviceId)
        GBApplication.acquireDB().use { db ->
            db.daoSession.baseActivitySummaryDao.insert(workout)
        }
        failureRepository.recordFailure(workout.id!!, deviceId, retryBefore + 1, "recent failure")
        val workoutRepository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))

        assertTrue(workoutRepository.findFailedWorkouts(device, retryBefore).isEmpty())
    }

    @Test
    fun `given more eligible failed workouts than retry cap when loading retries then returns only capped oldest failures`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:14")
        val deviceId = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(device, db.daoSession).id!!
        }
        val now = Instant.parse("2025-01-02T00:00:00Z").toEpochMilli()
        val retryBefore = now - WORKOUT_RETRY_BACKOFF_MS
        val workouts = (0..WORKOUT_RETRY_BATCH_SIZE).map { index ->
            summary(null, deviceId).apply {
                startTime = Date(1_000_000L + index * 1_000L)
                endTime = Date(2_000_000L + index * 1_000L)
            }
        }
        GBApplication.acquireDB().use { db ->
            db.daoSession.baseActivitySummaryDao.insertInTx(workouts)
        }
        workouts.forEachIndexed { index, workout ->
            failureRepository.recordFailure(workout.id!!, deviceId, retryBefore - index, "failure $index")
        }
        val workoutRepository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))

        val retries = workoutRepository.findFailedWorkouts(device, retryBefore)

        assertEquals(WORKOUT_RETRY_BATCH_SIZE, retries.size)
        assertEquals(workouts.drop(1).map { it.id }, retries.map { it.id })
    }

    @Test
    fun `given retry fails when loading retries again then refreshed failure time defers it`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:15")
        val deviceId = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(device, db.daoSession).id!!
        }
        val workout = summary(null, deviceId)
        GBApplication.acquireDB().use { db ->
            db.daoSession.baseActivitySummaryDao.insert(workout)
        }
        val retryTime = Instant.parse("2025-01-02T00:00:00Z").toEpochMilli()
        val retryBefore = retryTime - WORKOUT_RETRY_BACKOFF_MS
        failureRepository.recordFailure(workout.id!!, deviceId, retryBefore, "first failure")
        val workoutRepository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))

        assertEquals(listOf(workout.id), workoutRepository.findFailedWorkouts(device, retryBefore).map { it.id })

        failureRepository.recordFailure(workout.id!!, deviceId, retryTime, "retry failed")

        assertTrue(workoutRepository.findFailedWorkouts(device, retryBefore).isEmpty())
        assertEquals(retryTime, failureRepository.failureOf(workout.id!!)?.failedAt)
    }

    @Test
    fun summariesWithoutIdAreIgnored() = runBlocking {
        assertEquals(emptySet<Long>(), failureRepository.failedIds(emptySet()))
    }

    @Test
    fun `failure lookup handles more ids than the legacy sqlite variable limit`() = runBlocking {
        val summaryIds = (1L..1_200L).toSet()
        GBApplication.acquireDB().use { db ->
            db.daoSession.healthConnectWorkoutSyncFailureDao.insertInTx(
                summaryIds.map { HealthConnectWorkoutSyncFailure(it, 1L, 1_000L, "boom") }
            )
        }

        assertEquals(summaryIds, failureRepository.failedIds(summaryIds))
    }

    @Test
    fun `read-only health connect lookups do not create missing device rows`() = runBlocking {
        val stateRepository = DatabaseHealthConnectSyncStateRepository()
        val workoutRepository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))
        val cursorDevice = createDummyGDevice("00:00:00:00:00:61")
        val sleepDevice = createDummyGDevice("00:00:00:00:00:62")
        val workoutDevice = createDummyGDevice("00:00:00:00:00:63")
        val timestamp = Instant.parse("2025-01-01T00:00:00Z")

        assertNull(stateRepository.loadCursor(cursorDevice, HealthConnectDataType.ACTIVITY))
        assertTrue(stateRepository.loadSleepRows(sleepDevice).isEmpty())
        assertTrue(workoutRepository.findWorkouts(workoutDevice, timestamp, timestamp.plusSeconds(60)).isEmpty())
        assertTrue(workoutRepository.workoutWindows(workoutDevice, timestamp, timestamp.plusSeconds(60), false).isEmpty())

        GBApplication.acquireDbReadOnly().use { db ->
            assertNull(DBHelper.findDevice(cursorDevice, db.daoSession))
            assertNull(DBHelper.findDevice(sleepDevice, db.daoSession))
            assertNull(DBHelper.findDevice(workoutDevice, db.daoSession))
        }
    }

    @Test
    fun `aggregate workout with valid summary distance does not load its activity track`() = runBlocking {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        Mockito.`when`(coordinator.manufacturer).thenReturn("Test")
        val device = object : GBDevice(
            "00:00:00:00:00:71",
            "Summary distance",
            "Summary distance",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        device.setModel("4.0")
        val start = Instant.parse("2025-02-01T10:00:00Z")
        val end = start.plusSeconds(1_800)
        val summaryData = ActivitySummaryData().apply {
            add(ActivitySummaryEntries.DISTANCE_METERS, 5_000, ActivitySummaryEntries.UNIT_METERS)
        }
        val deviceId = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(device, db.daoSession).id!!
        }
        GBApplication.acquireDB().use { db ->
            db.daoSession.baseActivitySummaryDao.insert(
                summary(null, deviceId).apply {
                    startTime = Date.from(start)
                    endTime = Date.from(end)
                    activityKind = ActivityKind.RUNNING.code
                    this.summaryData = summaryData.toJson()
                }
            )
        }
        val repository = DatabaseHealthConnectWorkoutRepository(Mockito.mock(Context::class.java))

        val windows = repository.workoutWindows(
            device,
            start.minusSeconds(1),
            end.plusSeconds(1),
            useDetailedSync = false
        )

        assertEquals(listOf(start to end), windows.map { it.start to it.end })
        Mockito.verify(coordinator, Mockito.never())
            .getActivityTrackProvider(Mockito.eq(device), Mockito.any())
        Unit
    }

    @Test
    fun resettingWorkoutsOfOneDeviceClearsItsFailuresOnly() = runBlocking {
        val device = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(createDummyGDevice("00:00:00:00:00:01"), db.daoSession).id!!
        }
        val other = GBApplication.acquireDB().use { db ->
            DBHelper.getDevice(createDummyGDevice("00:00:00:00:00:02"), db.daoSession).id!!
        }
        val failed = summary(10, device)
        val otherFailed = summary(11, other)
        failureRepository.recordFailure(10, device, 1_000_000L, "boom")
        failureRepository.recordFailure(11, other, 1_000_000L, "boom")

        DatabaseHealthConnectSyncStateRepository().resetSyncState(
            createDummyGDevice("00:00:00:00:00:01"),
            HealthConnectDataType.WORKOUTS
        )

        assertEquals(setOf(11L), failureRepository.failedIds(setOf(10, 11)))
        assertNull(failureRepository.failureOf(10))
    }

    @Test
    fun `resetting sleep state rolls back cursor when identity deletion fails`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:03")
        val repository = DatabaseHealthConnectSyncStateRepository()
        val timestamp = Instant.parse("2025-01-01T00:00:00Z")
        val sleepRow = SleepSessionRow(
            clientRecordId = "sleep-record-id",
            startTime = Instant.ofEpochSecond(1_000),
            endTime = Instant.ofEpochSecond(2_000)
        )
        val triggerName = "FAIL_HEALTH_CONNECT_SLEEP_SESSION_DELETE"
        repository.commitProgress(device, HealthConnectDataType.SLEEP, timestamp, listOf(sleepRow))
        GBApplication.acquireDB().use { db ->
            db.daoSession.database.execSQL("DROP TRIGGER IF EXISTS $triggerName")
            db.daoSession.database.execSQL(
                "CREATE TRIGGER $triggerName BEFORE DELETE ON ${HealthConnectSleepSessionDao.TABLENAME} " +
                    "BEGIN SELECT RAISE(ABORT, 'delete failed'); END"
            )
        }

        try {
            assertThrows(Exception::class.java) {
                runBlocking { repository.resetSyncState(device, HealthConnectDataType.SLEEP) }
            }
            assertEquals(timestamp, repository.loadCursor(device, HealthConnectDataType.SLEEP))
            assertEquals(listOf(sleepRow), repository.loadSleepRows(device))
        } finally {
            GBApplication.acquireDB().use { db ->
                db.daoSession.database.execSQL("DROP TRIGGER IF EXISTS $triggerName")
            }
        }
    }
}
