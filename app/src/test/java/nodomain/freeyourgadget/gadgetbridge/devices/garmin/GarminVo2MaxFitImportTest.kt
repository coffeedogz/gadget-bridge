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
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitUserMetrics
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class GarminVo2MaxFitImportTest : TestBase() {
    private val timestamp = 1_780_000_000L

    @Test
    fun userMetricsPersistsGenericVo2MaxMetric() {
        val device = GBDevice(
            "00:00:00:00:20",
            "Fenix 9 Pro Solar",
            "Fenix 9 Pro Solar",
            "Test Folder",
            DeviceType.GARMIN_FENIX_9_PRO_SOLAR
        )
        DBHelper.getDevice(device, daoSession)

        val records = listOf<RecordData>(
            FitFileId.Builder()
                .setType(FileType.FILETYPE.METRICS)
                .setManufacturer(1)
                .setProduct(2)
                .setSerialNumber(3L)
                .setTimeCreated(timestamp)
                .build(0),
            FitUserMetrics.Builder()
                .setTimestamp(timestamp)
                .setVo2Max(52.5f)
                .build(1)
        )
        val file = File(app.cacheDir, "vo2max-${System.nanoTime()}.fit")
        file.writeBytes(FitFile(records).outgoingMessage)

        FitImporter(app, device).importFile(file, false)

        val samples = GenericMetricSampleProvider(device, daoSession).getAllSamples(
            MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE,
            0,
            Long.MAX_VALUE
        )
        assertEquals(1, samples.size)
        assertEquals(timestamp * 1000L, samples.single().timestamp)
        assertEquals(52.5, samples.single().metricScore, 0.001)
    }
}
