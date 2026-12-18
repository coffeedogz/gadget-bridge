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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectPermissionMaintenanceTest {

    @Test
    fun `startup reconciliation preserves an already pending reset prompt`() = runBlocking {
        val permissionStore = TestPermissionStore(resetNeeded = true)
        val client = Mockito.mock(HealthConnectClient::class.java)
        val permissionController = Mockito.mock(PermissionController::class.java)
        Mockito.`when`(client.permissionController).thenReturn(permissionController)
        Mockito.`when`(permissionController.getGrantedPermissions()).thenReturn(emptySet())

        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = permissionStore,
            userSettings = TestUserSettings(),
            permissionService = HealthConnectPermissionService(permissionStore),
            syncStateRepository = TestHealthConnectSyncStateRepository(),
            clientFactory = HealthConnectClientFactory { client }
        )

        maintenance.checkAndRectifyPermissions(Mockito.mock(Context::class.java))

        assertTrue(permissionStore.isResetNeeded())
    }

    @Test
    fun `given pending reset and restored permissions when startup reconciles then reset prompt clears`() = runBlocking {
        val restoredPermissions = setOf(
            HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.SLEEP).first()
        )
        val permissionStore = TestPermissionStore(resetNeeded = true)
        val stateRepository = TestHealthConnectSyncStateRepository()
        val client = healthConnectClientWithGrantedPermissions(restoredPermissions)
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.getString(Mockito.anyInt())).thenReturn("Permissions changed")
        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = permissionStore,
            userSettings = TestUserSettings(),
            permissionService = HealthConnectPermissionService(permissionStore),
            syncStateRepository = stateRepository,
            clientFactory = HealthConnectClientFactory { client }
        )

        maintenance.checkAndRectifyPermissions(context)

        assertFalse(permissionStore.isResetNeeded())
        assertEquals(restoredPermissions, permissionStore.lastGrantedPermissions())
        assertTrue(stateRepository.resetDataTypes.isEmpty())
    }

    @Test
    fun `given pending reset and restored permissions when permissions change externally then reset prompt clears`() = runBlocking {
        val restoredPermissions = setOf(
            HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.SLEEP).first()
        )
        val permissionStore = TestPermissionStore(resetNeeded = true)
        val stateRepository = TestHealthConnectSyncStateRepository()
        val client = healthConnectClientWithGrantedPermissions(restoredPermissions)
        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = permissionStore,
            userSettings = TestUserSettings(),
            permissionService = HealthConnectPermissionService(permissionStore),
            syncStateRepository = stateRepository,
            clientFactory = HealthConnectClientFactory { client }
        )

        maintenance.checkPermissionChange()

        assertFalse(permissionStore.isResetNeeded())
        assertEquals(restoredPermissions, permissionStore.lastGrantedPermissions())
        assertTrue(stateRepository.resetDataTypes.isEmpty())
    }

    @Test
    fun `given pending reset and restored permissions when permission result is handled then reset prompt clears`() = runBlocking {
        val restoredPermissions = setOf(
            HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.SLEEP).first()
        )
        val permissionStore = TestPermissionStore(resetNeeded = true)
        val stateRepository = TestHealthConnectSyncStateRepository()
        val client = healthConnectClientWithGrantedPermissions(restoredPermissions)
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.getString(Mockito.anyInt())).thenReturn("Permissions changed")
        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = permissionStore,
            userSettings = TestUserSettings(),
            permissionService = HealthConnectPermissionService(permissionStore),
            syncStateRepository = stateRepository,
            clientFactory = HealthConnectClientFactory { client }
        )

        maintenance.handlePermissionsResult(context, restoredPermissions, client)

        assertFalse(permissionStore.isResetNeeded())
        assertEquals(restoredPermissions, permissionStore.lastGrantedPermissions())
        assertTrue(stateRepository.resetDataTypes.isEmpty())
    }

    @Test
    fun `adding a composite permission resets cursors for affected data types`() = runBlocking {
        val bodyCompositionPermissions = HealthConnectPermissionPolicy.requiredPermissions(
            HealthConnectDataType.BODY_COMPOSITION
        )
        val addedPermission = bodyCompositionPermissions.last()
        val oldPermissions = bodyCompositionPermissions - addedPermission
        val permissionStore = TestPermissionStore(resetNeeded = false, permissions = oldPermissions)
        val stateRepository = TestHealthConnectSyncStateRepository()
        val client = Mockito.mock(HealthConnectClient::class.java)
        val permissionController = Mockito.mock(PermissionController::class.java)
        Mockito.`when`(client.permissionController).thenReturn(permissionController)
        Mockito.`when`(permissionController.getGrantedPermissions()).thenReturn(bodyCompositionPermissions)
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.getString(Mockito.anyInt())).thenReturn("Permissions changed")
        val service = HealthConnectPermissionService(permissionStore)
        val maintenance = HealthConnectPermissionMaintenance(
            permissionRepository = permissionStore,
            userSettings = TestUserSettings(),
            permissionService = service,
            syncStateRepository = stateRepository,
            clientFactory = HealthConnectClientFactory { client }
        )

        val outcome = maintenance.handlePermissionsResult(context, bodyCompositionPermissions, client)

        val expectedDataTypes = HealthConnectDataType.entries.filterTo(mutableSetOf()) { dataType ->
            HealthConnectPermissionPolicy.requiredPermissions(dataType)
                .contains(addedPermission)
        }
        assertTrue(outcome.startSync)
        assertEquals(expectedDataTypes, stateRepository.resetDataTypes)
        assertEquals(bodyCompositionPermissions, permissionStore.lastGrantedPermissions())
    }

    @Test
    fun `given cursor reset failure when handling permission result then failure is returned without storing permissions`() = runBlocking {
        val newPermissions = HealthConnectPermissionPolicy.requiredPermissions(
            HealthConnectDataType.BODY_COMPOSITION
        )
        val oldPermissions = newPermissions - newPermissions.last()
        val permissionStore = TestPermissionStore(resetNeeded = false, permissions = oldPermissions)
        val client = healthConnectClientWithGrantedPermissions(newPermissions)
        val context = contextWithPermissionMessage()
        val maintenance = maintenance(
            permissionStore,
            failingSyncStateRepository(IllegalStateException("database unavailable")),
            client
        )

        val outcome = maintenance.handlePermissionsResult(context, newPermissions, client)

        assertFalse(outcome.success)
        assertEquals(oldPermissions, permissionStore.lastGrantedPermissions())
    }

    @Test
    fun `given cursor reset failure when permissions change externally then new permissions are not stored`() = runBlocking {
        val newPermissions = HealthConnectPermissionPolicy.requiredPermissions(
            HealthConnectDataType.BODY_COMPOSITION
        )
        val oldPermissions = newPermissions - newPermissions.last()
        val permissionStore = TestPermissionStore(resetNeeded = false, permissions = oldPermissions)
        val client = healthConnectClientWithGrantedPermissions(newPermissions)
        val maintenance = maintenance(
            permissionStore,
            failingSyncStateRepository(IllegalStateException("database unavailable")),
            client
        )

        maintenance.checkPermissionChange()

        assertEquals(oldPermissions, permissionStore.lastGrantedPermissions())
    }

    @Test
    fun `given cursor reset failure when startup reconciles permissions then new permissions are not stored`() = runBlocking {
        val newPermissions = HealthConnectPermissionPolicy.requiredPermissions(
            HealthConnectDataType.BODY_COMPOSITION
        )
        val oldPermissions = newPermissions - newPermissions.last()
        val permissionStore = TestPermissionStore(resetNeeded = false, permissions = oldPermissions)
        val client = healthConnectClientWithGrantedPermissions(newPermissions)
        val maintenance = maintenance(
            permissionStore,
            failingSyncStateRepository(IllegalStateException("database unavailable")),
            client
        )

        maintenance.checkAndRectifyPermissions(contextWithPermissionMessage())

        assertEquals(oldPermissions, permissionStore.lastGrantedPermissions())
    }

    @Test
    fun `given cursor reset cancellation when permissions change externally then cancellation is rethrown`() = runBlocking {
        val newPermissions = HealthConnectPermissionPolicy.requiredPermissions(
            HealthConnectDataType.BODY_COMPOSITION
        )
        val oldPermissions = newPermissions - newPermissions.last()
        val permissionStore = TestPermissionStore(resetNeeded = false, permissions = oldPermissions)
        val client = healthConnectClientWithGrantedPermissions(newPermissions)
        val maintenance = maintenance(
            permissionStore,
            failingSyncStateRepository(CancellationException("cancelled")),
            client
        )
        var cancellationRethrown = false

        try {
            maintenance.checkPermissionChange()
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }

        assertTrue(cancellationRethrown)
        assertEquals(oldPermissions, permissionStore.lastGrantedPermissions())
    }

    @Test
    fun `stale pending reset is rejected inside the coordinator lock before clearing data`() = runBlocking {
        val permissionStore = TestPermissionStore(resetNeeded = true)
        var clearCalls = 0
        val repository = object : HealthConnectSyncStateRepository by TestHealthConnectSyncStateRepository() {
            override suspend fun clearAll() {
                clearCalls++
            }
        }
        val maintenance = maintenance(
            permissionStore,
            repository,
            Mockito.mock(HealthConnectClient::class.java)
        )
        var completed = false

        val cleared = maintenance.clearAllSyncStates(
            context = Mockito.mock(Context::class.java),
            shouldClear = { false },
            completePendingReset = { completed = true }
        )

        assertFalse(cleared)
        assertEquals(0, clearCalls)
        assertFalse(completed)
        assertTrue(permissionStore.isResetNeeded())
    }

    private class TestPermissionStore(
        private var resetNeeded: Boolean,
        private var permissions: Set<String> = emptySet()
    ) : HealthConnectPermissionStore {
        override suspend fun lastGrantedPermissions(): Set<String> = permissions

        override suspend fun storeLastGrantedPermissions(permissions: Set<String>) {
            this.permissions = permissions
        }

        override suspend fun isResetNeeded(): Boolean = resetNeeded

        override suspend fun setResetNeeded(needed: Boolean) {
            resetNeeded = needed
        }
    }

    private suspend fun healthConnectClientWithGrantedPermissions(permissions: Set<String>): HealthConnectClient {
        val client = Mockito.mock(HealthConnectClient::class.java)
        val permissionController = Mockito.mock(PermissionController::class.java)
        Mockito.`when`(client.permissionController).thenReturn(permissionController)
        Mockito.`when`(permissionController.getGrantedPermissions()).thenReturn(permissions)
        return client
    }

    private fun maintenance(
        permissionStore: TestPermissionStore,
        syncStateRepository: HealthConnectSyncStateRepository,
        client: HealthConnectClient
    ) = HealthConnectPermissionMaintenance(
        permissionRepository = permissionStore,
        userSettings = TestUserSettings(),
        permissionService = HealthConnectPermissionService(permissionStore),
        syncStateRepository = syncStateRepository,
        clientFactory = HealthConnectClientFactory { client }
    )

    private fun failingSyncStateRepository(failure: Exception): HealthConnectSyncStateRepository =
        object : HealthConnectSyncStateRepository by TestHealthConnectSyncStateRepository() {
            override suspend fun resetSyncStates(dataTypes: Set<HealthConnectDataType>) {
                throw failure
            }
        }

    private fun contextWithPermissionMessage(): Context = Mockito.mock(Context::class.java).also { context ->
        Mockito.`when`(context.getString(Mockito.anyInt())).thenReturn("Permissions changed")
    }

    private class TestUserSettings : HealthConnectUserSettings {
        override suspend fun selectedDeviceAddresses(): Set<String> = emptySet()

        override suspend fun isDeviceSelected(address: String): Boolean = false

        override suspend fun initialSyncStartEpochSecond(): Long? = null

        override suspend fun detailedWorkoutSyncEnabled(): Boolean = false

        override suspend fun isHealthConnectEnabled(): Boolean = true
    }
}
