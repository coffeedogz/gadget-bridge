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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailure
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.DataTypeSliceResult
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataTypeHandler
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUserSettings
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutFailureRepository
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutRepository
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.WORKOUT_RETRY_BACKOFF_MS
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.ReportCategory
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncDataTypeContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncSliceRequest
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.WorkoutHandlerDependencies
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.testHealthConnectStringProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Date

class RecordedWorkoutSyncerFailureTest {
    @Test
    fun `ineligible failed workout clears its stale failure row`() = kotlinx.coroutines.runBlocking {
        val start = Instant.parse("2025-01-01T01:00:00Z")
        val ineligible = workout(7L, start, start.plusSeconds(600)).apply {
            activityKind = ActivityKind.SLEEP_ANY.code
        }
        val cleared = mutableListOf<Long>()
        val failureRepository = object : HealthConnectWorkoutFailureRepository {
            override suspend fun failedIds(summaryIds: Set<Long>) = emptySet<Long>()
            override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
            override suspend fun recordFailure(
                summaryId: Long,
                deviceId: Long,
                timestampMillis: Long,
                error: String
            ) = Unit

            override suspend fun clearFailure(summaryId: Long) {
                cleared += summaryId
            }
        }
        val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
            HealthConnectWorkoutRepository::class.java
        ) {
            override suspend fun findWorkouts(
                device: GBDevice,
                start: Instant,
                end: Instant
            ): List<BaseActivitySummary> = listOf(ineligible)

            override suspend fun parseWorkoutSummaries(
                workouts: List<BaseActivitySummary>,
                device: GBDevice
            ) = Unit
        }
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val slice = SyncerTestFactory.slice(
            client = Mockito.mock(HealthConnectClient::class.java),
            device = device,
            metadata = Metadata.unknownRecordingMethod(Device(Device.TYPE_WATCH, "Test", "Test")),
            zoneId = ZoneId.of("UTC"),
            start = start.minusSeconds(1),
            end = start.plusSeconds(601),
            permissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
        )

        RecordedWorkoutSyncer.sync(
            slice = slice,
            workoutRepository = workoutRepository,
            userSettings = object : HealthConnectUserSettings {
                override suspend fun selectedDeviceAddresses() = setOf(device.address)
                override suspend fun isDeviceSelected(address: String) = true
                override suspend fun initialSyncStartEpochSecond(): Long? = null
                override suspend fun detailedWorkoutSyncEnabled() = false
                override suspend fun isHealthConnectEnabled() = true
            },
            sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
            workoutFailureRepository = failureRepository,
            stringProvider = testHealthConnectStringProvider
        )

