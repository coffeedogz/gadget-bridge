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
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory

/** Serializes permission maintenance and sync-state mutations against Health Connect runs. */
internal class HealthConnectPermissionMaintenance(
    private val permissionRepository: HealthConnectPermissionStore,
    private val userSettings: HealthConnectUserSettings,
    private val permissionService: HealthConnectPermissionService,
    private val syncStateRepository: HealthConnectSyncStateRepository,
    private val clientFactory: HealthConnectClientFactory
) {
    private val log = LoggerFactory.getLogger(HealthConnectPermissionMaintenance::class.java)

    suspend fun handlePermissionsResult(
        context: Context,
        grantedPermissionsFromFlow: Set<String>,
        healthConnectClient: HealthConnectClient?
    ): PermissionsResultOutcome = HealthConnectSyncCoordinator.runSerialized {
        val oldPermissions = permissionRepository.lastGrantedPermissions()
        val newPermissions = grantedPermissionsFromFlow.intersect(
            HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions()
        )
        if (healthConnectClient != null && !resetCursorsForNewPermissions(oldPermissions, newPermissions)) {
            return@runSerialized PermissionsResultOutcome(
                success = false,
                healthConnectClient = healthConnectClient,
                message = context.getString(R.string.health_connect_permission_check_error),
                messageType = GB.ERROR,
                requiresUiRefresh = true
            )
        }
        permissionService.handlePermissionsResult(context, grantedPermissionsFromFlow, healthConnectClient)
    }

    suspend fun setResetNeeded(needed: Boolean) = HealthConnectSyncCoordinator.runSerialized {
        permissionRepository.setResetNeeded(needed)
        log.info("Set Health Connect reset prompt flag to {}", needed)
    }

    suspend fun checkPermissionChange() = HealthConnectSyncCoordinator.runSerialized {
        checkPermissionChangeLocked()
    }

    /**
     * Refreshes and reconciles the cached permissions while the caller already holds
     * [HealthConnectSyncCoordinator]'s mutex.
     */
    internal suspend fun checkPermissionChangeLocked() {
        if (!userSettings.isHealthConnectEnabled()) return

        val client = clientFactory.create() ?: return
        val currentPermissions = getGrantedPermissionsOrNull(client, "Failed to get current Health Connect permissions")
            ?: return
        val oldPermissions = permissionRepository.lastGrantedPermissions()
        val newPermissions =
            currentPermissions.intersect(HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions())
        val permissionsChanged = newPermissions != oldPermissions
        val shouldPromptForDaoReset =
            newPermissions.isEmpty() && oldPermissions.isNotEmpty()
        if (permissionsChanged) {
            log.info(
                "Health Connect permissions changed outside the app flow. Old: {}, new: {}",
                oldPermissions.size,
                newPermissions.size
            )
        }
        if (!applyPermissionReconciliation(
                oldPermissions = oldPermissions,
                newPermissions = newPermissions,
                permissionsChanged = permissionsChanged,
                shouldPromptForDaoReset = shouldPromptForDaoReset
            )
        ) {
            return
        }
        if (shouldPromptForDaoReset) {
            log.info("All Health Connect permissions have been revoked.")
        }
    }

    suspend fun checkAndRectifyPermissions(context: Context) = HealthConnectSyncCoordinator.runSerialized {
        log.info("Proactive Health Connect permission check starting.")
        val client = clientFactory.create()
        if (client == null) {
            log.warn("Proactive permission check: HealthConnectClient initialization failed.")
            return@runSerialized
        }

        val oldPermissions = permissionRepository.lastGrantedPermissions()
        val systemPermissions = getGrantedPermissionsOrNull(client, "Failed to read granted Health Connect permissions")
            ?: return@runSerialized
        val newPermissions =
            systemPermissions.intersect(HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions())
        val analysis = permissionService.analyzePermissionChange(context, newPermissions, oldPermissions)
        if (!applyPermissionReconciliation(
                oldPermissions = oldPermissions,
                newPermissions = newPermissions,
                permissionsChanged = analysis.permissionsActuallyChanged,
                shouldPromptForDaoReset = analysis.shouldPromptForDaoReset
            )
        ) {
            return@runSerialized
        }
    }

    suspend fun clearAllSyncStates(
        context: Context,
        shouldClear: () -> Boolean = { true },
        completePendingReset: (suspend () -> Unit)? = null
    ): Boolean = HealthConnectSyncCoordinator.runSerialized {
        if (!shouldClear()) return@runSerialized false
        syncStateRepository.clearAll()
        HealthConnectWorkoutSync.notifyStateChanged(context)
        if (completePendingReset != null) {
            completePendingReset()
        } else {
            permissionRepository.setResetNeeded(false)
        }
        true
    }

    suspend fun resetSyncState(
        context: Context,
        gbDevice: nodomain.freeyourgadget.gadgetbridge.impl.GBDevice,
        dataType: HealthConnectDataType
    ) = HealthConnectSyncCoordinator.runSerialized {
        try {
            syncStateRepository.resetSyncState(gbDevice, dataType)
            if (dataType == HealthConnectDataType.WORKOUTS) {
                HealthConnectWorkoutSync.notifyStateChanged(context)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to reset Health Connect sync state for {}({}).", gbDevice.aliasOrName, dataType.name, e)
        }
    }


    private suspend fun getGrantedPermissionsOrNull(client: HealthConnectClient, message: String): Set<String>? = try {
        client.permissionController.getGrantedPermissions()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.error(message, e)
        null
    }

    private suspend fun applyPermissionReconciliation(
        oldPermissions: Set<String>,
        newPermissions: Set<String>,
        permissionsChanged: Boolean,
        shouldPromptForDaoReset: Boolean
    ): Boolean {
        if (!resetCursorsForNewPermissions(oldPermissions, newPermissions)) return false
        if (permissionsChanged) {
            permissionRepository.storeLastGrantedPermissions(newPermissions)
        }
        when {
            shouldPromptForDaoReset -> permissionRepository.setResetNeeded(true)
            newPermissions.isNotEmpty() && permissionRepository.isResetNeeded() ->
                permissionRepository.setResetNeeded(false)
        }
        return true
    }

    private suspend fun resetCursorsForNewPermissions(
        oldPermissions: Set<String>,
        newPermissions: Set<String>
    ): Boolean = try {
        if (oldPermissions.isEmpty() && permissionRepository.isResetNeeded()) {
            log.info(
                "Preserving Health Connect sync cursors after permissions were restored following a kept full revocation."
            )
            return true
        }
        val newlyGrantedPermissions = newPermissions - oldPermissions
        if (newlyGrantedPermissions.isNotEmpty()) {
            val affectedDataTypes = HealthConnectDataType.entries.filterTo(mutableSetOf()) { dataType ->
                HealthConnectPermissionPolicy.requiredPermissions(dataType)
                    .any { it in newlyGrantedPermissions }
            }
            syncStateRepository.resetSyncStates(affectedDataTypes)
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.error("Failed to reset Health Connect cursors after permission change.", e)
        false
    }
}
