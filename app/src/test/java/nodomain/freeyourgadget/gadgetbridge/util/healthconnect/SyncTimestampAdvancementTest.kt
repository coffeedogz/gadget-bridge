package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncerStatistics
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SyncTimestampAdvancementTest {

    private val baseEpoch = 1_700_000_000L
    private val baseInstant: Instant = Instant.ofEpochSecond(baseEpoch)

    @Test
    fun checkpoint_advancesCursor_whenPresent() {
        val stats = listOf(
            SyncerStatistics(recordsSynced = 3, recordKind = RecordType.STEPS, checkpoint = baseInstant.plusSeconds(3600))
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()

        assertNotNull(latestRecordTs)
        assertTrue(latestRecordTs!!.isAfter(baseInstant))
    }

    @Test
    fun cursorDoesNotAdvance_whenNoRecordsSynced() {
        val stats = listOf(
            SyncerStatistics(recordsSynced = 0, recordKind = RecordType.SLEEP)
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()

        assertNull(latestRecordTs)
    }

    @Test
    fun multipleStats_usesMaxTimestamp() {
        val earlier = baseInstant.plusSeconds(1000)
        val later = baseInstant.plusSeconds(5000)
        val stats = listOf(
            SyncerStatistics(recordsSynced = 2, recordKind = RecordType.STEPS, checkpoint = earlier),
            SyncerStatistics(recordsSynced = 5, recordKind = RecordType.HEART_RATE, checkpoint = later),
            SyncerStatistics(recordsSynced = 1, recordKind = RecordType.ACTIVE_CALORIES, checkpoint = earlier)
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()

        assertEquals(later, latestRecordTs)
    }

    @Test
    fun mixedNullAndNonNull_usesNonNull() {
        val ts = baseInstant.plusSeconds(7200)
        val stats = listOf(
            SyncerStatistics(recordsSynced = 0, recordKind = RecordType.STEPS),
            SyncerStatistics(recordsSynced = 1, recordKind = RecordType.HEART_RATE, checkpoint = ts),
            SyncerStatistics(recordsSynced = 0, recordKind = RecordType.ACTIVE_CALORIES)
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()

        assertEquals(ts, latestRecordTs)
    }

    @Test
    fun allNullTimestamps_cursorStaysAtCurrentValue() {
        val currentPersisted = baseInstant
        val stats = listOf(
            SyncerStatistics(recordsSynced = 0, recordKind = RecordType.SLEEP),
            SyncerStatistics(recordsSynced = 0, reportCategory = ReportCategory.WORKOUT)
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()
        val newPersisted = if (latestRecordTs != null && latestRecordTs.isAfter(currentPersisted)) {
            latestRecordTs
        } else {
            currentPersisted
        }

        assertEquals(currentPersisted, newPersisted)
    }

    @Test
    fun cursorDoesNotGoBackward_whenLatestIsBeforeCurrent() {
        val currentPersisted = baseInstant.plusSeconds(10000)
        val olderTs = baseInstant.plusSeconds(5000)
        val stats = listOf(
            SyncerStatistics(recordsSynced = 1, recordKind = RecordType.STEPS, checkpoint = olderTs)
        )
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()
        val newPersisted = if (latestRecordTs != null && latestRecordTs.isAfter(currentPersisted)) {
            latestRecordTs
        } else {
            currentPersisted
        }

        assertEquals(currentPersisted, newPersisted)
    }

    @Test
    fun emptyStatsList_cursorStays() {
        val currentPersisted = baseInstant
        val stats = emptyList<SyncerStatistics>()
        val latestRecordTs = stats.mapNotNull { it.checkpoint }.maxOrNull()
        val newPersisted = if (latestRecordTs != null && latestRecordTs.isAfter(currentPersisted)) {
            latestRecordTs
        } else {
            currentPersisted
        }

        assertEquals(currentPersisted, newPersisted)
    }

    @Test
    fun defaultSyncerStatistics_hasNullCheckpoint() {
        val stats = SyncerStatistics()
        assertNull(stats.checkpoint)
    }

    @Test
    fun fromSyncerResults_omitsZeroRecordCategories() {
        val result = DataTypeSliceResult.fromSyncerResults(
            listOf(
                SyncerStatistics(recordsSynced = 0, recordKind = RecordType.STEPS),
                SyncerStatistics(recordsSynced = 2, recordKind = RecordType.HEART_RATE)
            ),
            baseInstant
        )

        assertEquals(mapOf(ReportCategory.HEART_RATE to 2), result.recordsSyncedByCategory)
    }

    @Test
    fun syncerStatistics_preservesCheckpointInCopy() {
        val ts = Instant.ofEpochSecond(baseEpoch + 999)
        val original = SyncerStatistics(recordsSynced = 1, recordKind = RecordType.HEART_RATE_VARIABILITY, checkpoint = ts)
        val copy = original.copy(recordsSynced = 2)

        assertEquals(ts, copy.checkpoint)
        assertEquals(2, copy.recordsSynced)
    }
}

