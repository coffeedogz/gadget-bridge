package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

// Guards the cursor-advance contract the orchestrator depends on: when temperature records are
// inserted, buildStatistics must carry the furthest-forward record timestamp, or the sync cursor
// freezes and re-inserts the whole span every run. Asserting on the returned SyncerStatistics keeps
// the test failing if the field is ever dropped from buildStatistics.
//
// Boundary: this covers buildStatistics, not sync()'s one-line delegation to it. Re-inlining sync()
// to build SyncerStatistics directly and bypass buildStatistics would reintroduce the bug without
// failing here; that wire is guarded by review, since exercising sync() needs static GBApplication/
// HealthConnectClient mocks this suite does not carry.
class TemperatureSyncerCursorTest {

    private val base: Instant = Instant.ofEpochSecond(1_700_000_000L)
    private val metadata: Metadata = Metadata.unknownRecordingMethod(
        Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test")
    )

    @Test
    fun bodyAndSkinTemperatureMetadataUseStableDistinctIds() {
        val timestamp = base.toEpochMilli()
        val bodyFirst = TemperatureSyncer.bodyTemperatureRecordMetadata(metadata, timestamp, 1L)
        val bodyRetry = TemperatureSyncer.bodyTemperatureRecordMetadata(metadata, timestamp, 2L)
        val skinFirst = TemperatureSyncer.skinTemperatureRecordMetadata(metadata, timestamp, 1L)
        val skinRetry = TemperatureSyncer.skinTemperatureRecordMetadata(metadata, timestamp, 2L)

        assertNotNull(bodyFirst.clientRecordId)
        assertEquals(bodyFirst.clientRecordId, bodyRetry.clientRecordId)
        assertNotNull(skinFirst.clientRecordId)
        assertEquals(skinFirst.clientRecordId, skinRetry.clientRecordId)
        assertNotEquals(bodyFirst.clientRecordId, skinFirst.clientRecordId)
    }

    @Test
    fun skinTemperatureRecordIdIsStableForUtcDayAndDifferentAcrossDays() {
        val firstDayStart = Instant.parse("2024-01-02T00:00:00Z").toEpochMilli()
        val nextDayStart = Instant.parse("2024-01-03T00:00:00Z").toEpochMilli()

        val firstSample = TemperatureSyncer.skinTemperatureRecordMetadata(metadata, firstDayStart, 1L)
        val laterSampleSameDay = TemperatureSyncer.skinTemperatureRecordMetadata(
            metadata,
            firstDayStart,
            2L
        )
        val nextDay = TemperatureSyncer.skinTemperatureRecordMetadata(metadata, nextDayStart, 1L)

        assertEquals(firstSample.clientRecordId, laterSampleSameDay.clientRecordId)
        assertNotEquals(firstSample.clientRecordId, nextDay.clientRecordId)
    }

    private fun body(at: Instant) = BodyTemperatureRecord(
        time = at,
        zoneOffset = ZoneOffset.UTC,
        temperature = Temperature.celsius(36.5),
        metadata = metadata
    )

    private fun skin(start: Instant, lastDelta: Instant, end: Instant) = SkinTemperatureRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = end,
        endZoneOffset = ZoneOffset.UTC,
        deltas = listOf(
            SkinTemperatureRecord.Delta(start, TemperatureDelta.celsius(0.1)),
            SkinTemperatureRecord.Delta(lastDelta, TemperatureDelta.celsius(0.2))
        ),
        baseline = Temperature.celsius(33.0),
        metadata = metadata
    )

    @Test
    fun noRecords_holdsCursor() {
        val stats = TemperatureSyncer.buildStatistics(emptyList(), recordsSkipped = 0)
        assertNull(stats.checkpoint)
        assertEquals(0, stats.recordsSynced)
    }

    @Test
    fun bodyRecords_advanceToLatestTime() {
        val records: List<Record> = listOf(
            body(base.plusSeconds(60)),
            body(base.plusSeconds(3600)),
            body(base.plusSeconds(120))
        )
        val stats = TemperatureSyncer.buildStatistics(records, recordsSkipped = 0)
        assertEquals(base.plusSeconds(3600), stats.checkpoint)
        assertEquals(3, stats.recordsSynced)
        assertEquals(RecordType.BODY_TEMPERATURE, stats.recordKind)
    }

    @Test
    fun skinRecord_advancesToLastDeltaTime() {
        val records: List<Record> = listOf(
            skin(base.plusSeconds(100), base.plusSeconds(899), base.plusSeconds(900))
        )
        val stats = TemperatureSyncer.buildStatistics(records, recordsSkipped = 0)
        assertEquals(base.plusSeconds(899), stats.checkpoint)
    }

    @Test
    fun mixedBodyAndSkin_advanceToFurthestForwardEdge() {
        val records: List<Record> = listOf(
            body(base.plusSeconds(500)),
            skin(base.plusSeconds(100), base.plusSeconds(7199), base.plusSeconds(7200))
        )
        val stats = TemperatureSyncer.buildStatistics(records, recordsSkipped = 0)
        assertEquals(base.plusSeconds(7199), stats.checkpoint)
    }
}
