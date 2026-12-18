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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectPermissionManagerTest {

    @Test
    fun `given a permission query cancellation when checking granted permissions then cancellation propagates unchanged`() = runBlocking {
        val cancellation = CancellationException("Permission check cancelled")
        val client = Mockito.mock(HealthConnectClient::class.java)
        val permissionController = Mockito.mock(PermissionController::class.java)
        Mockito.`when`(client.permissionController).thenReturn(permissionController)
        Mockito.doAnswer { throw cancellation }.`when`(permissionController).getGrantedPermissions()
        val settings = TestHealthConnectSettings()
        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = settings,
            userSettings = settings,
            permissionService = HealthConnectPermissionService(settings),
            syncStateRepository = TestHealthConnectSyncStateRepository(),
            clientFactory = HealthConnectClientFactory { client }
        )

        val thrown = try {
            maintenance.checkPermissionChange()
            null
        } catch (e: CancellationException) {
            e
        }

        assertSame(cancellation, thrown)
    }

    @Test
    fun `given height export when resolving permissions then height write permission is required`() {
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.HEIGHT)

        assertTrue(HealthPermission.getWritePermission(HeightRecord::class) in requiredPermissions)
    }

    @Test
    fun `given body water export when resolving permissions then body water write permission is required`() {
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.BODY_WATER_MASS)

        assertTrue(HealthPermission.getWritePermission(BodyWaterMassRecord::class) in requiredPermissions)
    }

    @Test
    fun `given bone mass export when resolving permissions then bone mass write permission is required`() {
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.BONE_MASS)

        assertEquals(setOf(HealthPermission.getWritePermission(BoneMassRecord::class)), requiredPermissions)
    }

    @Test
    fun `given lean body mass export when resolving permissions then lean body mass write permission is required`() {
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.LEAN_BODY_MASS)

        assertEquals(setOf(HealthPermission.getWritePermission(LeanBodyMassRecord::class)), requiredPermissions)
    }

    @Test
    fun `given only active calorie permission when checking activity permissions then permission is required`() {
        val grantedPermissions = setOf(
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        )
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.ACTIVITY)

        assertTrue(requiredPermissions.any { it in grantedPermissions })
    }

    @Test
    fun `given body fat export when resolving permissions then body fat write permission is required`() {
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.BODY_FAT)

        assertEquals(setOf(HealthPermission.getWritePermission(BodyFatRecord::class)), requiredPermissions)
    }

    @Test
    fun `all data types have permissions and recording metadata configured`() {
        val dataTypes = HealthConnectDataType.entries
        val permissionsByDataType = dataTypes.associateWith {
            HealthConnectPermissionPolicy.requiredPermissions(it)
        }
        assertEquals(dataTypes.toSet(), permissionsByDataType.filterValues { it.isNotEmpty() }.keys)
        assertEquals(
            permissionsByDataType.values.flatten().toSet(),
            HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions()
        )

        val device = Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
        val recordingMethods = dataTypes.associateWith {
            SyncMetadataFactory.forDataType(
                device,
                "5b8f29f6-4d82-4c87-87c7-241ca645f42a",
                it
            ).recordingMethod
        }
        val activelyRecorded = setOf(
            HealthConnectDataType.BLOOD_GLUCOSE,
            HealthConnectDataType.BLOOD_PRESSURE,
            HealthConnectDataType.WEIGHT,
            HealthConnectDataType.HEIGHT,
            HealthConnectDataType.BODY_FAT,
            HealthConnectDataType.BONE_MASS,
            HealthConnectDataType.BODY_WATER_MASS,
            HealthConnectDataType.LEAN_BODY_MASS
        )

        dataTypes.forEach { dataType ->
            val expectedRecordingMethod = when {
                dataType == HealthConnectDataType.HYDRATION ->
                    Metadata.RECORDING_METHOD_MANUAL_ENTRY
                dataType in activelyRecorded -> Metadata.RECORDING_METHOD_ACTIVELY_RECORDED
                else -> Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED
            }
            assertEquals(expectedRecordingMethod, recordingMethods.getValue(dataType))
        }
    }

    @Test
    fun `all data types have an explicit capability policy`() {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = Mockito.mock(GBDevice::class.java)
        val alwaysSupported = setOf(
            HealthConnectDataType.FLOORS_CLIMBED,
            HealthConnectDataType.HEIGHT,
            HealthConnectDataType.BODY_FAT,
            HealthConnectDataType.BONE_MASS,
            HealthConnectDataType.BODY_WATER_MASS,
            HealthConnectDataType.LEAN_BODY_MASS,
            HealthConnectDataType.BASAL_METABOLIC_RATE
        )

        HealthConnectDataType.entries.forEach { dataType ->
            assertEquals(
                "Unexpected capability policy for $dataType",
                dataType in alwaysSupported,
                HealthConnectDataTypeRegistry.definition(dataType).supportsDevice(coordinator, device)
            )
        }
    }
}
