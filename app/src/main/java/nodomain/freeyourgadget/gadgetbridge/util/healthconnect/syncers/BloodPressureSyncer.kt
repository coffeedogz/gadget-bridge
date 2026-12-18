/*  Copyright (C) 2026 José Rebelo, Thomas Kuehne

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

import android.os.Build
import android.os.ext.SdkExtensions
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Pressure
import nodomain.freeyourgadget.gadgetbridge.model.BloodPressureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

internal object BloodPressureSyncer : AbstractTimeSampleSyncer<BloodPressureSample, BloodPressureRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(BloodPressureSyncer::class.java)
    override val recordClass: KClass<BloodPressureRecord> = BloodPressureRecord::class
    override val sampleClass: KClass<BloodPressureSample> = BloodPressureSample::class
    private val sdkExtensionVersion = currentSdkExtensionVersion()


    override fun convertSample(
        sample: BloodPressureSample, offset: ZoneOffset, metadata: Metadata, deviceName: String, recordVersion: Long
    ): BloodPressureRecord? {
        val systolic = sample.bpSystolic
        val diastolic = sample.bpDiastolic
        val extensionVersion = sdkExtensionVersion
        val systolicRange = systolicRangeForSdkExtension(extensionVersion)
        if (systolic !in systolicRange) {
            logger.skipOutOfRange(
                deviceName,
                "${RecordType.BLOOD_PRESSURE.displayName} systolic",
                systolic,
                "$systolicRange mmHg"
            )
            return null
        }
        val diastolicRange = diastolicRangeForSdkExtension(extensionVersion)
        if (diastolic !in diastolicRange) {
            logger.skipOutOfRange(
                deviceName,
                "${RecordType.BLOOD_PRESSURE.displayName} diastolic",
                diastolic,
                "$diastolicRange mmHg"
            )
            return null
        }
        if (systolic <= diastolic) {
            logger.skipOutOfRange(
                deviceName, RecordType.BLOOD_PRESSURE.displayName, "$systolic/$diastolic mmHg", "systolic > diastolic"
            )
            return null
        }
        return BloodPressureRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            metadata = clientRecordMetadata(metadata, RecordType.BLOOD_PRESSURE, sample.timestamp, recordVersion),
            systolic = Pressure.millimetersOfMercury(systolic.toDouble()),
            diastolic = Pressure.millimetersOfMercury(diastolic.toDouble())
        )
    }

    internal fun systolicRangeForSdkExtension(extensionVersion: Int): IntRange =
        20..if (extensionVersion >= 17) 300 else 200

    internal fun diastolicRangeForSdkExtension(extensionVersion: Int): IntRange =
        10..if (extensionVersion >= 17) 300 else 180

    private fun currentSdkExtensionVersion(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    } else {
        0
    }
}
