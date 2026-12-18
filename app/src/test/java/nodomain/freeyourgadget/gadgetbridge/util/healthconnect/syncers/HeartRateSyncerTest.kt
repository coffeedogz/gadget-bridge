package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

class HeartRateSyncerTest {

    private val zoneId: ZoneId = ZoneId.of("UTC")
    private val gbDevice = GBDevice("00:11:22:33:44:55", "Testie", "Testie Alias", "Test Folder", DeviceType.TEST)
    private val metadata: Metadata = Metadata.unknownRecordingMethod(
        Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test")
    )
    private val grantedPermissions = setOf(HealthPermission.getWritePermission(HeartRateRecord::class))

    private fun hrSample(ts: Int, bpm: Int): ActivitySample =
        object : ActivitySample {
            override fun getTimestamp(): Int = ts
            override fun getProvider(): nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider<*>? = null
            override fun getRawKind(): Int = ActivityKind.UNKNOWN.code
            override fun getKind(): ActivityKind = ActivityKind.UNKNOWN
            override fun getRawIntensity(): Int = 0
            override fun getIntensity(): Float = 0f
            override fun getSteps(): Int = 0
            override fun getDistanceCm(): Int = 0
            override fun getActiveCalories(): Int = 0
            override fun getHeartRate(): Int = bpm
            override fun setHeartRate(value: Int) {}
        }

    private fun syncInto(
        client: CapturingClient,
        startTs: Int,
        endTs: Int,
        samples: List<ActivitySample>,
        zone: ZoneId = zoneId
    ) = runBlocking { syncStats(client, startTs, endTs, samples, zone) }

    private suspend fun syncStats(
        client: CapturingClient,
        startTs: Int,
        endTs: Int,
        samples: List<ActivitySample>,
        zone: ZoneId = zoneId
    ) = HeartRateSyncer.sync(
        SyncerTestFactory.slice(
            client = client,
            device = gbDevice,
            metadata = metadata,
            zoneId = zone,
            start = Instant.ofEpochSecond(startTs.toLong()),
            end = Instant.ofEpochSecond(endTs.toLong()),
            permissions = grantedPermissions
        ),
        samples
    )

    private fun syncSamples(startTs: Int, endTs: Int, samples: List<ActivitySample>): List<Long> {
        val client = CapturingClient()
        syncInto(client, startTs, endTs, samples)
        return bpmOf(client)
    }

    private fun bpmOf(client: CapturingClient): List<Long> = client.inserted
        .filterIsInstance<HeartRateRecord>()
        .flatMap { it.samples }
        .map { it.beatsPerMinute }

    private fun syncBpm(values: List<Int>): List<Long> {
        val baseTs = 1_700_000_000
        val samples = values.mapIndexed { i, bpm -> hrSample(baseTs + i * 60, bpm) }
        return syncSamples(baseTs - 1, baseTs + values.size * 60, samples)
    }

    @Test
    fun sentinel255_isNotSynced() {
        val bpm = syncBpm(listOf(60, 255, 62))
        assertTrue("255 sentinel must not reach Health Connect", 255L !in bpm)
        assertEquals(listOf(60L, 62L), bpm)
    }

    @Test
    fun zero_isNotSynced() {
        val bpm = syncBpm(listOf(60, 0, 62))
        assertEquals(listOf(60L, 62L), bpm)
    }

    @Test
    fun validRange_isSynced() {
        val bpm = syncBpm(listOf(1, 299, 300))
        assertEquals(listOf(1L, 299L, 300L), bpm)
    }

    @Test
    fun retryUsesStableClientRecordId() {
        val baseTs = 1_700_000_000
        val samples = listOf(hrSample(baseTs, 60), hrSample(baseTs + 60, 62))
        val client = CapturingClient()

        syncInto(client, baseTs - 1, baseTs + 600, samples)
        syncInto(client, baseTs - 1, baseTs + 600, samples)

        val clientRecordIds = client.inserted
            .filterIsInstance<HeartRateRecord>()
            .map { it.metadata.clientRecordId }
        assertEquals(2, clientRecordIds.size)
        assertTrue(clientRecordIds.first() != null)
        assertEquals(clientRecordIds.first(), clientRecordIds.last())
    }

