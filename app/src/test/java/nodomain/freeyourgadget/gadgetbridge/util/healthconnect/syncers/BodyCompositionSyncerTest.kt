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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneOffset

class BodyCompositionSyncerTest {

    private val timestamp = Instant.ofEpochMilli(1_700_000_000_000L)
    private val offset = ZoneOffset.UTC
    private val weightKg = 80f
    private val version = 1_700_000_000_000L

    private fun metadata(): Metadata =
        Metadata.autoRecorded(
            Device(
                manufacturer = "Test",
                model = "TestModel",
                type = Device.TYPE_SCALE,
            )
        )

    private val allPermissions: Set<String> = setOf(
        HealthPermission.getWritePermission(BodyFatRecord::class),
        HealthPermission.getWritePermission(BodyWaterMassRecord::class),
        HealthPermission.getWritePermission(BoneMassRecord::class),
        HealthPermission.getWritePermission(LeanBodyMassRecord::class),
        HealthPermission.getWritePermission(BasalMetabolicRateRecord::class)
    )

    /**
     * A real estimate via the public calculator: 35-year-old male, 180 cm, 80 kg, 500 ohm.
     */
    private fun composition(): BodyCompositionCalculator.BodyComposition {
        val c = BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 35, 180, weightKg, 500f)
        assertNotNull(c)
        return c!!
    }

    private fun composition(
        bodyFatPercent: Float,
        bodyWaterPercent: Float,
        boneMassKg: Float,
        basalMetabolicRate: Int
    ): BodyCompositionCalculator.BodyComposition {
        val constructor = BodyCompositionCalculator.BodyComposition::class.java
            .getDeclaredConstructor(
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
        constructor.isAccessible = true
        return constructor.newInstance(
            bodyFatPercent, bodyWaterPercent, 1f, boneMassKg, basalMetabolicRate
        )
    }

    @Test
    fun compute_implausibleImpedance_returnsNull() {
        assertNull(BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 35, 180, weightKg, 100f))
        assertNull(BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 35, 180, weightKg, 1500f))
    }

    @Test
    fun compute_missingProfile_returnsNull() {
        assertNull(BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 35, 0, weightKg, 500f))
    }

    @Test
    fun buildRecords_allPermissions_returnsAllFiveRecords() {
        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), composition(), weightKg, allPermissions, version)

        assertEquals(5, records.size)
        val types = records.map { it::class.java }.toSet()
        assertEquals(
            setOf(
                BodyFatRecord::class.java,
                BodyWaterMassRecord::class.java,
                BoneMassRecord::class.java,
                LeanBodyMassRecord::class.java,
                BasalMetabolicRateRecord::class.java
            ),
            types
        )
    }

    @Test
    fun `given no body composition permission when syncing then reports a skipped reason`() = runBlocking {
        val start = Instant.parse("2024-01-01T00:00:00Z")
        val stats = BodyCompositionSyncer.sync(
            SyncerTestFactory.slice(
                client = Mockito.mock(HealthConnectClient::class.java),
                device = GBDevice("00:11:22:33:44:55", "Test", "Test", null, DeviceType.TEST),
                metadata = metadata(),
                zoneId = ZoneOffset.UTC,
                start = start,
                end = start.plusSeconds(3600),
                permissions = emptySet()
            ),
            Mockito.mock(HealthConnectSampleReader::class.java)
        )

        assertEquals("Missing write permission for BodyComposition", stats.skippedReason)
    }

    @Test
    fun buildRecords_noPermissions_returnsEmpty() {
        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), composition(), weightKg, emptySet(), version)
        assertTrue(records.isEmpty())
    }

    @Test
    fun buildRecords_singlePermission_returnsOnlyThatRecord() {
        val permissions = setOf(HealthPermission.getWritePermission(BodyFatRecord::class))
        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), composition(), weightKg, permissions, version)

        assertEquals(1, records.size)
        assertTrue(records[0] is BodyFatRecord)
    }

    @Test
    fun buildRecords_valuesMatchComposition() {
        val c = composition()
        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), c, weightKg, allPermissions, version)

        val bodyFat = records.filterIsInstance<BodyFatRecord>().single()
        assertEquals(timestamp, bodyFat.time)
        assertEquals(offset, bodyFat.zoneOffset)
        assertEquals(c.bodyFatPercent.toDouble(), bodyFat.percentage.value, 1e-9)

        val boneMass = records.filterIsInstance<BoneMassRecord>().single()
        assertEquals(c.boneMassKg.toDouble(), boneMass.mass.inKilograms, 1e-9)

        val waterMass = records.filterIsInstance<BodyWaterMassRecord>().single()
        // mirror the syncer's float arithmetic exactly, so the comparison is bit-precise
        val expectedWaterKg = (weightKg * c.bodyWaterPercent / 100f).toDouble()
        assertEquals(expectedWaterKg, waterMass.mass.inKilograms, 1e-9)

        val leanMass = records.filterIsInstance<LeanBodyMassRecord>().single()
        val expectedLeanKg = (weightKg * (100f - c.bodyFatPercent) / 100f).toDouble()
        assertEquals(expectedLeanKg, leanMass.mass.inKilograms, 1e-9)

        val bmr = records.filterIsInstance<BasalMetabolicRateRecord>().single()
        assertEquals(c.basalMetabolicRate.toDouble(), bmr.basalMetabolicRate.inKilocaloriesPerDay, 1e-9)
    }

    @Test
    fun buildRecords_zeroBmr_skipsBmrRecord() {
        // BodyComposition's constructor is package-private; reach it via reflection so the
        // test does not require widening visibility of production code.
        val constructor = BodyCompositionCalculator.BodyComposition::class.java
            .getDeclaredConstructor(Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType, Float::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        constructor.isAccessible = true
        val c = constructor.newInstance(20f, 55f, 60f, 2.8f, 0)

        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), c, weightKg, allPermissions, version)

        assertEquals(4, records.size)
        assertTrue(records.none { it is BasalMetabolicRateRecord })
    }

    @Test
    fun buildRecords_setsStableClientRecordId() {
        val records = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), composition(), weightKg, allPermissions, version)

        // Every record carries a clientRecordId, and each of the five record types gets a distinct one.
        assertTrue(records.all { it.metadata.clientRecordId != null })
        assertEquals(5, records.map { it.metadata.clientRecordId }.toSet().size)
        // The id is deterministic: rebuilding the same sample yields the identical ids.
        val rebuilt = BodyCompositionSyncer.buildRecords(timestamp, offset, metadata(), composition(), weightKg, allPermissions, version)
        assertEquals(records.map { it.metadata.clientRecordId }, rebuilt.map { it.metadata.clientRecordId })
    }

    @Test
    fun buildRecords_acceptsHealthConnectUpperBoundaries() {
        val records = BodyCompositionSyncer.buildRecords(
            timestamp,
            offset,
            metadata(),
            composition(bodyFatPercent = 20f, bodyWaterPercent = 100f, boneMassKg = 1000f, basalMetabolicRate = 10_000),
            weightKg = 1000f,
            grantedPermissions = allPermissions,
            version = version
        )

        assertEquals(5, records.size)
        assertEquals(1000.0, records.filterIsInstance<BodyWaterMassRecord>().single().mass.inKilograms, 0.0)
        assertEquals(1000.0, records.filterIsInstance<BoneMassRecord>().single().mass.inKilograms, 0.0)
        assertEquals(10_000.0, records.filterIsInstance<BasalMetabolicRateRecord>().single().basalMetabolicRate.inKilocaloriesPerDay, 0.0)
    }

    @Test
    fun buildRecords_skipsDerivedValuesOutsideTheirRecordLimits() {
        val outOfRangeRecords = BodyCompositionSyncer.buildRecords(
            timestamp,
            offset,
            metadata(),
            composition(bodyFatPercent = 20f, bodyWaterPercent = 100.1f, boneMassKg = 1000.1f, basalMetabolicRate = 10_001),
            weightKg = 1000f,
            grantedPermissions = allPermissions,
            version = version
        )
        assertEquals(2, outOfRangeRecords.size)
        assertTrue(outOfRangeRecords.any { it is BodyFatRecord })
        assertTrue(outOfRangeRecords.any { it is LeanBodyMassRecord })
        assertTrue(outOfRangeRecords.none { it is BodyWaterMassRecord || it is BoneMassRecord || it is BasalMetabolicRateRecord })

        val oversizedLeanMassRecords = BodyCompositionSyncer.buildRecords(
            timestamp,
            offset,
            metadata(),
            composition(bodyFatPercent = 0f, bodyWaterPercent = 50f, boneMassKg = 3f, basalMetabolicRate = 1700),
            weightKg = 1001f,
            grantedPermissions = allPermissions,
            version = version
        )
        assertTrue(oversizedLeanMassRecords.none { it is BodyFatRecord || it is LeanBodyMassRecord })
        assertEquals(3, oversizedLeanMassRecords.size)

        val oversizedBodyFatRecords = BodyCompositionSyncer.buildRecords(
            timestamp,
            offset,
            metadata(),
            composition(bodyFatPercent = 100.1f, bodyWaterPercent = 55f, boneMassKg = 3f, basalMetabolicRate = 1700),
            weightKg = weightKg,
            grantedPermissions = allPermissions,
            version = version
        )
        assertTrue(oversizedBodyFatRecords.none { it is BodyFatRecord || it is LeanBodyMassRecord })
        assertEquals(3, oversizedBodyFatRecords.size)

        val nonFiniteBoneMassRecords = BodyCompositionSyncer.buildRecords(
            timestamp,
            offset,
            metadata(),
            composition(bodyFatPercent = 20f, bodyWaterPercent = 55f, boneMassKg = Float.NaN, basalMetabolicRate = 1700),
            weightKg = weightKg,
            grantedPermissions = allPermissions,
            version = version
        )
        assertTrue(nonFiniteBoneMassRecords.none { it is BoneMassRecord })
        assertEquals(4, nonFiniteBoneMassRecords.size)
    }
}
