/*  Copyright (C) 2025-2026 Gideon Zenz, Thomas Kuehne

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
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.ReportCategory
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID

// Deterministic clientRecordId so re-emitting an overlapping window upserts instead of duplicating.
// version is the clientRecordVersion; callers pass the sync run's wall-clock so a later run
// outranks the value it previously wrote. It must never be the metric value: a downward correction
// would then carry a lower version and be silently ignored, freezing the record at its stale maximum.
internal fun clientRecordMetadata(
    base: Metadata,
    kind: RecordType,
    idKey: Long,
    version: Long
): Metadata = clientRecordMetadata(base, kind, idKey.toString(), version)

internal fun clientRecordMetadata(
    base: Metadata,
    kind: RecordType,
    idKey: String,
    version: Long
): Metadata {
    val device = base.device ?: return base
    val id = clientRecordId(clientRecordNamespace(base), kind, idKey)
    return metadataWithClientRecord(device, id, version, base.recordingMethod)
}

internal fun genericMetricClientRecordMetadata(
    base: Metadata,
    kind: RecordType,
    idKey: Long,
    syncVersion: Long
): Metadata = clientRecordMetadata(base, kind, idKey, genericMetricRecordVersion(syncVersion))

private const val MEASURED_GENERIC_METRIC_VERSION_TIER = 1L shl 62
private const val GENERIC_METRIC_SYNC_VERSION_MASK = MEASURED_GENERIC_METRIC_VERSION_TIER - 1L

/**
 * Versions measured generic-metric records in a higher tier than estimates and other records.
 * A later estimate must never overwrite an earlier measured value for the same client record ID.
 */
internal fun genericMetricRecordVersion(syncVersion: Long): Long =
    MEASURED_GENERIC_METRIC_VERSION_TIER +
        syncVersion.coerceIn(0L, GENERIC_METRIC_SYNC_VERSION_MASK)

private const val CLIENT_RECORD_NAMESPACE_MARKER = "gb-device-uuid:"
private const val CLIENT_RECORD_NAMESPACE_PREFERENCE = "health_connect_client_record_device_uuid"
private val clientRecordNamespaceLock = Any()
private val clientRecordNamespaces = mutableMapOf<String, String>()

/**
 * Creates a per-device metadata carrier for the UUID namespace. This metadata is only an input to
 * syncers; every record sent to Health Connect must replace the marker with its final record ID.
 */
internal fun metadataWithClientRecordNamespace(base: Metadata, gbDevice: GBDevice): Metadata {
    return metadataWithClientRecordNamespace(base, clientRecordNamespaceForDeviceAddress(gbDevice.address))
}

internal fun metadataWithClientRecordNamespace(base: Metadata, namespace: String): Metadata {
    val device = base.device ?: return base
    return metadataWithClientRecord(
        device = device,
        id = CLIENT_RECORD_NAMESPACE_MARKER + namespace,
        version = 0L,
        recordingMethod = base.recordingMethod
    )
}

/** Extracts the UUID marker from the intermediate metadata passed through record builders. */
internal fun clientRecordNamespace(base: Metadata): String =
    base.clientRecordId
        ?.takeIf { it.startsWith(CLIENT_RECORD_NAMESPACE_MARKER) }
        ?.removePrefix(CLIENT_RECORD_NAMESPACE_MARKER)
        ?.takeIf { it.isNotBlank() }
        ?: "unscoped"

/** Preserves the namespace marker when a record changes its recording method. */
internal fun metadataWithRecordingMethod(base: Metadata, recordingMethod: Int): Metadata {
    val device = base.device ?: return base
    val clientRecordId = base.clientRecordId
    return if (clientRecordId == null) {
        when (recordingMethod) {
            Metadata.RECORDING_METHOD_ACTIVELY_RECORDED -> Metadata.activelyRecorded(device)
            Metadata.RECORDING_METHOD_MANUAL_ENTRY -> Metadata.manualEntry(device)
            Metadata.RECORDING_METHOD_UNKNOWN -> Metadata.unknownRecordingMethod(device)
            else -> Metadata.autoRecorded(device)
        }
    } else {
        metadataWithClientRecord(device, clientRecordId, base.clientRecordVersion, recordingMethod)
    }
}

internal fun clientRecordNamespaceForDeviceAddress(deviceAddress: String): String =
    synchronized(clientRecordNamespaceLock) {
        clientRecordNamespaces[deviceAddress]?.let { return@synchronized it }
        val preferences = GBApplication.getDeviceSpecificSharedPrefs(deviceAddress)
        val stored = preferences.getString(CLIENT_RECORD_NAMESPACE_PREFERENCE, null)
        if (!stored.isNullOrEmpty()) {
            try {
                UUID.fromString(stored)
                clientRecordNamespaces[deviceAddress] = stored
                return@synchronized stored
            } catch (_: Exception) {
                // generate a new namespace
            }
        }

        val namespace = UUID.randomUUID().toString()
        check(preferences.edit().putString(CLIENT_RECORD_NAMESPACE_PREFERENCE, namespace).commit()) {
            "Unable to persist the Health Connect device identity"
        }
        clientRecordNamespaces[deviceAddress] = namespace
        namespace
    }

/**
 * Hashes the identity tuple into a Health Connect-safe, fixed-length ID. The hash contains only
 * identity fields, never record values, so a correction still targets the same client record.
 */