    @Test
    fun aboveHcLimit_isNotSynced() {
        val bpm = syncBpm(listOf(60, 301, 62))
        assertEquals(listOf(60L, 62L), bpm)
    }

    @Test
    fun `given not measured and out of slice values when syncing then only in slice invalid values are skipped`() = runBlocking {
        val start = 1_700_000_000
        val client = CapturingClient()
        val stats = syncStats(
            client,
            start,
            start + 120,
            listOf(
                hrSample(start + 10, ActivitySample.NOT_MEASURED),
                hrSample(start + 20, 0),
                hrSample(start + 30, 255),
                hrSample(start + 40, 301),
                hrSample(start + 121, 500)
            )
        )

        assertEquals(2, stats.recordsSkipped)
        assertTrue(client.inserted.none { it is HeartRateRecord })
    }

    @Test
    fun sampleAtSliceStart_isNotResynced() {
        val baseTs = 1_700_000_000
        val samples = listOf(hrSample(baseTs, 60), hrSample(baseTs + 60, 62))
        val bpm = syncSamples(baseTs, baseTs + 600, samples)
        assertEquals(listOf(62L), bpm)
    }

    @Test
    fun sampleAtSliceEnd_isSynced() {
        val baseTs = 1_700_000_000
        val samples = listOf(hrSample(baseTs, 60), hrSample(baseTs + 60, 62))
        val bpm = syncSamples(baseTs - 1, baseTs + 60, samples)
        assertEquals(listOf(60L, 62L), bpm)
    }

    @Test
    fun adjacentSlices_writeBoundarySampleOnce() {
        val baseTs = 1_700_000_000
        val samples = listOf(hrSample(baseTs, 60), hrSample(baseTs + 60, 62), hrSample(baseTs + 120, 64))
        val client = CapturingClient()
        syncInto(client, baseTs - 1, baseTs + 60, samples)
        syncInto(client, baseTs + 60, baseTs + 600, samples)
        assertEquals(listOf(60L, 62L, 64L), bpmOf(client))
    }

    @Test
    fun nextRunFromCursor_doesNotResyncLastSample() {
        val baseTs = 1_700_000_000
        val samples = listOf(hrSample(baseTs, 60), hrSample(baseTs + 60, 62))
        val client = CapturingClient()
        val first = runBlocking {
            HeartRateSyncer.sync(
                SyncerTestFactory.slice(
                    client = client,
                    device = gbDevice,
                    metadata = metadata,
                    zoneId = zoneId,
                    start = Instant.ofEpochSecond(baseTs - 1L),
                    end = Instant.ofEpochSecond(baseTs + 600L),
                    permissions = grantedPermissions
                ),
                samples
            )
        }
        assertEquals(Instant.ofEpochSecond(baseTs + 60L), first.checkpoint)
        val withNewSample = samples + hrSample(baseTs + 120, 64)
        syncInto(client, first.checkpoint!!.epochSecond.toInt(), baseTs + 600, withNewSample)
        assertEquals(listOf(60L, 62L, 64L), bpmOf(client))
    }

    @Test
    fun utcDaysGroupSamplesInsteadOfLocalDaysAndGapsDoNotSplitRecords() {
        val localZone = ZoneId.of("America/Los_Angeles")
        val utcMidnight = Instant.parse("2025-01-01T00:00:00Z")
        val samples = listOf(
            hrSample((utcMidnight.epochSecond - 600).toInt(), 60),
            hrSample((utcMidnight.epochSecond + 600).toInt(), 62),
            hrSample((utcMidnight.epochSecond + 2400).toInt(), 64)
        )
        val client = CapturingClient()

        syncInto(
            client,
            (utcMidnight.epochSecond - 3600).toInt(),
            (utcMidnight.epochSecond + 3600).toInt(),
            samples,
            localZone
        )

        val records = client.inserted.filterIsInstance<HeartRateRecord>()
        assertEquals(2, records.size)
        assertEquals(listOf(60L), records[0].samples.map { it.beatsPerMinute })
        assertEquals(listOf(62L, 64L), records[1].samples.map { it.beatsPerMinute })
    }

