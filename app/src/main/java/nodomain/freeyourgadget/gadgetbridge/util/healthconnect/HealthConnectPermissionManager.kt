/*  Copyright (C) 2025-2026 Gideon Zenz, Thomas Kuehne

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
import androidx.fragment.app.FragmentActivity
import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

data class PermissionsResultOutcome(
    val success: Boolean,
    val healthConnectClient: HealthConnectClient?,
    val message: String?, // For toasts/UI feedback
    val messageType: Int = GB.INFO,
    val requiresUiRefresh: Boolean = false, // If UI needs to update based on permission change
    val startSync: Boolean = false, // If a sync should be initiated
    val promptForFullDaoReset: Boolean = false // True if UI should prompt user for full DAO reset
)

object HealthConnectPermissionManager {

    private val LOG = LoggerFactory.getLogger(HealthConnectPermissionManager::class.java)
    private val resetResumeInFlight = AtomicBoolean(false)


    const val PREF_KEY_LAST_GRANTED_HC_PERMISSIONS = "health_connect_last_granted_permissions"

    @JvmStatic
    fun isHealthConnectResetPromptPending(): Boolean =
        HealthConnectResetPromptState.isPromptPending(GBApplication.getPrefs().preferences)

    @JvmStatic
    fun acknowledgeHealthConnectResetPrompt(context: Context, resetRequested: Boolean) {
        val applicationContext = context.applicationContext
        GBApplication.app().applicationScope.launch(Dispatchers.IO) {
            try {
                val accepted = HealthConnectResetPromptState.acknowledgePrompt(
                    GBApplication.getPrefs().preferences,
                    resetRequested
                )
                if (accepted && resetRequested) {
                    resumePendingClearAllSyncStates(applicationContext)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LOG.error("Failed to persist the Health Connect reset-prompt response.", e)
            }
        }
    }

    @JvmStatic
    fun resumePendingClearAllSyncStates(context: Context) {
        if (!resetResumeInFlight.compareAndSet(false, true)) return
        val applicationContext = context.applicationContext
        try {
            GBApplication.app().applicationScope.launch(Dispatchers.IO) {
                var recheckPendingReset = false
                try {
                    val preferences = GBApplication.getPrefs().preferences
                    val requestId =
                        HealthConnectResetPromptState.pendingResetRequestId(preferences)
                            ?: return@launch
                    val components = androidHealthConnectPermissionComponents(applicationContext)
                    components.maintenance.clearAllSyncStates(
                        context = applicationContext,
                        shouldClear = {
                            HealthConnectResetPromptState.pendingResetRequestId(preferences) == requestId
                        },
                        completePendingReset = {
                            HealthConnectResetPromptState.completePendingReset(preferences, requestId)
                        }
                    )
                    recheckPendingReset = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LOG.error("Failed to apply the pending Health Connect sync-state reset.", e)
                } finally {
                    resetResumeInFlight.set(false)
                    if (recheckPendingReset) {
                        // A second reset may have been acknowledged while the first clear held
                        // the coordinator lock. Give it a fresh chance to run.
                        resumePendingClearAllSyncStates(applicationContext)
                    }
                }
            }
        } catch (e: Exception) {
            resetResumeInFlight.set(false)
            LOG.error("Failed to launch the pending Health Connect sync-state reset.", e)
        }
    }

    @JvmStatic
    suspend fun handlePermissionsResult(
        context: Context,
        grantedPermissionsFromFlow: Set<String>
    ): PermissionsResultOutcome {
        val healthConnectClient = HealthConnectClientProvider.healthConnectInit(context)
        return androidHealthConnectPermissionComponents(context).maintenance
            .handlePermissionsResult(context, grantedPermissionsFromFlow, healthConnectClient)
    }

    suspend fun checkPermissionChange(context: Context) =
        androidHealthConnectPermissionComponents(context).maintenance.checkPermissionChange()


    @JvmStatic
    suspend fun checkAndRectifyPermissions(context: Context) =
        androidHealthConnectPermissionComponents(context).maintenance.checkAndRectifyPermissions(context)

    @JvmStatic
    suspend fun clearAllSyncStates(context: Context) =
        androidHealthConnectPermissionComponents(context).maintenance.clearAllSyncStates(context)

    internal suspend fun resetSyncState(context: Context, gbDevice: GBDevice, dataType: HealthConnectDataType) =
        androidHealthConnectPermissionComponents(context).maintenance.resetSyncState(context, gbDevice, dataType)

    @JvmStatic
    fun showResetDialogIfNecessary(activity: FragmentActivity) =
        HealthConnectPermissionUiAdapter.showResetDialogIfNecessary(activity)
}
