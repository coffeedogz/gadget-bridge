/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class RestingHeartRateSyncerTest {
    private val metadata = Metadata.unknownRecordingMethod(
        Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 9 Pro Solar")
    )

    private fun sample(heartRate: Int): HeartRateSample = object : HeartRateSample {
        override fun getTimestamp(): Long = 1_700_000_000_000L
        override fun getHeartRate(): Int = heartRate
    }

    @Test
    fun upperBoundaryAndSentinelAreHandledCorrectly() {
        assertNull(RestingHeartRateSyncer.convertSample(sample(255), ZoneOffset.UTC, metadata, "Watch", 1L))
        assertNull(RestingHeartRateSyncer.convertSample(sample(301), ZoneOffset.UTC, metadata, "Watch", 1L))

        listOf(254, 256, 299, 300).forEach { heartRate ->
            assertEquals(
                heartRate.toLong(),
                RestingHeartRateSyncer.convertSample(sample(heartRate), ZoneOffset.UTC, metadata, "Watch", 1L)?.beatsPerMinute
            )
        }
    }
}