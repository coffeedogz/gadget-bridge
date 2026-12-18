package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Comparator

class GadgetbridgeDataExportSerializerTest {
    @Test
    fun `typed activity data serializes with the exporter field names`() {

        val timestamp = Instant.ofEpochSecond(100)
        val data = GadgetbridgeExportData(
            steps = listOf(StepExportValue(timestamp, 42)),
            heartRate = listOf(MeasurementExportValue(timestamp, 88)),
            sleep = listOf(
                SleepExportValue(timestamp, ActivityKind.DEEP_SLEEP),
                SleepExportValue(timestamp.plusSeconds(60), ActivityKind.AWAKE_SLEEP)
            )
        )
        val json = GadgetbridgeDataExportSerializer.data(data)
        val steps = json.getJSONArray("steps")
        val heartRate = json.getJSONArray("heart_rate")
        val sleep = json.getJSONArray("sleep")

        assertEquals(1, steps.length())
        assertEquals(42, steps.getJSONObject(0).getInt("steps"))
        assertEquals(1, heartRate.length())
        assertEquals(88, heartRate.getJSONObject(0).getInt("bpm"))
        assertEquals(2, sleep.length())
        assertEquals("deep", sleep.getJSONObject(0).getString("stage"))
        assertEquals("awake", sleep.getJSONObject(1).getString("stage"))
    }

    @Test
    fun `non-finite numeric values are omitted instead of crashing json serialization`() {
        val timestamp = Instant.ofEpochSecond(100)
        val data = GadgetbridgeExportData(
            respiratoryRate = listOf(MeasurementExportValue(timestamp, Double.POSITIVE_INFINITY)),
            temperature = listOf(TemperatureExportValue(timestamp, Double.NaN, 0))
        )

        val json = GadgetbridgeDataExportSerializer.data(data)

        val respiratory = json.getJSONArray("respiratory_rate").getJSONObject(0)
        val temperature = json.getJSONArray("temperature").getJSONObject(0)
        assertEquals(false, respiratory.has("rate"))
        assertEquals(false, temperature.has("celsius"))
        assertEquals(0, temperature.getInt("type"))
    }

    @Test
    fun `document serializer preserves root metadata and time range`() {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Model", DeviceType.TEST)
        val start = Instant.parse("2025-01-01T00:00:00Z")
        val end = start.plusSeconds(60)
        val exportTime = end.plusSeconds(1)
        val data = GadgetbridgeExportData(steps = listOf(StepExportValue(start, 42)))

        val document = GadgetbridgeDataExportSerializer.document(
            device = device,
            startInstant = start,
            endInstant = end,
            data = data,
            exportTime = exportTime
        )

        assertEquals(exportTime.toString(), document.getString("export_time"))
        assertEquals("gadgetbridge", document.getString("source"))
        assertEquals(device.address, document.getJSONObject("device").getString("address"))
        assertEquals(start.toString(), document.getJSONObject("time_range").getString("start"))
        assertEquals(end.toString(), document.getJSONObject("time_range").getString("end"))
        assertEquals(42, document.getJSONObject("data").getJSONArray("steps").getJSONObject(0).getInt("steps"))
    }

    @Test
    fun `export timestamp and filename are derived from the same clock instant`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Model", DeviceType.TEST)
        val zoneId = ZoneId.of("America/Los_Angeles")
        val exportTime = Instant.parse("2025-03-01T12:30:45Z")
        val directory = Files.createTempDirectory("gb-health-connect-export")
        try {
            val service = GadgetbridgeDataExportService(
                source = GadgetbridgeDataExportSource { _, _, _ -> GadgetbridgeExportData() },
                clock = Clock.fixed(exportTime, zoneId),
                outputDirectory = { directory.toFile() }
            )

            val output = service.export(device, exportTime.minusSeconds(60), exportTime)
            val document = JSONObject(Files.readString(output.toPath()))

            assertEquals("gb_export_Test_20250301_043045.json", output.name)
            assertEquals(exportTime.toString(), document.getString("export_time"))
        } finally {
            Files.list(directory).use { paths -> paths.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun `export filename keeps device alias inside output directory`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "/../../outside", "Model", DeviceType.TEST)
        val exportTime = Instant.parse("2025-03-01T12:30:45Z")
        val temporaryDirectory = Files.createTempDirectory("gb-health-connect-export-path")
        val outputDirectory = Files.createDirectories(temporaryDirectory.resolve("exports"))
        Files.createDirectories(outputDirectory.resolve("gb_export_"))
        try {
            val service = GadgetbridgeDataExportService(
                source = GadgetbridgeDataExportSource { _, _, _ -> GadgetbridgeExportData() },
                clock = Clock.fixed(exportTime, ZoneId.of("America/Los_Angeles")),
                outputDirectory = { outputDirectory.toFile() }
            )

            val output = service.export(device, exportTime.minusSeconds(60), exportTime)

            assertEquals(outputDirectory.toFile().canonicalFile, output.canonicalFile.parentFile)
        } finally {
            Files.walk(temporaryDirectory).use { paths ->
                paths.sorted(Comparator.reverseOrder<Path>()).forEach(Files::deleteIfExists)
            }
        }
    }

    @Test
    fun `export filename truncates a long device alias to the filesystem limit`() = runBlocking {
        val device = GBDevice(
            "00:11:22:33:44:55",
            "Test",
            "unsafe/".repeat(100),
            "Model",
            DeviceType.TEST
        )
        val exportTime = Instant.parse("2025-03-01T12:30:45Z")
        val directory = Files.createTempDirectory("gb-health-connect-export-long-alias")
        try {
            val service = GadgetbridgeDataExportService(
                source = GadgetbridgeDataExportSource { _, _, _ -> GadgetbridgeExportData() },
                clock = Clock.fixed(exportTime, ZoneId.of("UTC")),
                outputDirectory = { directory.toFile() }
            )

            val output = service.export(device, exportTime.minusSeconds(60), exportTime)

            assertTrue(output.name.toByteArray(Charsets.UTF_8).size <= 255)
            assertTrue(output.name.startsWith("gb_export_"))
            assertTrue(output.name.endsWith("_20250301_123045.json"))
            assertTrue(output.name.none { it == '/' || it == '\\' })
        } finally {
            Files.list(directory).use { paths -> paths.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun `activity provider timestamps clamp instead of overflowing int`() {
        assertEquals(
            Int.MIN_VALUE,
            activitySampleProviderEpochSecond(Instant.parse("1800-01-01T00:00:00Z"))
        )
        assertEquals(
            Int.MAX_VALUE,
            activitySampleProviderEpochSecond(Instant.parse("2200-01-01T00:00:00Z"))
        )
        val supported = Instant.parse("2025-03-01T12:30:45Z")
        assertEquals(supported.epochSecond.toInt(), activitySampleProviderEpochSecond(supported))
    }

    @Test
    fun `time sample export rethrows coroutine cancellation`() = runBlocking {
        val cancellation = CancellationException("export cancelled")

        try {
            GadgetbridgeDataExportRepository().readTimeSamples<TimeSample, Unit>(
                provider = { throw cancellation },
                startMillis = 0L,
                endMillis = 1L,
                converter = { Unit }
            )
            fail("Expected cancellation to propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

}
