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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.*
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.*
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import java.time.Instant
import java.util.Date
import kotlin.reflect.KClass

internal class HealthConnectDatabaseSampleReader : HealthConnectSampleReader {
    override suspend fun activitySamples(
        device: GBDevice,
        startEpochSecond: Int,
        endEpochSecond: Int
    ): List<ActivitySample> =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = device.deviceCoordinator.getSampleProvider(device, db.daoSession)
                provider?.getAllActivitySamples(startEpochSecond, endEpochSecond).orEmpty()
            }
        }

    override suspend fun sleepSessions(
        device: GBDevice,
        startEpochSecond: Int,
        endEpochSecond: Int
    ): List<SleepSession> =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDbReadOnly().use { db ->
                device.deviceCoordinator.getSleepSessionProvider(device, db.daoSession)
                    .getSleepSessions(startEpochSecond, endEpochSecond)
            }
        }

    override suspend fun <T : TimeSample> timeSamples(
        device: GBDevice,
        kind: RecordType,
        sampleType: KClass<T>,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<T> = withContext(Dispatchers.IO) {
        GBApplication.acquireDbReadOnly().use { db ->
            val provider =
                HealthConnectDataTypeRegistry.timeSampleProvider(kind, device.deviceCoordinator, device, db.daoSession)
                    ?: return@use emptyList()
            provider.getAllSamples(startEpochMilli, endEpochMilli)
                .map { it.checkedAs(sampleType, "${kind.displayName} provider") }
        }
    }

    override suspend fun <T : TimeSample> genericMetricSamples(
        device: GBDevice,
        metric: MetricSample.Metric,
        sampleType: KClass<T>,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<T> = withContext(Dispatchers.IO) {
        GBApplication.acquireDbReadOnly().use { db ->
            val provider =
                device.deviceCoordinator.getMetricsSampleProvider(device, db.daoSession) ?: return@use emptyList()
            provider.getAllSamples(metric, startEpochMilli, endEpochMilli)
                .map { it.checkedAs(sampleType, "$metric metric provider") }
        }
    }

    override suspend fun genericMetricSamplesWithPrevious(
        device: GBDevice,
        metric: MetricSample.Metric,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): GenericMetricSampleWindow = withContext(Dispatchers.IO) {
        GBApplication.acquireDbReadOnly().use { db ->
            val provider = device.deviceCoordinator.getMetricsSampleProvider(device, db.daoSession)
                ?: return@use GenericMetricSampleWindow(emptyList(), null)
            GenericMetricSampleWindow(
                samples = provider.getAllSamples(metric, startEpochMilli, endEpochMilli),
                previous = provider.getLatestSampleBefore(metric, startEpochMilli)
            )
        }
    }

    override suspend fun temperatureSamples(
        device: GBDevice,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<TemperatureSample> =
        timeSamples(device, RecordType.BODY_TEMPERATURE, TemperatureSample::class, startEpochMilli, endEpochMilli)

    override suspend fun hydrationEntries(
        device: GBDevice,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<HydrationEntry> =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = device.deviceCoordinator.getHydrationSampleProvider(device, db.daoSession)
                    ?: return@use emptyList()
                provider.getAllSamples(startEpochMilli, endEpochMilli).map { sample ->
                    HydrationEntry(
                        timestamp = sample.timestamp,
                        volumeMl = sample.volumeMl,
                        day = sample.day
                    )
                }
            }
        }

    override suspend fun bodyCompositionSamples(
        device: GBDevice,
        startEpochMilli: Long,
        endEpochMilli: Long
    ): List<BodyCompositionSample> = withContext(Dispatchers.IO) {
        // BodyCompositionEstimates.composition() resolves the user through DBHelper, which may
        // persist identity attributes. Do not perform that lookup under the shared read lock.
        GBApplication.acquireDB().use { db ->
            val provider = device.deviceCoordinator.getWeightSampleProvider(device, db.daoSession)
                ?: return@use emptyList()
            provider.getAllSamples(startEpochMilli, endEpochMilli).map { weight ->
                BodyCompositionSample(weight, BodyCompositionEstimates.composition(db.daoSession, weight))
            }
        }
    }

    override suspend fun timestampBounds(
        coordinator: DeviceCoordinator,
        device: GBDevice,
        dataType: HealthConnectDataType,
        now: Instant
    ): SampleTimestampBounds = withContext(Dispatchers.IO) {
        GBApplication.acquireDbReadOnly().use { db ->
            val source = resolveSampleSource(coordinator, device, db, dataType, now)
            SampleTimestampBounds(source?.firstTimestamp, source?.lastTimestamp)
        }
    }

    private sealed interface ResolvedSampleSource {
        val firstTimestamp: Instant?
        val lastTimestamp: Instant?

        data class GenericMetric(
            val provider: GenericMetricSampleProvider,
            val metric: MetricSample.Metric
        ) : ResolvedSampleSource {
            override val firstTimestamp: Instant?
                get() = provider.getFirstSampleAfter(
                    metric,
                    HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS
                )?.timestamp
                    ?.takeIf { it > HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS }?.let(Instant::ofEpochMilli)
            override val lastTimestamp: Instant?
                get() = provider.getLatestSample(metric)?.timestamp
                    ?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        }

        data class TimeSamples(val provider: TimeSampleProvider<*>) : ResolvedSampleSource {
            override val firstTimestamp: Instant?
                get() = provider.getFirstSampleAfter(
                    HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS
                )?.timestamp
                    ?.takeIf { it > HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS }?.let(Instant::ofEpochMilli)
            override val lastTimestamp: Instant?
                get() = provider.getLatestSample()?.timestamp
                    ?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        }

        data class ActivitySamples(val provider: SampleProvider<*>) : ResolvedSampleSource {
            override val firstTimestamp: Instant?
                get() = provider
                    .getFirstActivitySample(HealthConnectSyncRange.MIN_VALID_SAMPLE_SECONDS.toInt())?.timestamp
                    ?.takeIf { it > HealthConnectSyncRange.MIN_VALID_SAMPLE_SECONDS }
                    ?.let { Instant.ofEpochSecond(it.toLong()) }
            override val lastTimestamp: Instant?
                get() = provider.latestActivitySample?.timestamp
                    ?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.toLong()) }
        }

        data class SleepSessions(val bounds: SleepSessionTimestampBounds) : ResolvedSampleSource {
            override val firstTimestamp: Instant?
                get() = bounds.firstStartTime
                    .takeIf { it > HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS }?.let(Instant::ofEpochMilli)
            override val lastTimestamp: Instant?
                get() = bounds.lastEndTime
                    .takeIf { it > HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS }?.let(Instant::ofEpochMilli)
        }

        data class Workouts(val dao: BaseActivitySummaryDao, val deviceId: Long?) : ResolvedSampleSource {
            override val firstTimestamp: Instant?
                get() = dao.queryBuilder()
                    .where(
                        BaseActivitySummaryDao.Properties.DeviceId.eq(deviceId),
                        BaseActivitySummaryDao.Properties.StartTime.gt(
                            Date(HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS)
                        )
                    )
                    .orderAsc(BaseActivitySummaryDao.Properties.StartTime)
                    .limit(1).list().firstOrNull()?.startTime?.toInstant()
            override val lastTimestamp: Instant?
                get() = dao.queryBuilder()
                    .where(
                        BaseActivitySummaryDao.Properties.DeviceId.eq(deviceId),
                        BaseActivitySummaryDao.Properties.EndTime.gt(
                            Date(HealthConnectSyncRange.MIN_VALID_SAMPLE_MILLIS)
                        )
                    )
                    .orderDesc(BaseActivitySummaryDao.Properties.EndTime)
                    .limit(1).list().firstOrNull()?.endTime?.toInstant()
        }
    }

    private fun resolveSampleSource(
        coordinator: DeviceCoordinator,
        device: GBDevice,
        db: DBHandler,
        dataType: HealthConnectDataType,
        now: Instant
    ): ResolvedSampleSource? = when (val source = HealthConnectDataTypeRegistry.definition(dataType).sampleSource) {
        SampleSourceDefinition.ActivitySamples -> coordinator.getSampleProvider(device, db.daoSession)
            ?.let(ResolvedSampleSource::ActivitySamples)

        SampleSourceDefinition.SleepSessions -> coordinator.getSleepSessionProvider(device, db.daoSession)
            .let { provider ->
                val nowSeconds = now.epochSecond.coerceAtMost(Int.MAX_VALUE.toLong() - 1L).toInt() + 1
                provider.getSleepSessionTimestampBounds(
                    HealthConnectSyncRange.MIN_VALID_SAMPLE_SECONDS.toInt(),
                    nowSeconds
                )
                    ?.let(ResolvedSampleSource::SleepSessions)
            }

        is SampleSourceDefinition.GenericMetric -> coordinator.getMetricsSampleProvider(device, db.daoSession)
            ?.let { ResolvedSampleSource.GenericMetric(it, source.metric) }

        is SampleSourceDefinition.TimeSamples -> HealthConnectDataTypeRegistry.timeSampleProvider(
            source.recordType,
            coordinator,
            device,
            db.daoSession
        )?.let(ResolvedSampleSource::TimeSamples)

        SampleSourceDefinition.Workouts -> {
            DBHelper.findDevice(device, db.daoSession)?.let { deviceEntity ->
                ResolvedSampleSource.Workouts(db.daoSession.baseActivitySummaryDao, deviceEntity.id)
            }
        }
    }
}

private fun <T : TimeSample> TimeSample.checkedAs(sampleType: KClass<T>, sourceName: String): T {
    if (!sampleType.isInstance(this)) {
        throw SyncException(
            kind = SyncFailureKind.INVALID_RECORD,
            message = "$sourceName returned ${this::class.java.name}; expected ${sampleType.qualifiedName}."
        )
    }
    return requireNotNull(sampleType.java.cast(this)) { "$sourceName could not be cast to ${sampleType.qualifiedName}." }
}
