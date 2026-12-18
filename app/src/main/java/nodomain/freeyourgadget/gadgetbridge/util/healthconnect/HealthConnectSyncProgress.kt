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

import java.time.Duration
import java.time.Instant

internal data class SyncSliceWindow(val start: Instant, val end: Instant)
internal data class SyncCheckpoint(val cursor: Instant)
internal class SyncCheckpointProgress(initialCursor: Instant) {
    private val recordsSyncedByCategory = mutableMapOf<ReportCategory, Int>()

    var recordsSkipped: Int = 0
        private set

    var cursor: Instant = initialCursor
        private set

    val recordsByCategory: Map<ReportCategory, Int>
        get() = recordsSyncedByCategory.toMap()

    fun recordCompletedSlice(result: SliceResult) {
        recordAdditionalResults(result.recordsSyncedByCategory, result.recordsSkipped)
        cursor = result.checkpoint.cursor
    }

    fun recordAdditionalResults(recordsByCategory: Map<ReportCategory, Int>, recordsSkipped: Int) {
        recordsByCategory.forEach { (category, count) ->
            recordsSyncedByCategory[category] = recordsSyncedByCategory.getOrDefault(category, 0) + count
        }
        this.recordsSkipped += recordsSkipped
    }
}

internal data class SliceResult(
    val checkpoint: SyncCheckpoint,
    val recordsSyncedByCategory: Map<ReportCategory, Int>,
    val recordsSkipped: Int,
    val failures: List<Throwable>
)

internal object HealthConnectSyncProgress {
    internal fun nextSliceWindow(
        start: Instant,
        end: Instant,
        sliceDuration: Duration
    ): SyncSliceWindow? {
        if (!end.isAfter(start)) return null
        val sliceEnd = minOf(start.plus(sliceDuration), end)
        return if (sliceEnd.isAfter(start)) SyncSliceWindow(start, sliceEnd) else null
    }

}
