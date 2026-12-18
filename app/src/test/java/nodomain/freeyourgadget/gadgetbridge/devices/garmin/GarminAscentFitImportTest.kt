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
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitMonitoring
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitMonitoringInfo
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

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
        utcTimestamp: Long,
        localTimestamp: Long
    ): FitMonitoringInfo = FitMonitoringInfo.Builder()
        .setTimestamp(utcTimestamp)
        .setLocalTimestamp(localTimestamp)
        .build(1)

    private fun importMonitoringFile(
        device: GBDevice,
        vararg records: RecordData
    ) {
        val fileRecords = buildList<RecordData> {
            add(
                FitFileId.Builder()
                    .setType(FileType.FILETYPE.MONITOR)
                    .setManufacturer(1)
                    .setProduct(2)
                    .setSerialNumber(3L)
                    .setTimeCreated(Instant.parse("2026-01-15T00:00:00Z").epochSecond)
                    .build(0)
            )
            addAll(records)
        }
        val file = File(app.cacheDir, "monitoring-${System.nanoTime()}.fit")
        file.writeBytes(FitFile(fileRecords).outgoingMessage)

        FitImporter(app, device).importFile(file, false)
    }

    private fun ascentSamples(device: GBDevice) =
        GenericMetricSampleProvider(device, daoSession).getAllSamples(
            MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT,
            0,
            Long.MAX_VALUE
        )

    @Test
    fun monitoringInfoDoesNotInsertSyntheticAscentBaseline() {
        val device = device("00:00:00:00:11")

        importMonitoringFile(
            device,
            monitoringInfo(
                utcTimestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond,
                localTimestamp = Instant.parse("2026-01-15T00:15:00Z").epochSecond
            )
        )

        assertTrue(ascentSamples(device).isEmpty())
    }

    @Test
    fun monitoringRecordStillImportsPositiveAscent() {
        val device = device("00:00:00:00:12")
        val timestamp = Instant.parse("2026-01-15T08:15:00Z").epochSecond
        val monitoring = AbstractFitMonitoring.Builder()
            .setTimestamp(timestamp)
            .setTotalAscent(73.5)
            .build(0)

        importMonitoringFile(device, monitoring)

        val samples = ascentSamples(device)
        assertEquals(1, samples.size)
        assertEquals(timestamp * 1000L, samples.single().timestamp)
        assertEquals(73.5, samples.single().metricScore, 0.0)
    }
}
