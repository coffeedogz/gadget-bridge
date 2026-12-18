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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger("AndroidHealthConnectWorkoutDeletion")

/**
 * Captures everything Health Connect deletion needs while the local workout, its summary data,
 * and its activity track are still available.
 */
internal suspend fun snapshotWorkoutForHealthConnectDeletion(
    context: Context,
    summary: BaseActivitySummary
): WorkoutSummarySnapshot? = withContext(Dispatchers.IO) {
    val baseSnapshot = snapshotWorkoutSummary(summary) ?: return@withContext null
    val deviceDatabaseId = baseSnapshot.deviceDatabaseId ?: return@withContext baseSnapshot
    val device = try {
        DeviceHelper.getInstance().findDeviceByDatabaseId(deviceDatabaseId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LOG.warn(
            "Unable to resolve device {} while preparing Health Connect workout deletion.",
            deviceDatabaseId,
            e
        )
        null
    } ?: return@withContext baseSnapshot
    val applicationContext = context.applicationContext
    snapshotWorkoutSummaryForDeletion(
        summary = summary,
        device = device,
        workoutRepository = DatabaseHealthConnectWorkoutRepository(applicationContext),
        userSettings = androidHealthConnectSettings(applicationContext)
    ) ?: baseSnapshot
}

internal fun scheduleAndroidHealthConnectWorkoutDeletion(
    context: Context,
    snapshots: List<WorkoutSummarySnapshot>
) {
    if (snapshots.isEmpty()) return

    val deletionUseCase = androidHealthConnectWorkoutDeletionUseCase(context.applicationContext)
    GBApplication.app().applicationScope.launch(Dispatchers.IO) {
        when (val result = deletionUseCase.delete(snapshots)) {
            is WorkoutDeletionResult.Failed -> LOG.warn("Health Connect workout deletion failed: {}", result)
            else -> Unit
        }
    }
}