internal fun clientRecordId(
    deviceNamespace: String,
    kind: RecordType,
    entityKey: String,
    salt: String? = null
): String {
    val identity = buildString {
        append(deviceNamespace)
        append('\u0000')
        append(kind.idPrefix)
        append('\u0000')
        append(entityKey)
        if (salt != null) {
            append('\u0000')
            append(salt)
        }
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    return buildString(64) {
        append("gb2-")
        for (index in 0 until 30) {
            val value = digest[index].toInt() and 0xff
            append(hex[value ushr 4])
            append(hex[value and 0x0f])
        }
    }
}

internal fun isCanonicalClientRecordId(clientRecordId: String): Boolean = clientRecordId.startsWith("gb2-")

internal fun metadataWithClientRecord(
    device: Device,
    id: String,
    version: Long,
    recordingMethod: Int
): Metadata = when (recordingMethod) {
    Metadata.RECORDING_METHOD_ACTIVELY_RECORDED -> Metadata.activelyRecorded(device, id, version)
    Metadata.RECORDING_METHOD_MANUAL_ENTRY -> Metadata.manualEntry(id, version, device)
    Metadata.RECORDING_METHOD_UNKNOWN -> Metadata.unknownRecordingMethod(id, version, device)
    else -> Metadata.autoRecorded(device, id, version)
}

/** clientRecordId of the per-minute DistanceRecord [DistanceSyncer] writes for the minute starting at [minuteStartEpochSecond]. */
internal fun distanceClientRecordId(deviceNamespace: String, minuteStartEpochSecond: Long): String =
    clientRecordId(deviceNamespace, RecordType.DISTANCE, distanceMinuteRecordKey(minuteStartEpochSecond))

internal fun distanceMinuteRecordKey(minuteStartEpochSecond: Long): String =
    "distance-minute-v1:$minuteStartEpochSecond"

internal fun distanceWorkoutSampleRecordKey(
    workoutId: Long,
    startEpochMilli: Long,
    endEpochMilli: Long
): String = "distance-workout-raw-v1:$workoutId:$startEpochMilli:$endEpochMilli"

internal fun distanceWorkoutPartRecordKey(workoutId: Long, startEpochMilli: Long): String =
    "distance-workout-part-v1:$workoutId:$startEpochMilli"

internal fun distanceWorkoutSummaryRecordKey(workoutId: Long): String =
    "distance-workout-summary-v1:$workoutId"

internal fun distanceWorkoutSampleClientRecordId(
    deviceNamespace: String,
    workoutId: Long,
    startEpochMilli: Long,
    endEpochMilli: Long
): String = clientRecordId(
    deviceNamespace,
    RecordType.DISTANCE,
    distanceWorkoutSampleRecordKey(workoutId, startEpochMilli, endEpochMilli)
)

internal fun distanceWorkoutPartClientRecordId(
    deviceNamespace: String,
    workoutId: Long,
    startEpochMilli: Long
): String = clientRecordId(
    deviceNamespace,
    RecordType.DISTANCE,
    distanceWorkoutPartRecordKey(workoutId, startEpochMilli)
)

internal fun distanceWorkoutSummaryClientRecordId(deviceNamespace: String, workoutId: Long): String =
    clientRecordId(deviceNamespace, RecordType.DISTANCE, distanceWorkoutSummaryRecordKey(workoutId))

internal fun isWithinSliceWriteRange(
    timestamp: Instant,
    sliceStartBoundary: Instant,
    sliceEndBoundary: Instant
): Boolean = timestamp.isAfter(sliceStartBoundary) && !timestamp.isAfter(sliceEndBoundary)

/**
 * Statistics returned by a syncer after processing a slice.
 */
internal data class SyncerStatistics(
    val recordsSynced: Int = 0,
    val recordsSkipped: Int = 0,
    val recordKind: RecordType? = null,
    val reportCategory: ReportCategory? = null,
    val checkpoint: Instant? = null,
    val failures: List<Throwable> = emptyList(),
    val skippedReason: String? = null
)

/** Common, immutable inputs for processing one Health Connect sync slice. */
internal data class SyncSliceContext(
    val healthConnectClient: HealthConnectClient,
    val gbDevice: GBDevice,
    val metadata: Metadata,
    val sliceStartBoundary: Instant,
    val sliceEndBoundary: Instant,
    val grantedPermissions: Set<String>,
    val runContext: SyncRunContext
)

/**
 * Base interface for synchronizing specific data types from Gadgetbridge to Health Connect.
 * This interface defines the common parameters that all syncers need.
 */
internal sealed interface HealthConnectSyncer {
    suspend fun sync(slice: SyncSliceContext, sampleReader: HealthConnectSampleReader): SyncerStatistics

    /** Replays this slice from its look-back boundary for fetching and write-range filtering. */
    suspend fun sync(
        slice: SyncSliceContext,
        sampleReader: HealthConnectSampleReader,
        queryStart: Instant
    ): SyncerStatistics = sync(slice.copy(sliceStartBoundary = queryStart), sampleReader)
}

/**
 * Interface for syncers that require pre-fetched ActivitySample data.
 * Used by syncers that process activity-based data like steps and heart rate.
 */
internal interface ActivitySampleSyncer {
    suspend fun sync(slice: SyncSliceContext, deviceSamples: List<ActivitySample>): SyncerStatistics
}
