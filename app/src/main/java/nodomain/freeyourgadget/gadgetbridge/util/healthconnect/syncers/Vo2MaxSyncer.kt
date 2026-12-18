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

import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.Vo2MaxSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.model.Vo2MaxSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

internal object Vo2MaxSyncer : AbstractTimeSampleSyncer<Vo2MaxSample, Vo2MaxRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(Vo2MaxSyncer::class.java)
    override val recordClass: KClass<Vo2MaxRecord> = Vo2MaxRecord::class
    override val sampleClass: KClass<Vo2MaxSample> = Vo2MaxSample::class


    override fun convertSample(
        sample: Vo2MaxSample, offset: ZoneOffset, metadata: Metadata, deviceName: String, recordVersion: Long
    ): Vo2MaxRecord? {
        val value = sample.value.toDouble()
        if (value <= 0.0 || value > 100.0 || !value.isFinite()) {
            logger.skipOutOfRange(deviceName, RecordType.VO2_MAX.displayName, value, ">0..100 ml/kg/min")
            return null
        }

        return Vo2MaxRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            vo2MillilitersPerMinuteKilogram = value,
            measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_OTHER,
            metadata = clientRecordMetadata(metadata, RecordType.VO2_MAX, sample.timestamp, recordVersion)
        )
    }

    override fun clientRecordVersionFor(sample: Vo2MaxSample, syncVersion: Long): Long =
        if (sample is GenericMetricVo2MaxSample) {
            genericMetricRecordVersion(syncVersion)
        } else {
            syncVersion
        }
}

internal fun vo2MaxSampleProvider(
    gbDevice: GBDevice, daoSession: DaoSession
): TimeSampleProvider<out Vo2MaxSample> = CombinedVo2MaxSampleProvider(
    genericMetricProvider = gbDevice.deviceCoordinator.getMetricsSampleProvider(gbDevice, daoSession),
    workoutProvider = gbDevice.deviceCoordinator.getVo2MaxSampleProvider(gbDevice, daoSession)
)

/**
 * Returns both device-reported [MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE] values and
 * workout-summary VO2 max values. Generic samples are tagged by [GenericMetricVo2MaxSample] so
 * [Vo2MaxSyncer] gives them a higher client record version and they win on identity collisions.
 */
private class CombinedVo2MaxSampleProvider(
    private val genericMetricProvider: GenericMetricSampleProvider?,
    private val workoutProvider: Vo2MaxSampleProvider<out Vo2MaxSample>?
) : Vo2MaxSampleProvider<Vo2MaxSample> {
    override fun getAllSamples(timestampFrom: Long, timestampTo: Long): List<Vo2MaxSample> {
        val samples = mutableListOf<Vo2MaxSample>()
        genericMetricProvider?.getAllSamples(
                MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE,
                timestampFrom,
                timestampTo
            ).orEmpty().filter { it.timestamp > timestampFrom && it.timestamp <= timestampTo }
            .forEach { samples.add(it.toVo2MaxSample()) }
        workoutProvider?.getAllSamples(timestampFrom, timestampTo).orEmpty()
            .filter { it.timestamp > timestampFrom && it.timestamp <= timestampTo }
            .forEach { samples.add(it) }

        return samples.sortedBy { it.timestamp }
    }

    override fun getFirstSampleAfter(timestamp: Long): Vo2MaxSample? = earlier(
        genericMetricProvider?.getFirstSampleAfter(
            MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE,
            timestamp
        )?.toVo2MaxSample(),
        workoutProvider?.getFirstSampleAfter(timestamp)
    )

    override fun getFirstSample(): Vo2MaxSample? = earlier(
        genericMetricProvider?.getFirstSample(MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE)?.toVo2MaxSample(),
        workoutProvider?.firstSample
    )

    override fun getLatestSample(): Vo2MaxSample? = later(
        genericMetricProvider?.getLatestSample(MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE)?.toVo2MaxSample(),
        workoutProvider?.latestSample
    )

    override fun getLatestSample(type: Vo2MaxSample.Type, until: Long): Vo2MaxSample? {
        val genericSample = if (type == Vo2MaxSample.Type.ANY) {
            val sample = if (until == 0L) {
                genericMetricProvider?.getLatestSample(MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE)
            } else {
                genericMetricProvider?.getLatestSample(
                    MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE, 0L, until
                )
            }
            sample?.toVo2MaxSample()
        } else {
            null
        }

        return later(genericSample, workoutProvider?.getLatestSample(type, until))
    }

    override fun addSample(timeSample: Vo2MaxSample) = throw UnsupportedOperationException("Read-only sample provider")

    override fun addSamples(timeSamples: List<Vo2MaxSample>) =
        throw UnsupportedOperationException("Read-only sample provider")

    override fun createSample(): Vo2MaxSample = throw UnsupportedOperationException("Read-only sample provider")

    private fun earlier(
        generic: Vo2MaxSample?, workout: Vo2MaxSample?
    ): Vo2MaxSample? = when {
        generic == null -> workout
        workout == null -> generic
        generic.timestamp <= workout.timestamp -> generic
        else -> workout
    }

    private fun later(
        generic: Vo2MaxSample?, workout: Vo2MaxSample?
    ): Vo2MaxSample? = when {
        generic == null -> workout
        workout == null -> generic
        generic.timestamp >= workout.timestamp -> generic
        else -> workout
    }
}

private fun GenericMetricSample.toVo2MaxSample(): Vo2MaxSample =
    GenericMetricVo2MaxSample(timestamp, metricScore.toFloat())

private class GenericMetricVo2MaxSample(
    private val timestamp: Long, private val value: Float
) : Vo2MaxSample {
    override fun getTimestamp(): Long = timestamp

    override fun getType(): Vo2MaxSample.Type = Vo2MaxSample.Type.ANY

    override fun getValue(): Float = value
}
