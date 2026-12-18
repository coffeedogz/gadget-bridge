package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

class TemperatureSyncerUtcDateGroupingTest {
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
    private val metadata = Metadata.activelyRecorded(
        Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
    )

    @Test
    fun `cross-midnight 24-hour slice emits one skin record per UTC date`() = runBlocking {
        val sliceStart = Instant.parse("2024-01-01T12:00:00Z")
        val sliceEnd = Instant.parse("2024-01-02T12:00:00Z")
        val firstDateSample = skin(Instant.parse("2024-01-01T18:00:00Z"), 40f)
        val firstDateLastSample = skin(Instant.parse("2024-01-01T23:59:59.999Z"), 35f)
        val secondDateFirstSample = skin(Instant.parse("2024-01-02T00:30:00Z"), 37f)
        val secondDateLastSample = skin(Instant.parse("2024-01-02T10:00:00Z"), 39f)
        val reader = MutableTemperatureReader(
            listOf(
                skin(Instant.parse("2023-12-31T12:00:00Z"), 30f),
                firstDateSample,
                firstDateLastSample,
                secondDateFirstSample,
                secondDateLastSample
            )
        )
        val capturedRecords = mutableListOf<Record>()
        val zoneId = ZoneId.of("America/Los_Angeles")
        val clock = Clock.fixed(Instant.parse("2024-01-03T00:00:00Z"), zoneId)
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = zoneId,
            recordWriter = RecordWriter { records, _ -> capturedRecords.addAll(records); 0 }
        )
        val slice = SyncSliceContext(
            healthConnectClient = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = true),
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = sliceStart,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = setOf(HealthPermission.getWritePermission(SkinTemperatureRecord::class)),
            runContext = runContext
        )

        val stats = TemperatureSyncer.sync(slice, reader)

        val records = capturedRecords.filterIsInstance<SkinTemperatureRecord>()
        assertEquals(2, records.size)
        assertEquals(2, stats.recordsSynced)
        assertEquals(RecordType.SKIN_TEMPERATURE, stats.recordKind)
        assertEquals(Instant.parse("2024-01-02T10:00:00Z"), stats.checkpoint)

        val firstRecord = records[0]
        assertEquals(Instant.parse("2024-01-01T18:00:00Z"), firstRecord.startTime)
        assertEquals(Instant.parse("2024-01-02T00:00:00Z"), firstRecord.endTime)
        assertEquals(30.0, requireNotNull(firstRecord.baseline).inCelsius, 0.00001)
        assertEquals(
            listOf(Instant.parse("2024-01-01T18:00:00Z"), Instant.parse("2024-01-01T23:59:59.999Z")),
            firstRecord.deltas.map { it.time }
        )
        assertEquals(listOf(10.0, 5.0), firstRecord.deltas.map { it.delta.inCelsius })

        val secondRecord = records[1]
        assertEquals(Instant.parse("2024-01-02T00:30:00Z"), secondRecord.startTime)
        assertEquals(Instant.parse("2024-01-02T10:00:01Z"), secondRecord.endTime)
        assertEquals(35.0, requireNotNull(secondRecord.baseline).inCelsius, 0.00001)
        assertEquals(
            listOf(Instant.parse("2024-01-02T00:30:00Z"), Instant.parse("2024-01-02T10:00:00Z")),
            secondRecord.deltas.map { it.time }
        )
        assertEquals(listOf(2.0, 4.0), secondRecord.deltas.map { it.delta.inCelsius })

        records.forEach { record ->
            assertEquals(ZoneOffset.ofHours(-8), record.startZoneOffset)
            assertEquals(ZoneOffset.ofHours(-8), record.endZoneOffset)
            assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, record.metadata.recordingMethod)
            assertNotNull(record.metadata.clientRecordId)
            assertEquals(
                TemperatureSyncer.skinTemperatureRecordMetadata(
                    metadata,
                    record.startTime.truncatedTo(ChronoUnit.DAYS).toEpochMilli(),
                    runContext.syncVersion
                ).clientRecordId,
                record.metadata.clientRecordId
            )
        }
        assertEquals(sliceStart.toEpochMilli() to sliceEnd.toEpochMilli(), reader.requestedRanges.first())
        assertTrue(reader.requestedRanges.contains(
            Instant.parse("2024-01-01T00:00:00Z").toEpochMilli() to
                Instant.parse("2024-01-02T00:00:00Z").toEpochMilli()
        ))

        val secondSliceRecords = mutableListOf<Record>()
        val secondSliceContext = SyncRunContext(
            syncVersion = clock.millis() + 1,
            clock = clock,
            zoneId = zoneId,
            recordWriter = RecordWriter { records, _ -> secondSliceRecords.addAll(records); 0 }
        )
        val secondSlice = slice.copy(
            sliceStartBoundary = Instant.parse("2024-01-02T00:00:00Z"),
            sliceEndBoundary = Instant.parse("2024-01-02T12:00:00Z"),
            runContext = secondSliceContext
        )

        TemperatureSyncer.sync(secondSlice, reader)

        val secondDateRecord = secondSliceRecords.filterIsInstance<SkinTemperatureRecord>().single()
        assertEquals(secondRecord.metadata.clientRecordId, secondDateRecord.metadata.clientRecordId)
        assertEquals(secondRecord.deltas, secondDateRecord.deltas)
    }

    @Test
    fun `out-of-slice invalid body samples are not skipped and invalid location is normalised`() = runBlocking {
        val sliceStart = Instant.parse("2024-01-01T06:00:00Z")
        val sliceEnd = Instant.parse("2024-01-01T18:00:00Z")
        val beforeSlice = body(sliceStart.minusMillis(1), 1f, location = 99)
        val afterSlice = body(sliceEnd.plusMillis(1), 99f, location = 99)
        val valid = body(sliceStart.plusMillis(1), 36.5f, location = 99)
        val reader = MutableTemperatureReader(
            listOf(beforeSlice, valid, afterSlice),
            ignoreRequestedRange = true
        )
        val capturedRecords = mutableListOf<Record>()
        val clock = Clock.fixed(sliceEnd, ZoneId.of("UTC"))
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = ZoneId.of("UTC"),
            recordWriter = RecordWriter { records, _ -> capturedRecords.addAll(records); 0 }
        )
        val slice = SyncSliceContext(
            healthConnectClient = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = true),
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = sliceStart,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = setOf(HealthPermission.getWritePermission(BodyTemperatureRecord::class)),
            runContext = runContext
        )

        val statistics = TemperatureSyncer.sync(slice, reader)

        val record = capturedRecords.filterIsInstance<BodyTemperatureRecord>().single()
        assertEquals(0, record.measurementLocation)
        assertEquals(0, statistics.recordsSkipped)
        assertEquals(1, statistics.recordsSynced)
        assertEquals(RecordType.BODY_TEMPERATURE, statistics.recordKind)
    }

    private fun skin(timestamp: Instant, celsius: Float): TemperatureSample =
        object : TemperatureSample {
            override fun getTimestamp(): Long = timestamp.toEpochMilli()
            override fun getTemperature(): Float = celsius
            override fun getTemperatureType(): Int = TemperatureSample.TYPE_SKIN
        }

    private fun body(timestamp: Instant, celsius: Float, location: Int): TemperatureSample =
        object : TemperatureSample {
            override fun getTimestamp(): Long = timestamp.toEpochMilli()
            override fun getTemperature(): Float = celsius
            override fun getTemperatureType(): Int = TemperatureSample.TYPE_BODY
            override fun getTemperatureLocation(): Int = location
        }

    private class MutableTemperatureReader(
        private val samples: List<TemperatureSample>,
        private val ignoreRequestedRange: Boolean = false
    ) : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
        val requestedRanges = mutableListOf<Pair<Long, Long>>()

        override suspend fun temperatureSamples(
            device: GBDevice,
            startEpochMilli: Long,
            endEpochMilli: Long
        ): List<TemperatureSample> {
            requestedRanges += startEpochMilli to endEpochMilli
            return if (ignoreRequestedRange) {
                samples
            } else {
                samples.filter { it.timestamp in startEpochMilli..endEpochMilli }
            }
        }
    }
}
