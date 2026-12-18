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
package nodomain.freeyourgadget.gadgetbridge.activities.preferences

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.PermissionsResultOutcome
import java.util.function.Consumer

object HealthConnectPreferencesCoroutineAdapter {
    internal suspend fun <T> runHealthConnectOperation(
        operation: suspend () -> T,
        onResult: Consumer<T>,
        onError: Consumer<Exception>
    ) {
        val result = try {
            operation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError.accept(e)
            return
        }
        onResult.accept(result)
    }

    @JvmStatic
    fun fetchGrantedPermissions(
        fragment: Fragment,
        client: HealthConnectClient,
        onResult: Consumer<Set<String>>,
        onError: Consumer<Exception>
    ) {
        val applicationContext = fragment.requireContext().applicationContext
        fragment.lifecycleScope.launch {
            runHealthConnectOperation(
                operation = {
                    val grantedPermissions = withContext(Dispatchers.IO) {
                        getGrantedHealthConnectPermissions(client)
                    }
                    withContext(Dispatchers.IO) {
                        HealthConnectPermissionManager.handlePermissionsResult(
                            applicationContext,
                            grantedPermissions
                        )
                    }
                    grantedPermissions
                },
                onResult = onResult,
                onError = onError
            )
        }
    }

    @JvmStatic
    fun handlePermissionResult(
        fragment: Fragment,
        context: Context,
        grantedPermissions: Set<String>,
        onResult: Consumer<PermissionsResultOutcome>,
        onError: Consumer<Exception>
    ) {
        fragment.lifecycleScope.launch {
            runHealthConnectOperation(
                operation = {
                    withContext(Dispatchers.IO) {
                        HealthConnectPermissionManager.handlePermissionsResult(
                            context.applicationContext,
                            grantedPermissions
                        )
                    }
                },
                onResult = onResult,
                onError = onError
            )
        }
    }

    @JvmStatic
    fun checkPermissionState(
        fragment: Fragment,
        context: Context,
        onResult: Consumer<Boolean>,
        onError: Consumer<Exception>
    ) {
        fragment.lifecycleScope.launch {
            val applicationContext = context.applicationContext
            runHealthConnectOperation(
                operation = {
                    withContext(Dispatchers.IO) {
                        HealthConnectPermissionManager.checkPermissionChange(applicationContext)
                        HealthConnectPermissionManager.isHealthConnectResetPromptPending()
                    }
                },
                onResult = onResult,
                onError = onError
            )
        }
    }
}
