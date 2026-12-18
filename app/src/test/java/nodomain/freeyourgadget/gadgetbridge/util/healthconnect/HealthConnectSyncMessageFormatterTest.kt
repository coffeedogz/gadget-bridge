package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class HealthConnectSyncMessageFormatterTest {
    @Test
    fun `record counts aggregate across typed device results`() {
        val statistics = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    "device-a",
                    HealthConnectDataType.ACTIVITY,
                    mapOf(ReportCategory.HEART_RATE to 4, ReportCategory.STEPS to 2),
                    DataTypeRunStatus.Completed(Instant.EPOCH)
                ),
                DataTypeRunResult(
                    "device-b",
                    HealthConnectDataType.ACTIVITY,
                    mapOf(ReportCategory.HEART_RATE to 3),
                    DataTypeRunStatus.Completed(Instant.EPOCH)
                )
            )
        )

        assertEquals(mapOf("HeartRate" to 7, "Steps" to 2), HealthConnectSyncMessageFormatter.recordCounts(statistics))
    }

    @Test
    fun `zero record counts are excluded from aggregate details`() {
        val statistics = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    "device-a",
                    HealthConnectDataType.ACTIVITY,
                    mapOf(ReportCategory.HEART_RATE to 0, ReportCategory.STEPS to 2),
                    DataTypeRunStatus.Completed(Instant.EPOCH)
                ),
                DataTypeRunResult(
                    "device-b",
                    HealthConnectDataType.ACTIVITY,
                    mapOf(ReportCategory.STEPS to 0),
                    DataTypeRunStatus.Completed(Instant.EPOCH)
                )
            )
        )

        assertEquals(mapOf(ReportCategory.STEPS to 2), statistics.recordsByCategory)
        assertEquals(mapOf("Steps" to 2), HealthConnectSyncMessageFormatter.recordCounts(statistics))
    }

    @Test
    fun `every report category has a unique presentation label`() {
        val labels = ReportCategory.entries.map(HealthConnectSyncMessageFormatter::reportCategoryName)

        assertEquals(ReportCategory.entries.size, labels.toSet().size)
        assertEquals("Workout", HealthConnectSyncMessageFormatter.reportCategoryName(ReportCategory.WORKOUT))
        assertEquals("HeartRate", HealthConnectSyncMessageFormatter.reportCategoryName(ReportCategory.HEART_RATE))
    }

    @Test
    fun `completion message includes aggregated skipped-record count`() {
        val result = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    deviceAddress = "device",
                    dataType = HealthConnectDataType.WEIGHT,
                    recordsByCategory = emptyMap(),
                    status = DataTypeRunStatus.Completed(Instant.EPOCH),
                    recordsSkipped = 3
                )
            )
        )

        assertEquals(3, result.recordsSkipped)
        assertTrue(
            HealthConnectSyncMessageFormatter.formatCompletionMessage(result, testHealthConnectStringProvider)
                .contains("${R.string.health_connect_skipped_records} 3")
        )
    }

    @Test
    fun `completed-with-errors message includes successful record details`() {
        val statistics = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    "device",
                    HealthConnectDataType.ACTIVITY,
                    mapOf(ReportCategory.HEART_RATE to 4),
                    DataTypeRunStatus.Completed(Instant.EPOCH)
                ),
                DataTypeRunResult(
                    "device",
                    HealthConnectDataType.WORKOUTS,
                    emptyMap(),
                    DataTypeRunStatus.Failed(IllegalStateException("failed"))
                )
            )
        )

        val message = HealthConnectSyncMessageFormatter.formatCompletionMessage(
            statistics,
            testHealthConnectStringProvider
        )

        assertTrue(message.contains("${R.string.health_connect_finished_with_stats_and_errors}"))
        assertTrue(message.contains("HeartRate: 4"))
        assertTrue(message.contains("device:WORKOUTS"))
    }
}
