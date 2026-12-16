/*  Copyright (C) 2026 Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.devices.garmin

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.FileType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitImporter
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitMonitoringInfo
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.TimeZone

class GarminAscentFitImportTest : TestBase() {
    private fun device(macAddress: String): GBDevice {
        val device = GBDevice(
            macAddress,
            "Fenix 9 Pro Solar",
            "Fenix 9 Pro Solar",
            "Test Folder",
            DeviceType.GARMIN_FENIX_9_PRO_SOLAR
        )
        DBHelper.getDevice(device, daoSession)
        return device
    }

    private fun monitoringInfo(
        utcTimestamp: Long?,
        localTimestamp: Long?
    ): FitMonitoringInfo {
        val builder = FitMonitoringInfo.Builder()
        utcTimestamp?.let(builder::setTimestamp)
        localTimestamp?.let(builder::setLocalTimestamp)
        return builder.build(1)
    }

    private fun importMonitoringInfoFile(
        device: GBDevice,
        vararg infos: FitMonitoringInfo
    ) {
        val records = buildList<RecordData> {
            add(
                FitFileId.Builder()
                    .setType(FileType.FILETYPE.MONITOR)
                    .setManufacturer(1)
                    .setProduct(2)
                    .setSerialNumber(3L)
                    .setTimeCreated(Instant.parse("2026-01-15T00:00:00Z").epochSecond)
                    .build(0)
            )
            addAll(infos)
        }
        val file = File(app.cacheDir, "monitoring-${System.nanoTime()}.fit")
        file.writeBytes(FitFile(records).outgoingMessage)

        FitImporter(app, device).importFile(file, false)
    }

    private fun ascentSamples(device: GBDevice) =
        GenericMetricSampleProvider(device, daoSession).getAllSamples(
            MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT,
            0,
            Long.MAX_VALUE
        )

    @Test
    fun monitoringInfoInsertsZeroAtFitLocalMidnight() {
        val previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        try {
            val device = device("00:00:00:00:10")

            // Local wall time is 2026-01-15 00:15 at UTC-08:00.
            importMonitoringInfoFile(
                device,
                monitoringInfo(
                    utcTimestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond,
                    localTimestamp = Instant.parse("2026-01-15T00:15:00Z").epochSecond
                )
            )

            val sample = ascentSamples(device).single()
            assertEquals(
                Instant.parse("2026-01-15T08:00:00Z").toEpochMilli(),
                sample.timestamp
            )
            assertEquals(0.0, sample.metricScore, 0.0)
        } finally {
            TimeZone.setDefault(previousTimeZone)
        }
    }

    @Test
    fun monitoringInfoInsertsOneZeroBaselinePerLocalDay() {
        val device = device("00:00:00:00:11")

        importMonitoringInfoFile(
            device,
            // 2026-01-15 00:15 at UTC-08:00.
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond,
                localTimestamp = Instant.parse("2026-01-15T00:15:00Z").epochSecond
            ),
            // 2026-01-16 00:15 at UTC-05:00.
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-16T05:15:00Z").epochSecond,
                localTimestamp = Instant.parse("2026-01-16T00:15:00Z").epochSecond
            )
        )

        assertEquals(
            listOf(
                Instant.parse("2026-01-15T08:00:00Z").toEpochMilli(),
                Instant.parse("2026-01-16T05:00:00Z").toEpochMilli()
            ),
            ascentSamples(device).map { it.timestamp }
        )
    }

    @Test
    fun repeatedMonitoringInfoForSameLocalDayProducesOneBaseline() {
        val device = device("00:00:00:00:12")

        importMonitoringInfoFile(
            device,
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond,
                localTimestamp = Instant.parse("2026-01-15T00:15:00Z").epochSecond
            ),
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-15T09:45:00Z").epochSecond,
                localTimestamp = Instant.parse("2026-01-15T01:45:00Z").epochSecond
            )
        )

        val samples = ascentSamples(device)
        assertEquals(1, samples.size)
        assertEquals(
            Instant.parse("2026-01-15T08:00:00Z").toEpochMilli(),
            samples.single().timestamp
        )
    }

    @Test
    fun monitoringInfoRequiresBothUtcAndLocalTimestamp() {
        val device = device("00:00:00:00:13")

        importMonitoringInfoFile(
            device,
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond,
                localTimestamp = null
            ),
            monitoringInfo(
                utcTimestamp = null,
                localTimestamp = Instant.parse("2026-01-15T00:15:00Z").epochSecond
            )
        )

        assertTrue(ascentSamples(device).isEmpty())
    }
}
