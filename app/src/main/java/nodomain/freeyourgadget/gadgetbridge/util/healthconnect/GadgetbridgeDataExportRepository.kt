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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import org.slf4j.LoggerFactory
import java.time.Instant

internal data class GadgetbridgeExportData(
    val steps: List<StepExportValue> = emptyList(),
    val heartRate: List<MeasurementExportValue> = emptyList(),
    val sleep: List<SleepExportValue> = emptyList(),
    val spo2: List<MeasurementExportValue> = emptyList(),
    val hrv: List<MeasurementExportValue> = emptyList(),
    val respiratoryRate: List<MeasurementExportValue> = emptyList(),
    val restingHeartRate: List<MeasurementExportValue> = emptyList(),
    val temperature: List<TemperatureExportValue> = emptyList(),
    val workouts: List<WorkoutExportValue> = emptyList()
)

internal data class StepExportValue(val timestamp: Instant, val steps: Int)
internal data class MeasurementExportValue(val timestamp: Instant, val value: Number)
internal data class SleepExportValue(val timestamp: Instant, val kind: ActivityKind)
internal data class TemperatureExportValue(val timestamp: Instant, val celsius: Double, val type: Int)
internal data class WorkoutExportValue(
    val start: Instant,
    val end: Instant,
    val activityKind: Int,
    val name: String
)

internal fun interface GadgetbridgeDataExportSource {
    suspend fun readData(gbDevice: GBDevice, startInstant: Instant, endInstant: Instant): GadgetbridgeExportData
}

