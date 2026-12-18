package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncerStatistics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class HealthConnectSyncProgressTest {
    @Test
    fun `fully processed no-data slice advances to its end`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val sliceEnd = cursor.plusSeconds(3600)

        assertEquals(
            sliceEnd,
            DataTypeSliceResult.fromSyncerResults(emptyList(), sliceEnd).toSliceResult(cursor).checkpoint.cursor
        )
        assertEquals(
            sliceEnd,
            DataTypeSliceResult.fromSyncerResults(listOf(SyncerStatistics(recordsSkipped = 3)), sliceEnd)
                .toSliceResult(cursor).checkpoint.cursor
        )
    }

    @Test
    fun `completed slice with trailing invalid samples advances cursor to slice end`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val validCheckpoint = cursor
        val sliceEnd = cursor.plusSeconds(24 * 60 * 60L)
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(
                SyncerStatistics(
                    recordsSynced = 2,
                    recordKind = RecordType.STEPS,
                    checkpoint = validCheckpoint
                ),
                SyncerStatistics(recordsSkipped = 10)
            ),
            sliceEnd
        )

        assertEquals(
            sliceEnd,
            result.toSliceResult(cursor).checkpoint.cursor
        )
    }

    @Test
    fun `partial failure withholds the shared checkpoint`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val latest = cursor.plusSeconds(3600)
        val sliceEnd = cursor.plusSeconds(7200)
        val failure = IllegalStateException("one component failed")
        val statistics = listOf(
            SyncerStatistics(recordsSynced = 2, recordsSkipped = 1, checkpoint = latest),
            SyncerStatistics(recordsSynced = 0, checkpoint = cursor.plusSeconds(1800), failures = listOf(failure))
        )
        val result = DataTypeSliceResult.fromSyncerResults(statistics, sliceEnd)

        assertEquals(cursor, result.toSliceResult(cursor).checkpoint.cursor)
        assertEquals(listOf(failure), result.failures)
        assertEquals(true, result.hasUnresolvedComponents)
    }

    @Test
    fun `skipped and no-data components do not block completed components`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val completedCheckpoint = cursor.plusSeconds(1800)
        val sliceEnd = cursor.plusSeconds(3600)
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(
                SyncerStatistics(skippedReason = "missing permission"),
                SyncerStatistics(),
                SyncerStatistics(checkpoint = completedCheckpoint)
            ),
            sliceEnd
        )

        assertEquals(completedCheckpoint, result.toSliceResult(cursor).checkpoint.cursor)
        assertEquals(true, result.componentResults.first() is SliceComponentResult.Skipped)
        assertEquals(true, result.componentResults[1] is SliceComponentResult.CompleteNoData)

        val allSkipped = DataTypeSliceResult.fromSyncerResults(
            listOf(SyncerStatistics(skippedReason = "missing permission")),
            sliceEnd
        )
        assertEquals(sliceEnd, allSkipped.toSliceResult(cursor).checkpoint.cursor)
    }

    @Test
    fun `checkpoint progress aggregates skipped records from completed slices`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val progress = SyncCheckpointProgress(cursor)

        progress.recordCompletedSlice(
            DataTypeSliceResult.fromSyncerResults(listOf(SyncerStatistics(recordsSkipped = 2)), cursor.plusSeconds(60))
                .toSliceResult(cursor)
        )
        progress.recordCompletedSlice(
            DataTypeSliceResult.fromSyncerResults(listOf(SyncerStatistics(recordsSkipped = 3)), progress.cursor.plusSeconds(60))
                .toSliceResult(progress.cursor)
        )

        assertEquals(5, progress.recordsSkipped)
    }

    @Test
    fun `checkpoint advances independently of telemetry fields`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val latest = cursor.plusSeconds(900)
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(SyncerStatistics(recordsSynced = 1, recordKind = RecordType.HEART_RATE, checkpoint = latest)),
            latest
        ).toSliceResult(cursor)

        assertEquals(SyncCheckpoint(latest), result.checkpoint)
        assertEquals(mapOf(ReportCategory.HEART_RATE to 1), result.recordsSyncedByCategory)
    }

    @Test
    fun `aggregate report groups stay separate from concrete record types`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(SyncerStatistics(recordsSynced = 5, reportCategory = ReportCategory.BODY_COMPOSITION)),
            cursor.plusSeconds(60)
        ).toSliceResult(cursor)

        assertEquals(mapOf(ReportCategory.BODY_COMPOSITION to 5), result.recordsSyncedByCategory)
    }

    @Test
    fun `slice result preserves partial failures alongside progress`() {
        val cursor = Instant.parse("2025-01-01T00:00:00Z")
        val checkpoint = cursor.plusSeconds(600)
        val failure = IllegalStateException("one workout failed")

        val sliceEnd = cursor.plusSeconds(3600)
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(
                SyncerStatistics(
                    recordsSynced = 2,
                    reportCategory = ReportCategory.WORKOUT,
                    checkpoint = checkpoint,
                    failures = listOf(failure)
                )
            ),
            sliceEnd
        )

        assertEquals(SyncCheckpoint(cursor), result.toSliceResult(cursor).checkpoint)
        assertEquals(mapOf(ReportCategory.WORKOUT to 2), result.recordsSyncedByCategory)
        assertEquals(listOf(failure), result.failures)
        assertEquals(true, result.hasUnresolvedComponents)
    }

    @Test
    fun `next slice returns consecutive bounded windows`() {
        val start = Instant.parse("2025-01-01T00:00:00Z")
        val end = start.plus(Duration.ofDays(2))

        val firstWindow = requireNotNull(
            HealthConnectSyncProgress.nextSliceWindow(start, end, Duration.ofDays(1))
        )
        assertEquals(SyncSliceWindow(start, start.plus(Duration.ofDays(1))), firstWindow)

        assertEquals(
            SyncSliceWindow(firstWindow.end, end),
            HealthConnectSyncProgress.nextSliceWindow(firstWindow.end, end, Duration.ofDays(1))
        )
        assertNull(HealthConnectSyncProgress.nextSliceWindow(end, end, Duration.ofDays(1)))
    }
}
