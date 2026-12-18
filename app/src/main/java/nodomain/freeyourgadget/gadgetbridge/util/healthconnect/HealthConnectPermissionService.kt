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
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory

internal data class PermissionChangeAnalysis(
    val finalMessage: String?,
    val finalMessageType: Int,
    val shouldPromptForDaoReset: Boolean,
    val shouldStartSync: Boolean,
    val permissionsActuallyChanged: Boolean
)

/** Applies permission-change policy while leaving preference and DAO ownership to the repository. */
internal class HealthConnectPermissionService(
    private val repository: HealthConnectPermissionStore
) {
    private val log = LoggerFactory.getLogger(HealthConnectPermissionService::class.java)

    internal fun analyzePermissionChange(
        context: Context,
        newRelevantPermissions: Set<String>,
        oldRelevantPermissions: Set<String>
    ): PermissionChangeAnalysis {
        val changed = newRelevantPermissions != oldRelevantPermissions
        val shouldPromptForDaoReset = newRelevantPermissions.isEmpty() && oldRelevantPermissions.isNotEmpty()
        val shouldStartSync = newRelevantPermissions.any { it !in oldRelevantPermissions }
        if (shouldPromptForDaoReset) log.info("All relevant Health Connect permissions removed, will prompt for DAO reset.")
        if (shouldStartSync) log.info("Health Connect permissions newly granted, will start sync.")

        val messageAndType = if (!changed) {
            null to GB.INFO
        } else if (newRelevantPermissions.isEmpty()) {
            context.getString(R.string.health_connect_all_denied) to GB.WARN
        } else if (oldRelevantPermissions.isEmpty()) {
            context.getString(R.string.health_connect_all_granted) to GB.INFO
        } else {
            context.getString(R.string.health_connect_permission_changed) to GB.INFO
        }

        return PermissionChangeAnalysis(
            finalMessage = messageAndType.first,
            finalMessageType = messageAndType.second,
            shouldPromptForDaoReset = shouldPromptForDaoReset,
            shouldStartSync = shouldStartSync,
            permissionsActuallyChanged = changed
        )
    }

    internal suspend fun handlePermissionsResult(
        context: Context,
        grantedPermissionsFromFlow: Set<String>,
        healthConnectClient: HealthConnectClient?
    ): PermissionsResultOutcome {
        if (healthConnectClient == null) {
            log.warn("HealthConnectClient init failed during permission handling.")
            return PermissionsResultOutcome(
                success = false,
                healthConnectClient = null,
                message = context.getString(R.string.health_connect_failed_init),
                messageType = GB.ERROR,
                requiresUiRefresh = true
            )
        }

        val oldPermissions = repository.lastGrantedPermissions()
        val newPermissions =
            grantedPermissionsFromFlow.intersect(HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions())
        val analysis = analyzePermissionChange(context, newPermissions, oldPermissions)
        if (analysis.permissionsActuallyChanged) repository.storeLastGrantedPermissions(newPermissions)
        when {
            analysis.shouldPromptForDaoReset -> repository.setResetNeeded(true)
            newPermissions.isNotEmpty() && repository.isResetNeeded() -> repository.setResetNeeded(false)
        }

        return PermissionsResultOutcome(
            success = newPermissions.isNotEmpty(),
            healthConnectClient = healthConnectClient,
            message = analysis.finalMessage,
            messageType = analysis.finalMessageType,
            requiresUiRefresh = analysis.permissionsActuallyChanged,
            startSync = analysis.shouldStartSync,
            promptForFullDaoReset = analysis.shouldPromptForDaoReset
        )
    }
}
