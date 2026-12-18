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

import nodomain.freeyourgadget.gadgetbridge.R
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal object HealthConnectSyncMessageFormatter {
    private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")

    internal fun reportCategoryName(category: ReportCategory): String = when (category) {
        ReportCategory.STEPS -> "Steps"
        ReportCategory.HEART_RATE -> "HeartRate"
        ReportCategory.ACTIVE_CALORIES -> "ActiveCaloriesBurnedRecord"
        ReportCategory.DISTANCE -> "DistanceRecord"
        ReportCategory.FLOORS_CLIMBED -> "FloorsClimbedRecord"
        ReportCategory.SLEEP -> "Sleep"
        ReportCategory.VO2_MAX -> "Vo2MaxRecord"
        ReportCategory.HEART_RATE_VARIABILITY -> "HeartRateVariabilityRmssdRecord"
        ReportCategory.WEIGHT -> "WeightRecord"
        ReportCategory.HEIGHT -> "HeightRecord"
        ReportCategory.BODY_FAT -> "BodyFatRecord"
        ReportCategory.BONE_MASS -> "BoneMassRecord"
        ReportCategory.BODY_WATER_MASS -> "BodyWaterMassRecord"
        ReportCategory.LEAN_BODY_MASS -> "LeanBodyMassRecord"
        ReportCategory.OXYGEN_SATURATION -> "OxygenSaturationRecord"
        ReportCategory.TEMPERATURE -> "Temperature"
        ReportCategory.RESPIRATORY_RATE -> "RespiratoryRateRecord"
        ReportCategory.RESTING_HEART_RATE -> "RestingHeartRateRecord"
        ReportCategory.BASAL_METABOLIC_RATE -> "BasalMetabolicRateRecord"
        ReportCategory.BLOOD_GLUCOSE -> "BloodGlucoseRecord"
        ReportCategory.BLOOD_PRESSURE -> "BloodPressureRecord"
        ReportCategory.HYDRATION -> "HydrationRecord"
        ReportCategory.BODY_COMPOSITION -> "BodyComposition"
        ReportCategory.WORKOUT -> "Workout"
    }

    internal fun formatStatusMessage(message: String, time: ZonedDateTime): String =
        "${TIME_FORMATTER.format(time)}: $message"

    internal fun formatSliceMessage(
        stringProvider: HealthConnectStringProvider,
        deviceName: String,
        dataType: String,
        start: Instant,
        end: Instant,
        zoneId: ZoneId
    ): String {
        val formatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(zoneId)
        return stringProvider.getString(
            R.string.health_connect_syncing_device_datatype,
            deviceName,
            dataType,
            formatter.format(start),
            formatter.format(end)
        )
    }

    internal fun recordCounts(stats: SyncRunResult): Map<String, Int> = stats.recordsByCategory.entries
        .filter { it.value > 0 }
        .groupBy { reportCategoryName(it.key) }
        .mapValues { (_, entries) -> entries.sumOf { it.value } }

    internal fun failedDataTypeNames(stats: SyncRunResult): List<String> = stats.failedResults
        .map { "${it.deviceAddress}:${it.dataType.name}" }
        .distinct()

    internal fun formatCompletionMessage(
        stats: SyncRunResult,
        stringProvider: HealthConnectStringProvider
    ): String {
        val failedDataTypes = failedDataTypeNames(stats)
        val details = recordCounts(stats).entries
            .sortedByDescending { it.value }
            .joinToString(", ") { "${it.key}: ${it.value}" }
        val completionMessage = when {
            stats.status == SyncRunStatus.COMPLETED_WITH_ERRORS &&
                failedDataTypes.isNotEmpty() &&
                details.isNotEmpty() -> stringProvider.getString(
                    R.string.health_connect_finished_with_stats_and_errors,
                    details,
                    failedDataTypes.joinToString(", ")
                )

            stats.status == SyncRunStatus.COMPLETED_WITH_ERRORS -> {
                val errorDetails = if (failedDataTypes.isNotEmpty()) {
                    " (${failedDataTypes.joinToString(", ")})"
                } else {
                    ""
                }
                stringProvider.getString(R.string.health_connect_finished_with_errors) + errorDetails
            }
            stats.status == SyncRunStatus.NO_DATA || stats.dataTypesProcessed == 0 ->
                stringProvider.getString(R.string.health_connect_finished_no_data)
            details.isNotEmpty() -> stringProvider.getString(R.string.health_connect_finished_with_stats, details)
            else -> stringProvider.getString(R.string.health_connect_finished)
        }

        return if (stats.recordsSkipped > 0) {
            "$completionMessage ${
                stringProvider.getString(
                    R.string.health_connect_skipped_records,
                    stats.recordsSkipped
                )
            }"
        } else {
            completionMessage
        }
    }
}
