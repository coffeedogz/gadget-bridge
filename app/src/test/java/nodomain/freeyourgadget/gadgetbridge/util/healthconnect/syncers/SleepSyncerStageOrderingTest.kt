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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.testHealthConnectStringProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class SleepSyncerStageOrderingTest {
    private val baseMillis = Instant.parse("2026-06-14T22:00:00Z").toEpochMilli()
    private val hourMillis = 60L * 60L * 1000L

    @Test
    fun unsortedStagesAreOrderedAndUseTheirActualSpan() = runBlocking {
        val session = SleepSession(
            listOf(
                SleepStage(ActivityKind.REM_SLEEP, baseMillis + 2 * hourMillis, baseMillis + 3 * hourMillis),
                SleepStage(ActivityKind.DEEP_SLEEP, baseMillis, baseMillis + hourMillis),
                SleepStage(ActivityKind.LIGHT_SLEEP, baseMillis + hourMillis, baseMillis + 2 * hourMillis)
            )
        )

        val (result, insertedRecords) = syncSleepSession(session)

        assertEquals(1, result.statistics.recordsSynced)
        val record = insertedRecords.filterIsInstance<SleepSessionRecord>().single()
        assertEquals(Instant.ofEpochMilli(baseMillis), record.startTime)
        assertEquals(Instant.ofEpochMilli(baseMillis + 3 * hourMillis), record.endTime)
        assertEquals(
            listOf(baseMillis, baseMillis + hourMillis, baseMillis + 2 * hourMillis),
            record.stages.map { it.startTime.toEpochMilli() }
        )
        assertEquals(
            listOf(baseMillis + hourMillis, baseMillis + 2 * hourMillis, baseMillis + 3 * hourMillis),
            record.stages.map { it.endTime.toEpochMilli() }
        )
    }

    @Test
    fun laterStartingStagesTrimEarlierOverlappingStages() = runBlocking {
        val session = SleepSession(
            listOf(
                SleepStage(ActivityKind.DEEP_SLEEP, baseMillis, baseMillis + 2 * hourMillis),
                SleepStage(ActivityKind.LIGHT_SLEEP, baseMillis + hourMillis, baseMillis + 3 * hourMillis)
            )
        )

        val (result, insertedRecords) = syncSleepSession(session)

        assertEquals(1, result.statistics.recordsSynced)
        val record = insertedRecords.filterIsInstance<SleepSessionRecord>().single()
        assertEquals(Instant.ofEpochMilli(baseMillis), record.startTime)
        assertEquals(Instant.ofEpochMilli(baseMillis + 3 * hourMillis), record.endTime)
        assertEquals(
            listOf(baseMillis, baseMillis + hourMillis),
            record.stages.map { it.startTime.toEpochMilli() }
        )
        assertEquals(
            listOf(baseMillis + hourMillis, baseMillis + 3 * hourMillis),
            record.stages.map { it.endTime.toEpochMilli() }
        )
    }

    @Test
    fun laterStagesWinAcrossChainedOverlaps() = runBlocking {
        val session = SleepSession(
            listOf(
                SleepStage(ActivityKind.DEEP_SLEEP, baseMillis, baseMillis + 4 * hourMillis),
                SleepStage(ActivityKind.LIGHT_SLEEP, baseMillis + hourMillis, baseMillis + 3 * hourMillis),
                SleepStage(ActivityKind.REM_SLEEP, baseMillis + 2 * hourMillis, baseMillis + 5 * hourMillis)
            )
        )

        val (result, insertedRecords) = syncSleepSession(session)

        assertEquals(1, result.statistics.recordsSynced)
        val record = insertedRecords.filterIsInstance<SleepSessionRecord>().single()
        assertEquals(Instant.ofEpochMilli(baseMillis), record.startTime)
        assertEquals(Instant.ofEpochMilli(baseMillis + 5 * hourMillis), record.endTime)
        assertEquals(
            listOf(baseMillis, baseMillis + hourMillis, baseMillis + 2 * hourMillis),
            record.stages.map { it.startTime.toEpochMilli() }
        )
        assertEquals(
            listOf(baseMillis + hourMillis, baseMillis + 2 * hourMillis, baseMillis + 5 * hourMillis),
            record.stages.map { it.endTime.toEpochMilli() }
        )
    }

    @Test
    fun `given no sleep permission when syncing then reports a skipped reason`() = runBlocking {
        val zoneId = ZoneId.of("UTC")
        val runContext = SyncRunContext(
            syncVersion = baseMillis,
            clock = Clock.fixed(Instant.ofEpochMilli(baseMillis), zoneId),
            zoneId = zoneId,
            recordWriter = RecordWriter { _, _ -> 0 }
        )
        val result = SleepSyncer.sync(
            healthConnectClient = Mockito.mock(HealthConnectClient::class.java),
            gbDevice = GBDevice("00:11:22:33:44:55", "Test", "Test", null, DeviceType.TEST),
            metadata = Metadata.unknownRecordingMethod(
                Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
            ),
            offset = zoneId,
            grantedPermissions = emptySet(),
            sleepSessions = emptyList(),
            existingRows = emptyList(),
            runContext = runContext,
            stringProvider = testHealthConnectStringProvider
        )

        assertEquals("Missing write permission for SleepSessionRecord", result.statistics.skippedReason)
    }

    private suspend fun syncSleepSession(session: SleepSession): Pair<SleepSyncResult, List<Record>> {
        val insertedRecords = mutableListOf<Record>()
        val zoneId = ZoneId.of("UTC")
        val clock = Clock.fixed(Instant.ofEpochMilli(baseMillis + 4 * hourMillis), zoneId)
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = zoneId,
            recordWriter = RecordWriter { records, _ ->
                insertedRecords += records
                0
            }
        )
        val metadata = Metadata.unknownRecordingMethod(
            Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
        )
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", null, DeviceType.TEST)
        val result = SleepSyncer.sync(
            healthConnectClient = Mockito.mock(HealthConnectClient::class.java),
            gbDevice = device,
            metadata = metadata,
            offset = ZoneOffset.UTC,
            grantedPermissions = setOf(HealthPermission.getWritePermission(SleepSessionRecord::class)),
            sleepSessions = listOf(session),
            existingRows = emptyList(),
            runContext = runContext,
            stringProvider = testHealthConnectStringProvider
        )
        return result to insertedRecords
    }
}