internal class GadgetbridgeDataExportRepository(
    private val acquireDatabase: () -> DBHandler = { GBApplication.acquireDbReadOnly() }
) : GadgetbridgeDataExportSource {
    private val log = LoggerFactory.getLogger(GadgetbridgeDataExportRepository::class.java)

    override suspend fun readData(gbDevice: GBDevice, startInstant: Instant, endInstant: Instant): GadgetbridgeExportData {
        currentCoroutineContext().ensureActive()
        val coordinator = gbDevice.deviceCoordinator

        return acquireDatabase().use { db ->
            currentCoroutineContext().ensureActive()
            val startSeconds = activitySampleProviderEpochSecond(startInstant)
            val endSeconds = activitySampleProviderEpochSecond(endInstant)
            val startMillis = startInstant.toEpochMilli()
            val endMillis = endInstant.toEpochMilli()
            val activitySamples = try {
                coordinator.getSampleProvider(gbDevice, db.daoSession)
                    ?.getAllActivitySamples(startSeconds, endSeconds)
                    ?: emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.error("[HC_SYNC] Failed to get activity samples", e)
                emptyList()
            }
            currentCoroutineContext().ensureActive()

            GadgetbridgeExportData(
                steps = activitySamples.mapNotNull { sample ->
                    sample.steps.takeIf { it > 0 }?.let {
                        StepExportValue(Instant.ofEpochSecond(sample.timestamp.toLong()), it)
                    }
                },
                heartRate = activitySamples.mapNotNull { sample ->
                    sample.heartRate.takeIf { it > 0 && it < 255 }?.let {
                        MeasurementExportValue(Instant.ofEpochSecond(sample.timestamp.toLong()), it)
                    }
                },
                sleep = activitySamples.mapNotNull { sample ->
                    sample.kind.takeIf {
                        it == ActivityKind.DEEP_SLEEP || it == ActivityKind.LIGHT_SLEEP ||
                            it == ActivityKind.REM_SLEEP || it == ActivityKind.AWAKE_SLEEP
                    }?.let { SleepExportValue(Instant.ofEpochSecond(sample.timestamp.toLong()), it) }
                },
                spo2 = readTimeSamples(
                    provider = { coordinator.getSpo2SampleProvider(gbDevice, db.daoSession) },
                    startMillis = startMillis,
                    endMillis = endMillis
                ) { sample ->
                    sample.spo2.takeIf { it in 1..100 }?.let {
                        MeasurementExportValue(Instant.ofEpochMilli(sample.timestamp), it.toDouble())
                    }
                },
                hrv = readTimeSamples(
                    provider = { coordinator.getHrvValueSampleProvider(gbDevice, db.daoSession) },
                    startMillis = startMillis,
                    endMillis = endMillis
                ) { sample ->
                    sample.value.takeIf { it > 0 }?.let {
                        MeasurementExportValue(Instant.ofEpochMilli(sample.timestamp), it.toDouble())
                    }
                },
                respiratoryRate = readTimeSamples(
                    provider = { coordinator.getRespiratoryRateSampleProvider(gbDevice, db.daoSession) },
                    startMillis = startMillis,
                    endMillis = endMillis
                ) { sample ->
                    sample.respiratoryRate.takeIf { it.isFinite() && it > 0 }?.let {
                        MeasurementExportValue(Instant.ofEpochMilli(sample.timestamp), it.toDouble())
                    }
                },
                restingHeartRate = readTimeSamples(
                    provider = { coordinator.getHeartRateRestingSampleProvider(gbDevice, db.daoSession) },
                    startMillis = startMillis,
                    endMillis = endMillis
                ) { sample ->
                    sample.heartRate.takeIf { it > 0 }?.let {
                        MeasurementExportValue(Instant.ofEpochMilli(sample.timestamp), it)
                    }
                },
                temperature = readTimeSamples(
                    provider = { coordinator.getTemperatureSampleProvider(gbDevice, db.daoSession) },
                    startMillis = startMillis,
                    endMillis = endMillis
                ) { sample ->
                    sample.temperature.toDouble().takeIf { it.isFinite() }?.let { celsius ->
                        TemperatureExportValue(
                            timestamp = Instant.ofEpochMilli(sample.timestamp),
                            celsius = celsius,
                            type = sample.temperatureType
                        )
                    }
                },
                workouts = readWorkouts(db, gbDevice, startMillis, endMillis)
            )
        }
    }

    internal suspend fun <T : TimeSample, R> readTimeSamples(
        provider: () -> TimeSampleProvider<out T>?,
        startMillis: Long,
        endMillis: Long,
        converter: (T) -> R?
    ): List<R> {
        currentCoroutineContext().ensureActive()
        val samples = try {
            provider()?.getAllSamples(startMillis, endMillis)?.mapNotNull(converter).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("[HC_SYNC] Failed to export time samples", e)
            emptyList()
        }
        currentCoroutineContext().ensureActive()
        return samples
    }

    private suspend fun readWorkouts(
        db: DBHandler,
        gbDevice: GBDevice,
        startMillis: Long,
        endMillis: Long
    ): List<WorkoutExportValue> {
        currentCoroutineContext().ensureActive()
        val workouts = try {
            val deviceEntity = DBHelper.findDevice(gbDevice, db.daoSession)
                ?: return emptyList()
            val summaries = db.daoSession.baseActivitySummaryDao.queryBuilder()
                .where(
                    BaseActivitySummaryDao.Properties.DeviceId.eq(deviceEntity.id),
                    BaseActivitySummaryDao.Properties.StartTime.ge(java.util.Date(startMillis)),
                    BaseActivitySummaryDao.Properties.StartTime.lt(java.util.Date(endMillis))
                )
                .orderAsc(BaseActivitySummaryDao.Properties.StartTime)
                .list()
            summaries.map { summary ->
                WorkoutExportValue(
                    start = summary.startTime.toInstant(),
                    end = summary.endTime.toInstant(),
                    activityKind = summary.activityKind,
                    name = summary.name ?: ""
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("[HC_SYNC] Failed to export workouts", e)
            emptyList()
        }
        currentCoroutineContext().ensureActive()
        return workouts
    }
}

/**
 * Activity-sample providers expose epoch seconds as [Int]. Clamp the export bounds instead of
 * wrapping dates outside 1901–2038 into an unrelated interval.
 */
internal fun activitySampleProviderEpochSecond(instant: Instant): Int =
    instant.epochSecond
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        .toInt()
