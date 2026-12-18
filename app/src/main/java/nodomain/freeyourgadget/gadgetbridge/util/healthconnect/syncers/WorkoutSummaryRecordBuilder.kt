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

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.entries.ActivitySummarySimpleEntry
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.statistics.StatisticsAggregation
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToLong

internal data class WorkoutSummaryRecordContext(
    val startTime: Instant,
    val endTime: Instant,
    val startOffset: ZoneOffset,
    val endOffset: ZoneOffset,
    val zoneId: ZoneId,
    val metadata: Metadata,
    val workoutId: Long,
    val recordVersion: Long,
    val grantedPermissions: Set<String>,
    val deviceName: String,
    val activityKind: ActivityKind,
    val includeActiveCalories: Boolean
)

/** Builds records derived from summary values, independently of workout selection and publishing. */
internal object WorkoutSummaryRecordBuilder {
    private val LOG = LoggerFactory.getLogger(WorkoutSummaryRecordBuilder::class.java)
    private const val MAX_CALORIES_KCAL = 1_000_000.0
    private const val MAX_SPEED_METERS_PER_SECOND = 1_000_000.0
    private const val MAX_CADENCE_PER_MINUTE = 10_000.0

    internal fun buildDetailed(
        summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext, includeSummaryCadence: Boolean
    ): List<Record> = buildList {
        addAll(addCaloriesRecords(summaryData, context))
        if (includeSummaryCadence) addAll(addCadenceRecords(summaryData, context))
    }

    internal fun buildAggregate(
        summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext
    ): List<Record> = buildList {
        addSpeedRecord(summaryData, context)?.let(::add)
        addHeartRateRecord(summaryData, context)?.let(::add)
        addPowerRecord(summaryData, context)?.let(::add)
        addAll(addCaloriesRecords(summaryData, context))
        addAll(addCadenceRecords(summaryData, context))
    }

