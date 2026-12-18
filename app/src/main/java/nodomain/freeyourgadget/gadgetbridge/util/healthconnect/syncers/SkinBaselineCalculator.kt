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

import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.temporal.ChronoUnit

internal class SkinBaselineCalculator(private val deviceAddress: String) {
    private val log = LoggerFactory.getLogger(SkinBaselineCalculator::class.java)

    suspend fun baselineForDay(
        dayToProcess: Instant,
        device: GBDevice,
        sampleReader: HealthConnectSampleReader
    ): Double {
        val targetDayStart = dayToProcess.truncatedTo(ChronoUnit.DAYS)
        val windowStart = targetDayStart.minus(3, ChronoUnit.DAYS)
        val startEpochMilli = windowStart.toEpochMilli()
        // The sample-provider upper bound is inclusive. Subtract one millisecond so a sample at
        // the target UTC midnight never leaks into its own baseline.
        val endEpochMilli = targetDayStart.minusMillis(1).toEpochMilli()
        try {
            log.debug("Skin baseline '{}': reading samples for [{}, {}).", deviceAddress, windowStart, targetDayStart)
            val samples = sampleReader.temperatureSamples(device, startEpochMilli, endEpochMilli)
            val validSamples = samples.filter {
                val temperature = it.temperature.toDouble()
                it.timestamp >= startEpochMilli && it.timestamp < targetDayStart.toEpochMilli() &&
                    it.temperatureType == TemperatureSample.TYPE_SKIN &&
                    temperature in MIN_PLAUSIBLE_SKIN_TEMP_C..MAX_PLAUSIBLE_SKIN_TEMP_C
            }
            val baseline = if (validSamples.isEmpty()) {
                DEFAULT_SKIN_BASELINE_C
            } else {
                validSamples.sumOf { it.temperature.toDouble() } / validSamples.size
            }
            log.debug(
                "Skin baseline '{}': {}°C for {} from {} samples.",
                deviceAddress,
                baseline,
                targetDayStart,
                validSamples.size
            )
            return baseline
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Failed to read skin baseline samples for device '$deviceAddress' from $windowStart through $targetDayStart.",
                cause = e
            )
        }
    }

    private companion object {
        const val DEFAULT_SKIN_BASELINE_C = 33.0
        const val MIN_PLAUSIBLE_SKIN_TEMP_C = 15.0
        const val MAX_PLAUSIBLE_SKIN_TEMP_C = 45.0
    }
}
