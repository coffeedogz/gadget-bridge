package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.ReportCategory
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class HealthConnectSyncerTest {

    @Test
    fun testSyncerStatistics_defaultInitialization() {
        val stats = SyncerStatistics()

        assertEquals(0, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertNull(stats.recordKind)
    }

    @Test
    fun testSyncerStatistics_withRecordsSynced() {
        val stats = SyncerStatistics(recordsSynced = 5, recordKind = RecordType.STEPS)

        assertEquals(5, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertEquals(RecordType.STEPS, stats.recordKind)
    }

    @Test
    fun testSyncerStatistics_withRecordsSkipped() {
        val stats = SyncerStatistics(recordsSkipped = 3, recordKind = RecordType.HEART_RATE)

        assertEquals(0, stats.recordsSynced)
        assertEquals(3, stats.recordsSkipped)
        assertEquals(RecordType.HEART_RATE, stats.recordKind)
    }

    @Test
    fun testSyncerStatistics_withBothSyncedAndSkipped() {
        val stats = SyncerStatistics(
            recordsSynced = 10,
            recordsSkipped = 5,
            recordKind = RecordType.SLEEP
        )

        assertEquals(10, stats.recordsSynced)
        assertEquals(5, stats.recordsSkipped)
        assertEquals(RecordType.SLEEP, stats.recordKind)
    }

    @Test
    fun testSyncerStatistics_withOnlyRecordType() {
        val stats = SyncerStatistics(recordKind = RecordType.WEIGHT)

        assertEquals(0, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertEquals(RecordType.WEIGHT, stats.recordKind)
    }

    @Test
    fun testSyncerStatistics_dataClassEquality() {
        val stats1 = SyncerStatistics(recordsSynced = 5, recordsSkipped = 2, recordKind = RecordType.HEART_RATE_VARIABILITY)
        val stats2 = SyncerStatistics(recordsSynced = 5, recordsSkipped = 2, recordKind = RecordType.HEART_RATE_VARIABILITY)
        val stats3 = SyncerStatistics(recordsSynced = 3, recordsSkipped = 2, recordKind = RecordType.HEART_RATE_VARIABILITY)

        assertEquals(stats1, stats2)
        assertNotEquals(stats1, stats3)
    }

    @Test
    fun testSyncerStatistics_copy() {
        val original = SyncerStatistics(recordsSynced = 10, recordsSkipped = 5, recordKind = RecordType.OXYGEN_SATURATION)
        val copy = original.copy(recordsSynced = 15)

        assertEquals(15, copy.recordsSynced)
        assertEquals(5, copy.recordsSkipped)
        assertEquals(RecordType.OXYGEN_SATURATION, copy.recordKind)

        // Original should be unchanged
        assertEquals(10, original.recordsSynced)
    }

    @Test
    fun testSyncerStatistics_toString() {
        val stats = SyncerStatistics(recordsSynced = 7, recordsSkipped = 3, recordKind = RecordType.BODY_TEMPERATURE)
        val stringRepresentation = stats.toString()

        assertTrue(stringRepresentation.contains("recordsSynced=7"))
        assertTrue(stringRepresentation.contains("recordsSkipped=3"))
        assertTrue(stringRepresentation.contains("recordKind=BODY_TEMPERATURE"))
    }

    @Test
    fun testSyncerStatistics_totalRecords() {
        val stats = SyncerStatistics(recordsSynced = 100, recordsSkipped = 25, reportCategory = ReportCategory.WORKOUT)
        val total = stats.recordsSynced + stats.recordsSkipped

        assertEquals(125, total)
    }

    @Test
    fun testSyncerStatistics_hasWork() {
        val noWork = SyncerStatistics(recordKind = RecordType.STEPS)
        val hasWork = SyncerStatistics(recordsSynced = 1, recordKind = RecordType.STEPS)
        val hasSkipped = SyncerStatistics(recordsSkipped = 1, recordKind = RecordType.STEPS)

        assertEquals(0, noWork.recordsSynced + noWork.recordsSkipped)
        assertTrue((hasWork.recordsSynced + hasWork.recordsSkipped) > 0)
        assertTrue((hasSkipped.recordsSynced + hasSkipped.recordsSkipped) > 0)
    }

    @Test
    fun sliceWriteRange_startIsExclusive() {
        val start = Instant.parse("2026-06-15T00:00:00Z")
        val end = Instant.parse("2026-06-16T00:00:00Z")

        assertFalse(isWithinSliceWriteRange(start, start, end))
    }

    @Test
    fun sliceWriteRange_endIsInclusive() {
        val start = Instant.parse("2026-06-15T00:00:00Z")
        val end = Instant.parse("2026-06-16T00:00:00Z")

        assertTrue(isWithinSliceWriteRange(end, start, end))
    }

    @Test
    fun sliceWriteRange_insideIsIncluded() {
        val start = Instant.parse("2026-06-15T00:00:00Z")
        val end = Instant.parse("2026-06-16T00:00:00Z")

        assertTrue(isWithinSliceWriteRange(start.plusSeconds(1), start, end))
        assertTrue(isWithinSliceWriteRange(end.minusSeconds(1), start, end))
    }

    @Test
    fun sliceWriteRange_outsideIsExcluded() {
        val start = Instant.parse("2026-06-15T00:00:00Z")
        val end = Instant.parse("2026-06-16T00:00:00Z")

        assertFalse(isWithinSliceWriteRange(start.minusSeconds(1), start, end))
        assertFalse(isWithinSliceWriteRange(end.plusSeconds(1), start, end))
    }

    @Test
    fun measuredGenericMetricVersionsOutrankEstimatesAndIncreaseAcrossRuns() {
        val first = genericMetricRecordVersion(100L)
        val second = genericMetricRecordVersion(200L)

        assertEquals((1L shl 62) + 100L, first)
        assertEquals((1L shl 62) + 200L, second)
        assertTrue(first > 200L)
        assertTrue(second > first)
        assertEquals(Long.MAX_VALUE, genericMetricRecordVersion(Long.MAX_VALUE))
    }
}

