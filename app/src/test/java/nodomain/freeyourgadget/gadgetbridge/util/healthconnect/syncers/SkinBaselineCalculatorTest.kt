package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant

class SkinBaselineCalculatorTest {
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)

    @Test
    fun `uses half-open UTC boundaries and weights each valid sample equally across DST date`() = runBlocking {
        val intervalStart = Instant.parse("2024-03-07T00:00:00Z")
        val targetMidnight = Instant.parse("2024-03-10T00:00:00Z")
        val reader = MutableTemperatureSampleReader(
            listOf(
                skin(intervalStart, 20f),
                skin(Instant.parse("2024-03-07T12:00:00Z"), 22f),
                skin(Instant.parse("2024-03-08T00:00:00Z"), 30f),
                skin(Instant.parse("2024-03-08T12:00:00Z"), 32f),
                skin(Instant.parse("2024-03-08T18:00:00Z"), 34f),
                skin(Instant.parse("2024-03-09T12:00:00Z"), 36f),
                skin(targetMidnight, 40f),
                skin(targetMidnight.plusMillis(1), 45f),
                skin(intervalStart.minusMillis(1), 25f),
                skin(Instant.parse("2024-03-09T00:00:00Z"), 46f)
            )
        )
        val calculator = calculator(reader)

        val baseline = calculator.baselineForDay(Instant.parse("2024-03-10T12:00:00Z"), device, reader)

        assertEquals(174.0 / 6.0, baseline, 0.00001)
        assertEquals(
            intervalStart.toEpochMilli() to targetMidnight.minusMillis(1).toEpochMilli(),
            reader.requestedRanges.single()
        )
    }

    @Test
    fun `refreshes source samples for a previously calculated UTC date`() = runBlocking {
        val reader = MutableTemperatureSampleReader(
            listOf(skin(Instant.parse("2024-01-08T12:00:00Z"), 30f))
        )
        val calculator = calculator(reader)
        val targetDay = Instant.parse("2024-01-10T12:00:00Z")

        assertEquals(30.0, calculator.baselineForDay(targetDay, device, reader), 0.00001)

        reader.samples = reader.samples + skin(Instant.parse("2024-01-09T12:00:00Z"), 40f)

        assertEquals(35.0, calculator.baselineForDay(targetDay, device, reader), 0.00001)
        assertEquals(2, reader.requestedRanges.size)
    }

    @Test
    fun `uses default only when interval contains no valid skin samples`() = runBlocking {
        val targetMidnight = Instant.parse("2024-01-10T00:00:00Z")
        val reader = MutableTemperatureSampleReader(
            listOf(
                skin(Instant.parse("2024-01-08T12:00:00Z"), 46f),
                skin(targetMidnight.plusMillis(1), 30f)
            )
        )

        assertEquals(33.0, calculator(reader).baselineForDay(targetMidnight, device, reader), 0.00001)
    }

    private fun calculator(reader: MutableTemperatureSampleReader) =
        SkinBaselineCalculator(device.address)

    private fun skin(timestamp: Instant, celsius: Float): TemperatureSample =
        object : TemperatureSample {
            override fun getTimestamp(): Long = timestamp.toEpochMilli()
            override fun getTemperature(): Float = celsius
            override fun getTemperatureType(): Int = TemperatureSample.TYPE_SKIN
        }

    private class MutableTemperatureSampleReader(
        var samples: List<TemperatureSample>
    ) : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
        val requestedRanges = mutableListOf<Pair<Long, Long>>()

        override suspend fun temperatureSamples(
            device: GBDevice,
            startEpochMilli: Long,
            endEpochMilli: Long
        ): List<TemperatureSample> {
            requestedRanges += startEpochMilli to endEpochMilli
            return samples.filter { it.timestamp in startEpochMilli..endEpochMilli }
        }
    }
}
