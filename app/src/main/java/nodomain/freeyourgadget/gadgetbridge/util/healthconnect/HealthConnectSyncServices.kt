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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailure
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.*
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import java.time.Instant
import kotlin.reflect.KClass

internal data class SampleTimestampBounds(val first: Instant?, val last: Instant?)
internal data class GenericMetricSampleWindow(val samples: List<GenericMetricSample>, val previous: MetricSample?)
internal data class HydrationEntry(val timestamp: Long, val volumeMl: Double, val day: Int)
internal data class BodyCompositionSample(
    val weight: WeightSample,
    val composition: BodyCompositionCalculator.BodyComposition?
)

internal const val WORKOUT_RETRY_BACKOFF_MS = 24 * 60 * 60 * 1000L
internal const val WORKOUT_RETRY_BATCH_SIZE = 50

internal interface HealthConnectSampleReader {
    suspend fun activitySamples(device: GBDevice, startEpochSecond: Int, endEpochSecond: Int): List<ActivitySample>
    suspend fun sleepSessions(device: GBDevice, startEpochSecond: Int, endEpochSecond: Int): List<SleepSession>
    suspend fun <T : TimeSample> timeSamples(
        device: GBDevice,
        kind: RecordType,
        sampleType: KClass<T>,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<T>

    suspend fun <T : TimeSample> genericMetricSamples(
        device: GBDevice,
        metric: MetricSample.Metric,
        sampleType: KClass<T>,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<T>

    suspend fun genericMetricSamplesWithPrevious(
        device: GBDevice,
        metric: MetricSample.Metric,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): GenericMetricSampleWindow

    suspend fun temperatureSamples(
        device: GBDevice,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<TemperatureSample>

    suspend fun hydrationEntries(device: GBDevice, startEpochMilli: Long, endEpochMilli: Long): List<HydrationEntry>
    suspend fun bodyCompositionSamples(
        device: GBDevice,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<BodyCompositionSample>

    suspend fun timestampBounds(
        coordinator: nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator,
        device: GBDevice,
        dataType: HealthConnectDataType,
        now: Instant
    ): SampleTimestampBounds?
}

internal interface HealthConnectUserSettings {
    suspend fun selectedDeviceAddresses(): Set<String>
    suspend fun isDeviceSelected(address: String): Boolean
    suspend fun initialSyncStartEpochSecond(): Long?
    suspend fun detailedWorkoutSyncEnabled(): Boolean
    suspend fun isHealthConnectEnabled(): Boolean
}

internal interface HealthConnectSyncStatusStore {
    suspend fun storeSyncStatus(summary: String, inProgress: Boolean): Boolean
}

internal interface HealthConnectDeviceLookup {
    suspend fun findByAddress(address: String): GBDevice?
    suspend fun allDevices(): List<GBDevice>
    suspend fun databaseId(device: GBDevice): Long? = null
    suspend fun deviceAddressByDatabaseId(databaseId: Long): String? = null
}

internal interface HealthConnectStringProvider {
    fun getString(resourceId: Int, vararg arguments: Any): String
}

internal interface HealthConnectWorkoutRepository {
    suspend fun findWorkouts(
        device: GBDevice,
        start: Instant,
        end: Instant
    ): List<nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary>

    suspend fun findFailedWorkouts(
        device: GBDevice,
        retryBeforeMillis: Long
    ): List<nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary>

    suspend fun loadActivityTrack(
        workout: nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary,
        device: GBDevice
    ): ActivityTrack?

    suspend fun correctElevation(
        workout: nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary,
        device: GBDevice,
        points: List<ActivityPoint>
    )

    suspend fun parseWorkoutSummaries(
        workouts: List<nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary>,
        device: GBDevice
    )

    suspend fun workoutWindows(
        device: GBDevice,
        from: Instant,
        to: Instant,
        useDetailedSync: Boolean
    ): List<nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutWindow>
}

internal interface HealthConnectWorkoutFailureRepository {
    suspend fun failedIds(summaryIds: Set<Long>): Set<Long>
    suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure?
    suspend fun recordFailure(summaryId: Long, deviceId: Long, timestampMillis: Long, error: String)
    suspend fun clearFailure(summaryId: Long)
}

/** Composition-root container; handlers receive narrow dependency bundles from these services per data-type session. */
internal data class HealthConnectSyncServices(
    val sampleReader: HealthConnectSampleReader,
    val permissionStore: HealthConnectPermissionStore,
    val userSettings: HealthConnectUserSettings,
    val statusStore: HealthConnectSyncStatusStore,
    val deviceLookup: HealthConnectDeviceLookup,
    val stringProvider: HealthConnectStringProvider,
    val workoutRepository: HealthConnectWorkoutRepository,
    val workoutFailureRepository: HealthConnectWorkoutFailureRepository,
    val recordWriter: RecordWriter,
)

internal fun interface HealthConnectClientFactory {
    fun create(): HealthConnectClient?
}

internal fun interface HealthConnectPermissionChangeChecker {
    suspend fun checkPermissionChange()
}
