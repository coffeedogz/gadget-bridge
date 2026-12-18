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

import java.time.Instant

internal enum class SyncRunStatus {
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    NO_DATA
}

internal enum class DataTypeSkipReason {
    DEVICE_NOT_FOUND,
    UNSUPPORTED_DEVICE,
    NO_PERMISSION,
    NO_STARTING_SAMPLES,
    NO_ENDING_SAMPLES,
    DATA_UNAVAILABLE,
    NO_NEW_DATA
}

internal sealed interface DataTypeRunStatus {
    data class Completed(val checkpoint: Instant?) : DataTypeRunStatus
    data class Skipped(val reason: DataTypeSkipReason) : DataTypeRunStatus
    data class Failed(val cause: Throwable) : DataTypeRunStatus
}

internal data class DataTypeRunResult(
    val deviceAddress: String,
    val dataType: HealthConnectDataType,
    val recordsByCategory: Map<ReportCategory, Int>,
    val status: DataTypeRunStatus,
    val recordsSkipped: Int = 0
) {
    companion object {
        fun skipped(
            deviceAddress: String,
            dataType: HealthConnectDataType,
            reason: DataTypeSkipReason
        ) = DataTypeRunResult(deviceAddress, dataType, emptyMap(), DataTypeRunStatus.Skipped(reason))
    }
}

/** Aggregate record totals span devices; [results] retains each device/data-type outcome. */
internal data class SyncRunResult(
    val results: List<DataTypeRunResult>
) {
    val dataTypesProcessed: Int
        get() = results.count { it.status is DataTypeRunStatus.Completed || it.status is DataTypeRunStatus.Failed }

    val dataTypesSkipped: Int
        get() = results.count { it.status is DataTypeRunStatus.Skipped }

    val recordsByCategory: Map<ReportCategory, Int>
        get() = results
            .flatMap { it.recordsByCategory.entries }
            .groupBy { it.key }
            .mapValues { (_, entries) -> entries.sumOf { it.value } }
            .filterValues { it > 0 }

    val recordsSkipped: Int
        get() = results.sumOf { it.recordsSkipped }

    val failedResults: List<DataTypeRunResult>
        get() = results.filter { it.status is DataTypeRunStatus.Failed }

    val status: SyncRunStatus
        get() = when {
            failedResults.isNotEmpty() -> SyncRunStatus.COMPLETED_WITH_ERRORS
            dataTypesProcessed == 0 -> SyncRunStatus.NO_DATA
            else -> SyncRunStatus.COMPLETED
        }
}

internal sealed interface HealthConnectSyncOutcome {
    data class Success(val statistics: SyncRunResult? = null) : HealthConnectSyncOutcome
    data class Retry(val message: String, val cause: Throwable? = null) : HealthConnectSyncOutcome
    data class PermanentFailure(val message: String, val cause: Throwable? = null) : HealthConnectSyncOutcome
}