        assertEquals(listOf(7L), cleared)
    }

    @Test
    fun `session rejection persistence failure is rethrown instead of being recorded twice`() =
        kotlinx.coroutines.runBlocking {
            val zoneId = ZoneId.of("UTC")
            val start = Instant.parse("2025-01-01T01:00:00Z")
            val workout = workout(12L, start, start.plusSeconds(600))
            val persistenceFailure = SyncException(
                SyncFailureKind.PERSISTENCE_FAILED,
                "failure store unavailable"
            )
            var recordAttempts = 0
            val failureRepository = object : HealthConnectWorkoutFailureRepository {
                override suspend fun failedIds(summaryIds: Set<Long>) = emptySet<Long>()
                override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
                override suspend fun recordFailure(
                    summaryId: Long,
                    deviceId: Long,
                    timestampMillis: Long,
                    error: String
                ) {
                    recordAttempts++
                    throw persistenceFailure
                }

                override suspend fun clearFailure(summaryId: Long) = Unit
            }
            val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
                HealthConnectWorkoutRepository::class.java
            ) {
                override suspend fun parseWorkoutSummaries(
                    workouts: List<BaseActivitySummary>,
                    device: GBDevice
                ) = Unit
            }
            val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
            val baseSlice = SyncerTestFactory.slice(
                client = Mockito.mock(HealthConnectClient::class.java),
                device = device,
                metadata = Metadata.unknownRecordingMethod(Device(Device.TYPE_WATCH, "Test", "Test")),
                zoneId = zoneId,
                start = start.minusSeconds(1),
                end = start.plusSeconds(601),
                permissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
            )
            val slice = baseSlice.copy(
                runContext = baseSlice.runContext.copy(
                    recordWriter = RecordWriter { _, _ -> 1 }
                )
            )

            val thrown = try {
                RecordedWorkoutSyncer.sync(
                    slice = slice,
                    workoutRepository = workoutRepository,
                    userSettings = object : HealthConnectUserSettings {
                        override suspend fun selectedDeviceAddresses() = setOf(device.address)
                        override suspend fun isDeviceSelected(address: String) = true
                        override suspend fun initialSyncStartEpochSecond(): Long? = null
                        override suspend fun detailedWorkoutSyncEnabled() = false
                        override suspend fun isHealthConnectEnabled() = true
                    },
                    sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                    workoutFailureRepository = failureRepository,
                    stringProvider = testHealthConnectStringProvider,
                    workoutsOverride = listOf(workout)
                )
                throw AssertionError("Expected persistence failure")
            } catch (actual: SyncException) {
                actual
            }

            assertSame(persistenceFailure, thrown)
            assertEquals(1, recordAttempts)
        }

    @Test
    fun `given persisted workout failure when retrying session then retries once and excludes it from later slices`() =
        kotlinx.coroutines.runBlocking {
            val zoneId = ZoneId.of("UTC")
            val sliceStart = Instant.parse("2025-01-01T00:00:00Z")
            val sliceEnd = sliceStart.plusSeconds(24 * 60 * 60L)
            val failedWorkout = workout(1L, sliceStart.minusSeconds(86_400), sliceStart.minusSeconds(85_800))
            val newWorkout = workout(2L, sliceStart.plusSeconds(60), sliceStart.plusSeconds(600))
            val coordinator = Mockito.mock(DeviceCoordinator::class.java)
            val device = object : GBDevice(
                "00:11:22:33:44:55",
                "Test",
                "Test",
                null,
                DeviceType.TEST
            ) {
                override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
            }
            val healthConnectClient = Mockito.mock(HealthConnectClient::class.java)
            val metadata = metadataWithClientRecordNamespace(
                Metadata.unknownRecordingMethod(
                    Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
                ),
                "test-device"
            )
            val clearedFailures = mutableListOf<Long>()
            var observedRetryBeforeMillis: Long? = null
            val failureRepository = object : HealthConnectWorkoutFailureRepository {
                override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> =
                    summaryIds.intersect(setOf(failedWorkout.id!!))
                override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
                override suspend fun recordFailure(
                    summaryId: Long,
                    deviceId: Long,
                    timestampMillis: Long,
                    error: String
                ) = Unit

                override suspend fun clearFailure(summaryId: Long) {
                    clearedFailures.add(summaryId)
                }
            }
            val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
                HealthConnectWorkoutRepository::class.java
            ) {
                override suspend fun findFailedWorkouts(
                    device: GBDevice,
                    retryBeforeMillis: Long
                ): List<BaseActivitySummary> {
                    observedRetryBeforeMillis = retryBeforeMillis
                    return listOf(failedWorkout)
                }

                override suspend fun findWorkouts(
                    device: GBDevice,
                    start: Instant,
                    end: Instant
                ): List<BaseActivitySummary> = listOf(failedWorkout, newWorkout)

                override suspend fun loadActivityTrack(
                    workout: BaseActivitySummary,
                    device: GBDevice
                ): nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack? = null

                override suspend fun parseWorkoutSummaries(
                    workouts: List<BaseActivitySummary>,
                    device: GBDevice
                ) = Unit
            }
            val writtenRecords = mutableListOf<Record>()
            val clock = Clock.fixed(sliceEnd, zoneId)
            val runContext = SyncRunContext(
                syncVersion = clock.millis(),
                clock = clock,
                zoneId = zoneId,
                recordWriter = RecordWriter { records, _ -> writtenRecords.addAll(records); 0 }
            )
            val permissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
            val userSettings = object : HealthConnectUserSettings {
                override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
                override suspend fun isDeviceSelected(address: String): Boolean = true
                override suspend fun initialSyncStartEpochSecond(): Long? = null
                override suspend fun detailedWorkoutSyncEnabled(): Boolean = false
                override suspend fun isHealthConnectEnabled(): Boolean = true
            }
            val session = HealthConnectDataTypeHandler.Workouts.startSession(
                device,
                WorkoutHandlerDependencies(
                    workoutRepository = workoutRepository,
                    userSettings = userSettings,
                    sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                    workoutFailureRepository = failureRepository,
                    stringProvider = testHealthConnectStringProvider
                )
            )
            val execution = SyncDataTypeContext(
                device = device,
                dataType = HealthConnectDataType.WORKOUTS,
                healthConnectClient = healthConnectClient,
                metadata = metadata,
                grantedPermissions = permissions,
                runContext = runContext,
                handler = HealthConnectDataTypeHandler.Workouts,
                session = session
            )
            val slice = SyncSliceContext(
                healthConnectClient = healthConnectClient,
                gbDevice = device,
                metadata = metadata,
                sliceStartBoundary = sliceStart,
                sliceEndBoundary = sliceEnd,
                grantedPermissions = permissions,
                runContext = runContext
            )

            val retryStatistics = session.retryPendingWorkouts(execution)
            assertEquals(1, retryStatistics?.recordsSynced)
            assertNull(retryStatistics?.checkpoint)
            assertEquals(clock.millis() - WORKOUT_RETRY_BACKOFF_MS, observedRetryBeforeMillis)
            assertNull(session.retryPendingWorkouts(execution))

            val currentSlice = session.sync(SyncSliceRequest(slice, sliceStart, sliceEnd))

            assertEquals(1, currentSlice.recordsSyncedByCategory[ReportCategory.WORKOUT])
            assertEquals(2, writtenRecords.size)
            assertEquals(listOf(1L, 2L), clearedFailures)
        }

    @Test
    fun `given a backed-off failed workout when syncing normal slice then it stays deferred`() =
        kotlinx.coroutines.runBlocking {
            val zoneId = ZoneId.of("UTC")
            val sliceStart = Instant.parse("2025-01-01T00:00:00Z")
            val sliceEnd = sliceStart.plusSeconds(24 * 60 * 60L)
            val backedOff = workout(31L, sliceStart.plusSeconds(60), sliceStart.plusSeconds(600))
            val healthy = workout(32L, sliceStart.plusSeconds(900), sliceStart.plusSeconds(1_200))
            val device = GBDevice(
                "00:11:22:33:44:56",
                "Test",
                "Test",
                "Test",
                DeviceType.TEST
            )
            val healthConnectClient = Mockito.mock(HealthConnectClient::class.java)
            val metadata = metadataWithClientRecordNamespace(
                Metadata.unknownRecordingMethod(
                    Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
                ),
                "test-device"
            )
            val recordedFailures = mutableListOf<Long>()
            val clearedFailures = mutableListOf<Long>()
            val failureRepository = object : HealthConnectWorkoutFailureRepository {
                override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> =
                    summaryIds.intersect(setOf(backedOff.id!!))

                override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null

                override suspend fun recordFailure(
                    summaryId: Long,
                    deviceId: Long,
                    timestampMillis: Long,
                    error: String
                ) {
                    recordedFailures += summaryId
                }

                override suspend fun clearFailure(summaryId: Long) {
                    clearedFailures += summaryId
                }
            }
            val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
                HealthConnectWorkoutRepository::class.java
            ) {
                override suspend fun findWorkouts(
                    device: GBDevice,
                    start: Instant,
                    end: Instant
                ): List<BaseActivitySummary> = listOf(backedOff, healthy)

                override suspend fun parseWorkoutSummaries(
                    workouts: List<BaseActivitySummary>,
                    device: GBDevice
                ) = Unit
            }
            val writtenRecords = mutableListOf<Record>()
            val clock = Clock.fixed(sliceEnd, zoneId)
            val runContext = SyncRunContext(
                syncVersion = clock.millis(),
                clock = clock,
                zoneId = zoneId,
                recordWriter = RecordWriter { records, _ -> writtenRecords.addAll(records); 0 }
            )
            val permissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
            val userSettings = object : HealthConnectUserSettings {
                override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
                override suspend fun isDeviceSelected(address: String): Boolean = true
                override suspend fun initialSyncStartEpochSecond(): Long? = null
                override suspend fun detailedWorkoutSyncEnabled(): Boolean = false
                override suspend fun isHealthConnectEnabled(): Boolean = true
            }
            val session = HealthConnectDataTypeHandler.Workouts.startSession(
                device,
                WorkoutHandlerDependencies(
                    workoutRepository = workoutRepository,
                    userSettings = userSettings,
                    sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                    workoutFailureRepository = failureRepository,
                    stringProvider = testHealthConnectStringProvider
                )
            )
            val slice = SyncSliceContext(
                healthConnectClient = healthConnectClient,
                gbDevice = device,
                metadata = metadata,
                sliceStartBoundary = sliceStart,
                sliceEndBoundary = sliceEnd,
                grantedPermissions = permissions,
                runContext = runContext
            )

            val result = session.sync(SyncSliceRequest(slice, sliceStart, sliceEnd))

            assertEquals(1, result.recordsSyncedByCategory[ReportCategory.WORKOUT])
            assertTrue(writtenRecords.single() is ExerciseSessionRecord)
            assertTrue(recordedFailures.isEmpty())
            assertEquals(listOf(healthy.id), clearedFailures)
        }

    @Test
    fun `given one workout fails when syncing slice then later workouts and slice checkpoint still advance`() =
        kotlinx.coroutines.runBlocking {
            val zoneId = ZoneId.of("UTC")
            val sliceStart = Instant.parse("2025-01-01T00:00:00Z")
            val sliceEnd = sliceStart.plusSeconds(24 * 60 * 60L)
            val failedWorkout = workout(1L, sliceStart.plusSeconds(60), sliceStart.plusSeconds(600))
            val successfulWorkout = workout(2L, sliceStart.plusSeconds(900), sliceStart.plusSeconds(1_200))
            val coordinator = Mockito.mock(DeviceCoordinator::class.java)
            val device = object : GBDevice(
                "00:11:22:33:44:55",
                "Test",
                "Test",
                null,
                DeviceType.TEST
            ) {
                override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
            }
            val healthConnectClient = Mockito.mock(HealthConnectClient::class.java)
            val metadata = metadataWithClientRecordNamespace(
                Metadata.unknownRecordingMethod(
                    Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
                ),
                "test-device"
            )
            val storedFailures = mutableListOf<Long>()
            val failureRepository = object : HealthConnectWorkoutFailureRepository {
                override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> = emptySet()
                override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
                override suspend fun recordFailure(
                    summaryId: Long,
                    deviceId: Long,
                    timestampMillis: Long,
                    error: String
                ) {
                    storedFailures.add(summaryId)
                }

                override suspend fun clearFailure(summaryId: Long) = Unit
            }
            val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
                HealthConnectWorkoutRepository::class.java
            ) {
                override suspend fun findWorkouts(
                    device: GBDevice,
                    start: Instant,
                    end: Instant
                ): List<BaseActivitySummary> = listOf(failedWorkout, successfulWorkout)

                override suspend fun loadActivityTrack(
                    workout: BaseActivitySummary,
                    device: GBDevice
                ): nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack? {
                    if (workout.id == failedWorkout.id) throw IllegalStateException("Invalid activity track")
                    return null
                }

                override suspend fun parseWorkoutSummaries(
                    workouts: List<BaseActivitySummary>,
                    device: GBDevice
                ) = Unit
            }
            val writtenRecords = mutableListOf<Record>()
            val clock = Clock.fixed(sliceEnd, zoneId)
            val runContext = SyncRunContext(
                syncVersion = clock.millis(),
                clock = clock,
                zoneId = zoneId,
                recordWriter = RecordWriter { records, _ -> writtenRecords.addAll(records); 0 }
            )
            val slice = SyncSliceContext(
                healthConnectClient = healthConnectClient,
                gbDevice = device,
                metadata = metadata,
                sliceStartBoundary = sliceStart,
                sliceEndBoundary = sliceEnd,
                grantedPermissions = setOf(
                    HealthPermission.getWritePermission(ExerciseSessionRecord::class)
                ),
                runContext = runContext
            )
            val userSettings = object : HealthConnectUserSettings {
                override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
                override suspend fun isDeviceSelected(address: String): Boolean = true
                override suspend fun initialSyncStartEpochSecond(): Long? = null
                override suspend fun detailedWorkoutSyncEnabled(): Boolean = true
                override suspend fun isHealthConnectEnabled(): Boolean = true
            }
            val statistics = RecordedWorkoutSyncer.sync(
                slice = slice,
                workoutRepository = workoutRepository,
                userSettings = userSettings,
                sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                workoutFailureRepository = failureRepository,
                stringProvider = testHealthConnectStringProvider
            )
            val sliceResult = DataTypeSliceResult.fromSyncerResults(listOf(statistics), sliceEnd)

            assertEquals(listOf(1L), storedFailures)
            assertEquals(1, statistics.recordsSynced)
            assertTrue(writtenRecords.single() is ExerciseSessionRecord)
            assertEquals(sliceEnd, statistics.checkpoint)
            assertEquals(sliceEnd, sliceResult.toSliceResult(sliceStart).checkpoint.cursor)
            assertFalse(sliceResult.hasUnresolvedComponents)
            assertTrue(statistics.failures.isEmpty())
        }

    @Test
    fun `permission denied during workout publish is rethrown instead of persisted as a workout failure`() =
        kotlinx.coroutines.runBlocking {
            val zoneId = ZoneId.of("UTC")
            val start = Instant.parse("2025-01-01T01:00:00Z")
            val end = start.plusSeconds(600)
            val workout = workout(1L, start, end)
            val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
            val metadata = metadataWithClientRecordNamespace(
                Metadata.unknownRecordingMethod(
                    Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
                ),
                "test-device"
            )
            val recordedFailures = mutableListOf<Long>()
            val failureRepository = object : HealthConnectWorkoutFailureRepository {
                override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> = emptySet()
                override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
                override suspend fun recordFailure(
                    summaryId: Long,
                    deviceId: Long,
                    timestampMillis: Long,
                    error: String
                ) {
                    recordedFailures += summaryId
                }
                override suspend fun clearFailure(summaryId: Long) = Unit
            }
            val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
                HealthConnectWorkoutRepository::class.java
            ) {
                override suspend fun findWorkouts(
                    device: GBDevice,
                    start: Instant,
                    end: Instant
                ): List<BaseActivitySummary> = listOf(workout)

                override suspend fun parseWorkoutSummaries(
                    workouts: List<BaseActivitySummary>,
                    device: GBDevice
                ) = Unit
            }
            val userSettings = object : HealthConnectUserSettings {
                override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
                override suspend fun isDeviceSelected(address: String): Boolean = true
                override suspend fun initialSyncStartEpochSecond(): Long? = null
                override suspend fun detailedWorkoutSyncEnabled(): Boolean = false
                override suspend fun isHealthConnectEnabled(): Boolean = true
            }
            val baseSlice = SyncerTestFactory.slice(
                client = Mockito.mock(HealthConnectClient::class.java),
                device = device,
                metadata = metadata,
                zoneId = zoneId,
                start = start.minusSeconds(1),
                end = end.plusSeconds(1),
                permissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
            )
            val denied = SyncException(SyncFailureKind.PERMISSION_DENIED, "Permission revoked")
            val slice = baseSlice.copy(
                runContext = baseSlice.runContext.copy(
                    recordWriter = RecordWriter { _, _ -> throw denied }
                )
            )

            val thrown = try {
                RecordedWorkoutSyncer.sync(
                    slice = slice,
                    workoutRepository = workoutRepository,
                    userSettings = userSettings,
                    sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                    workoutFailureRepository = failureRepository,
                    stringProvider = testHealthConnectStringProvider
                )
                null
            } catch (e: SyncException) {
                e
            }

            assertEquals(SyncFailureKind.PERMISSION_DENIED, thrown?.kind)
            assertTrue(recordedFailures.isEmpty())
        }

    @Test
    fun `rejected workout session withholds metrics and records a retryable failure`() =
        kotlinx.coroutines.runBlocking {
            val scenario = syncWorkoutWithMetricRejection(rejectSession = true)

            assertEquals(1, scenario.submittedBatches.size)
            assertTrue(scenario.submittedBatches.single().single() is ExerciseSessionRecord)
            assertEquals(0, scenario.statistics.recordsSynced)
            assertEquals(1, scenario.statistics.recordsSkipped)
            assertEquals(1, scenario.recordedFailures.size)
            assertEquals(1L, scenario.recordedFailures.single().first)
            assertTrue(scenario.recordedFailures.single().second.contains("ExerciseSessionRecord"))
            assertTrue(scenario.clearedFailures.isEmpty())
        }

    @Test
    fun `accepted session is published before rejected metric records clear the failure`() =
        kotlinx.coroutines.runBlocking {
            val scenario = syncWorkoutWithMetricRejection(rejectSession = false)

            assertEquals(2, scenario.submittedBatches.size)
            assertTrue(scenario.submittedBatches[0].single() is ExerciseSessionRecord)
            assertTrue(scenario.submittedBatches[1].single() is HeartRateRecord)
            assertEquals(1, scenario.statistics.recordsSynced)
            assertEquals(1, scenario.statistics.recordsSkipped)
            assertTrue(scenario.recordedFailures.isEmpty())
            assertEquals(listOf(1L), scenario.clearedFailures)
        }

    private data class RejectionScenario(
        val submittedBatches: List<List<Record>>,
        val recordedFailures: List<Pair<Long, String>>,
        val clearedFailures: List<Long>,
        val statistics: SyncerStatistics
    )

    private suspend fun syncWorkoutWithMetricRejection(rejectSession: Boolean): RejectionScenario {
        val zoneId = ZoneId.of("UTC")
        val start = Instant.parse("2025-01-01T01:00:00Z")
        val end = start.plusSeconds(600)
        val workout = workout(1L, start, end, summaryWithHeartRate())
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
        val healthConnectClient = Mockito.mock(HealthConnectClient::class.java)
        val metadata = metadataWithClientRecordNamespace(
            Metadata.unknownRecordingMethod(
                Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
            ),
            "test-device"
        )
        val submittedBatches = mutableListOf<List<Record>>()
        val recordedFailures = mutableListOf<Pair<Long, String>>()
        val clearedFailures = mutableListOf<Long>()
        val failureRepository = object : HealthConnectWorkoutFailureRepository {
            override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> = emptySet()
            override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
            override suspend fun recordFailure(
                summaryId: Long,
                deviceId: Long,
                timestampMillis: Long,
                error: String
            ) {
                recordedFailures += summaryId to error
            }

            override suspend fun clearFailure(summaryId: Long) {
                clearedFailures += summaryId
            }
        }
        val workoutRepository = object : HealthConnectWorkoutRepository by Mockito.mock(
            HealthConnectWorkoutRepository::class.java
        ) {
            override suspend fun findWorkouts(
                device: GBDevice,
                start: Instant,
                end: Instant
            ): List<BaseActivitySummary> = listOf(workout)

            override suspend fun loadActivityTrack(
                workout: BaseActivitySummary,
                device: GBDevice
            ): nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack? = null

            override suspend fun parseWorkoutSummaries(
                workouts: List<BaseActivitySummary>,
                device: GBDevice
            ) = Unit
        }
        val userSettings = object : HealthConnectUserSettings {
            override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
            override suspend fun isDeviceSelected(address: String): Boolean = true
            override suspend fun initialSyncStartEpochSecond(): Long? = null
            override suspend fun detailedWorkoutSyncEnabled(): Boolean = false
            override suspend fun isHealthConnectEnabled(): Boolean = true
        }
        val recordWriter = RecordWriter { records, _ ->
            submittedBatches += records.toList()
            val sessionBatch = records.singleOrNull() is ExerciseSessionRecord
            if (sessionBatch == rejectSession) 1 else 0
        }
        val clock = Clock.fixed(end, zoneId)
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = zoneId,
            recordWriter = recordWriter
        )
        val permissions = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class)
        )
        val slice = SyncSliceContext(
            healthConnectClient = healthConnectClient,
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = start.minusSeconds(1),
            sliceEndBoundary = end.plusSeconds(1),
            grantedPermissions = permissions,
            runContext = runContext
        )

        val statistics = RecordedWorkoutSyncer.sync(
            slice = slice,
            workoutRepository = workoutRepository,
            userSettings = userSettings,
            sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
            workoutFailureRepository = failureRepository,
            stringProvider = testHealthConnectStringProvider
        )
        return RejectionScenario(submittedBatches, recordedFailures, clearedFailures, statistics)
    }

    private fun summaryWithHeartRate(): String = ActivitySummaryData().apply {
        add(ActivitySummaryEntries.HR_AVG, 142, ActivitySummaryEntries.UNIT_BPM, true)
    }.toJson()

    private fun workout(
        id: Long,
        start: Instant,
        end: Instant,
        summaryData: String? = null
    ) = BaseActivitySummary().apply {
        this.id = id
        deviceId = 1L
        name = "Test workout"
        activityKind = ActivityKind.RUNNING.code
        startTime = Date.from(start)
        endTime = Date.from(end)
        this.summaryData = summaryData
    }
}