    @Test
    fun utcDayReplayStartAndClientRecordIdsRemainStableWhenLookbackMoves() {
        val initialStart = Instant.parse("2024-12-31T00:00:00Z")
        val utcDayStart = Instant.parse("2025-01-01T00:00:00Z")
        val firstQueryStart = Instant.parse("2025-01-01T12:00:00Z")
        val secondQueryStart = Instant.parse("2025-01-01T18:00:00Z")
        val firstReplayStart = heartRateReplayStartExclusive(firstQueryStart, initialStart)
        val secondReplayStart = heartRateReplayStartExclusive(secondQueryStart, initialStart)
        val samples = listOf(
            hrSample((utcDayStart.epochSecond + 600).toInt(), 60),
            hrSample((utcDayStart.epochSecond + 1800).toInt(), 62)
        )
        val firstClient = CapturingClient()
        val secondClient = CapturingClient()

        assertEquals(utcDayStart.minusSeconds(1), firstReplayStart)
        assertEquals(firstReplayStart, secondReplayStart)

        syncInto(
            firstClient,
            firstReplayStart.epochSecond.toInt(),
            secondQueryStart.epochSecond.toInt(),
            samples
        )
        syncInto(
            secondClient,
            secondReplayStart.epochSecond.toInt(),
            secondQueryStart.epochSecond.toInt(),
            samples
        )

        val firstIds = firstClient.inserted.filterIsInstance<HeartRateRecord>().map { it.metadata.clientRecordId }
        val secondIds = secondClient.inserted.filterIsInstance<HeartRateRecord>().map { it.metadata.clientRecordId }
        assertEquals(1, firstIds.size)
        assertEquals(firstIds, secondIds)
    }

    @Test
    fun utcDayReplayStartNeverCrossesInitialSyncFloor() {
        val initialStart = Instant.parse("2025-01-01T12:00:00Z")
        val queryStart = Instant.parse("2025-01-01T18:00:00Z")

        assertEquals(
            initialStart,
            heartRateReplayStartExclusive(queryStart, initialStart)
        )
    }

    @Test
    fun utcDayIsSplitIntoDeterministicThousandSampleChunks() {
        val dayStart = Instant.parse("2025-01-01T00:00:00Z")
        val samples = List(1001) { index ->
            hrSample((dayStart.epochSecond + index).toInt(), 60 + index % 40)
        }
        val client = CapturingClient()

        syncInto(
            client,
            (dayStart.epochSecond - 1).toInt(),
            (dayStart.epochSecond + 2000).toInt(),
            samples
        )

        val records = client.inserted.filterIsInstance<HeartRateRecord>()
        assertEquals(2, records.size)
        assertEquals(1000, records[0].samples.size)
        assertEquals(1, records[1].samples.size)
    }

    @Test
    fun invalidRecordSkippedCountIsPropagatedWithoutStallingTheCheckpoint() = runBlocking {
        val timestamp = Instant.parse("2025-01-01T00:10:00Z")
        val client = CapturingClient()
        val slice = SyncerTestFactory.slice(
            client = client,
            device = gbDevice,
            metadata = metadata,
            zoneId = zoneId,
            start = timestamp.minusSeconds(1),
            end = timestamp.plusSeconds(60),
            permissions = grantedPermissions
        ).let { original ->
            original.copy(
                runContext = original.runContext.copy(
                    recordWriter = RecordWriter { _, _ -> 1 }
                )
            )
        }

        val stats = HeartRateSyncer.sync(
            slice,
            listOf(hrSample(timestamp.epochSecond.toInt(), 72))
        )

        assertEquals(0, stats.recordsSynced)
        assertEquals(1, stats.recordsSkipped)
        assertEquals(timestamp, stats.checkpoint)
    }

    private class CapturingClient : HealthConnectClient {
        val inserted = mutableListOf<Record>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            inserted.addAll(records)
            return InsertRecordsResponse(records.map { "id" })
        }

        override val permissionController: PermissionController get() = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(recordType: KClass<out Record>, recordIdsList: List<String>, clientRecordIdsList: List<String>) = throw NotImplementedError()
        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) = throw NotImplementedError()
        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> = throw NotImplementedError()
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> = throw NotImplementedError()
        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest): List<AggregationResultGroupedByDuration> = throw NotImplementedError()
        override suspend fun aggregateGroupByPeriod(request: AggregateGroupByPeriodRequest): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()
        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}