    private fun addSpeedRecord(summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext): Record? {
        val permission = HealthPermission.getWritePermission(SpeedRecord::class)
        if (permission !in context.grantedPermissions) return null

        val speedCandidates = listOf(
            ActivitySummaryEntries.PACE_AVG_SECONDS_KM,
            ActivitySummaryEntries.SPEED_AVG
        ).mapNotNull { key ->
            summaryData.get(key) as? ActivitySummarySimpleEntry
        }
        val rejectedSpeeds = mutableListOf<Double>()
        var speedAvg: Double? = null
        for (speedEntry in speedCandidates) {
            val speedValue = (speedEntry.value as? Number)?.toDouble() ?: continue
            val unit: String? = speedEntry.unit
            if (unit.isNullOrBlank()) {
                LOG.debug("Ignoring workout summary speed without a unit for device '{}'.", context.deviceName)
                continue
            }
            val candidate = StatisticsAggregation.speedMetersPerSecond(speedValue, unit)
            if (candidate.isFinite() && candidate > 0.0 && candidate <= MAX_SPEED_METERS_PER_SECOND) {
                speedAvg = candidate
                break
            }
            if (candidate != 0.0) rejectedSpeeds.add(candidate)
        }
        if (speedAvg == null) {
            rejectedSpeeds.forEach { rejected ->
                LOG.skipOutOfRange(
                    context.deviceName,
                    "Workout summary speed",
                    "$rejected m/s",
                    ">0..$MAX_SPEED_METERS_PER_SECOND m/s"
                )
            }
            return null
        }

        val midTime = midTime(context)
        val midTimeOffset = context.zoneId.rules.getOffset(midTime)
        LOG.debug(
            "Added SpeedRecord (avg: {} m/s) for workout at {} for device '{}'.",
            speedAvg,
            context.startTime,
            context.deviceName
        )
        return SpeedRecord(
            startTime = midTime,
            startZoneOffset = midTimeOffset,
            endTime = midTime,
            endZoneOffset = midTimeOffset,
            samples = listOf(SpeedRecord.Sample(midTime, Velocity.metersPerSecond(speedAvg))),
            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_SPEED)
        )
    }

    private fun addHeartRateRecord(summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext): Record? {
        val permission = HealthPermission.getWritePermission(HeartRateRecord::class)
        if (permission !in context.grantedPermissions) return null

        val summaryHeartRate = summaryData.getNumber(ActivitySummaryEntries.HR_AVG, 0.0).toDouble()
        if (!summaryHeartRate.isFinite()) {
            LOG.skipOutOfRange(
                context.deviceName, "Workout summary heart rate", summaryHeartRate, "1..300 bpm (255 excluded)"
            )
            return null
        }
        val beatsPerMinute = summaryHeartRate.roundToLong()
        if (beatsPerMinute !in 1L..300L || beatsPerMinute == 255L) {
            if (summaryHeartRate > 0.0) {
                LOG.skipOutOfRange(
                    context.deviceName,
                    "Workout summary heart rate",
                    "$summaryHeartRate bpm",
                    "1..300 bpm (255 excluded)"
                )
            }
            return null
        }

        val midTime = midTime(context)
        val midTimeOffset = context.zoneId.rules.getOffset(midTime)
        LOG.debug(
            "Added summary HeartRateRecord (avg: {} bpm) for workout at {} for device '{}'.",
            beatsPerMinute,
            context.startTime,
            context.deviceName
        )
        return HeartRateRecord(
            startTime = midTime,
            startZoneOffset = midTimeOffset,
            endTime = midTime,
            endZoneOffset = midTimeOffset,
            samples = listOf(HeartRateRecord.Sample(midTime, beatsPerMinute)),
            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE)
        )
    }

    private fun addPowerRecord(summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext): Record? {
        val permission = HealthPermission.getWritePermission(PowerRecord::class)
        if (permission !in context.grantedPermissions) return null

        val averagePower = summaryData.getNumber(ActivitySummaryEntries.AVG_POWER, 0.0).toDouble()
        if (!averagePower.isFinite() || averagePower <= 0.0 || averagePower > 100_000.0) {
            if (averagePower != 0.0) {
                LOG.skipOutOfRange(context.deviceName, "Workout summary power", "$averagePower W", ">0..100000 W")
            }
            return null
        }

        val midTime = midTime(context)
        val midTimeOffset = context.zoneId.rules.getOffset(midTime)
        LOG.debug(
            "Added summary PowerRecord (avg: {} W) for workout at {} for device '{}'.",
            averagePower,
            context.startTime,
            context.deviceName
        )
        return PowerRecord(
            startTime = midTime,
            startZoneOffset = midTimeOffset,
            endTime = midTime,
            endZoneOffset = midTimeOffset,
            samples = listOf(PowerRecord.Sample(midTime, Power.watts(averagePower))),
            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_POWER)
        )
    }

    private fun addCaloriesRecords(
        summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext
    ): List<Record> = buildList {
        if (context.includeActiveCalories) {
            val permission = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
            if (permission in context.grantedPermissions) {
                val calories = summaryData.getNumber(ActivitySummaryEntries.CALORIES_BURNT, 0.0).toDouble()
                if (calories.isFinite() && calories > 0.0 && calories <= MAX_CALORIES_KCAL) {
                    add(
                        ActiveCaloriesBurnedRecord(
                            startTime = context.startTime,
                            startZoneOffset = context.startOffset,
                            endTime = context.endTime,
                            endZoneOffset = context.endOffset,
                            energy = Energy.kilocalories(calories),
                            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_ACTIVE_CALORIES)
                        )
                    )
                    LOG.debug(
                        "Added ActiveCaloriesBurnedRecord ({} kcal) for workout at {} for device '{}'.",
                        calories,
                        context.startTime,
                        context.deviceName
                    )
                } else {
                    if (calories != 0.0) {
                        LOG.skipOutOfRange(
                            context.deviceName,
                            "Workout active calories",
                            "$calories kcal",
                            "0..$MAX_CALORIES_KCAL kcal"
                        )
                    }
                }
            } else {
                LOG.debug("Permission for ActiveCaloriesBurnedRecord not granted for device '{}'.", context.deviceName)
            }
        }

        val totalPermission = HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)
        if (totalPermission in context.grantedPermissions) {
            val active = summaryData.getNumber(ActivitySummaryEntries.CALORIES_BURNT, 0.0).toDouble()
            val resting = summaryData.getNumber(ActivitySummaryEntries.CALORIES_RESTING, 0.0).toDouble()
            val reportedTotal = summaryData.getNumber(ActivitySummaryEntries.CALORIES_TOTAL, 0.0).toDouble()
            val hasValidReportedTotal =
                reportedTotal.isFinite() && reportedTotal > 0.0 && reportedTotal <= MAX_CALORIES_KCAL
            if (hasValidReportedTotal || (active > 0.0 && resting > 0.0)) {
                val total = if (hasValidReportedTotal) reportedTotal else active + resting
                if (total.isFinite() && total <= MAX_CALORIES_KCAL) {
                    add(
                        TotalCaloriesBurnedRecord(
                            startTime = context.startTime,
                            startZoneOffset = context.startOffset,
                            endTime = context.endTime,
                            endZoneOffset = context.endOffset,
                            energy = Energy.kilocalories(total),
                            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_TOTAL_CALORIES)
                        )
                    )
                    LOG.debug(
                        "Added TotalCaloriesBurnedRecord ({} kcal) for workout at {} for device '{}'.",
                        total,
                        context.startTime,
                        context.deviceName
                    )
                } else {
                    LOG.skipOutOfRange(
                        context.deviceName, "Workout total calories", "$total kcal", "0..$MAX_CALORIES_KCAL kcal"
                    )
                }
            } else {
                LOG.debug(
                    "Not syncing TotalCaloriesBurnedRecord - need both active and resting calories (have: active={}, resting={}) for device '{}'",
                    active,
                    resting,
                    context.deviceName
                )
            }
        }
    }

    private fun addCadenceRecords(
        summaryData: ActivitySummaryData, context: WorkoutSummaryRecordContext
    ): List<Record> = buildList {
        val cadenceAverage = summaryData.getNumber(ActivitySummaryEntries.CADENCE_AVG, 0.0).toDouble()
        if (!cadenceAverage.isFinite() || cadenceAverage <= 0.0 || cadenceAverage > MAX_CADENCE_PER_MINUTE) {
            if (cadenceAverage != 0.0) {
                LOG.skipOutOfRange(
                    context.deviceName,
                    "Workout summary cadence",
                    "$cadenceAverage /min",
                    ">0..$MAX_CADENCE_PER_MINUTE /min"
                )
            }
            return@buildList
        }

        val midTime = midTime(context)
        val midTimeOffset = context.zoneId.rules.getOffset(midTime)
        when (val cycleUnit = ActivityKind.getCycleUnit(context.activityKind)) {
            ActivityKind.CycleUnit.STEPS -> {
                if (HealthPermission.getWritePermission(StepsCadenceRecord::class) in context.grantedPermissions) {
                    add(
                        StepsCadenceRecord(
                            startTime = midTime,
                            startZoneOffset = midTimeOffset,
                            endTime = midTime,
                            endZoneOffset = midTimeOffset,
                            samples = listOf(StepsCadenceRecord.Sample(midTime, cadenceAverage)),
                            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_STEPS_CADENCE)
                        )
                    )
                    LOG.debug(
                        "Added StepsCadenceRecord (avg: {} steps/min) for workout at {} for device '{}'.",
                        cadenceAverage,
                        context.startTime,
                        context.deviceName
                    )
                }
            }

            ActivityKind.CycleUnit.REVOLUTIONS -> {
                if (HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class) in context.grantedPermissions) {
                    add(
                        CyclingPedalingCadenceRecord(
                            startTime = midTime,
                            startZoneOffset = midTimeOffset,
                            endTime = midTime,
                            endZoneOffset = midTimeOffset,
                            samples = listOf(CyclingPedalingCadenceRecord.Sample(midTime, cadenceAverage)),
                            metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_CYCLING_CADENCE)
                        )
                    )
                    LOG.debug(
                        "Added CyclingPedalingCadenceRecord (avg: {} rpm) for workout at {} for device '{}'.",
                        cadenceAverage,
                        context.startTime,
                        context.deviceName
                    )
                }
            }

            else -> LOG.debug(
                "Skipping cadence sync for {} activity (cycle unit: {}) - no appropriate Health Connect record type.",
                context.activityKind,
                cycleUnit
            )
        }
    }

    private fun workoutMetadata(context: WorkoutSummaryRecordContext, recordType: RecordType): Metadata =
        WorkoutSyncerUtils.workoutRecordMetadata(context.metadata, recordType, context.workoutId, context.recordVersion)

    private fun midTime(context: WorkoutSummaryRecordContext): Instant =
        context.startTime.plusSeconds((context.endTime.epochSecond - context.startTime.epochSecond) / 2)
}
