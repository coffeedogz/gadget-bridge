/*  Copyright (C) 2025-2026 Gideon Zenz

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

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory

class HealthConnectSyncWorker(context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    companion object {
        private val LOG = LoggerFactory.getLogger(HealthConnectSyncWorker::class.java)
        private const val NOTIFICATION_ID = 123
        const val INPUT_DEVICE_ADDRESS = "device_address"
    }

    override suspend fun doWork(): Result {
        LOG.info("Health Connect sync worker started")

        return try {
            performSync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.error("Health Connect sync worker failed", e)
            Result.failure()
        }
    }

    private suspend fun performSync(): Result {
        val runtime = androidHealthConnectRuntime(applicationContext)

        if (!runtime.settings.isHealthConnectEnabled()) {
            LOG.info("Health Connect is disabled, aborting sync.")
            return Result.failure()
        }

        try {
            setForeground(getForegroundInfo())
        } catch (e: IllegalStateException) {
            // Android 12+ can reject background FGS starts, and Android 15 can reject dataSync
            // workers after the quota is exhausted. Continue as a normal background worker.
            LOG.warn("Unable to promote Health Connect worker to foreground; continuing in background.", e)
        }
        val outcome = try {
            performHealthConnectSync(runtime)
        } finally {
            HealthConnectWorkoutSync.notifyStateChanged(applicationContext)
        }

        return when (outcome) {
            is HealthConnectSyncOutcome.Success -> {
                LOG.info("Health Connect sync worker finished successfully.")
                Result.success()
            }

            is HealthConnectSyncOutcome.Retry -> {
                LOG.warn("Health Connect sync worker finished with retryable outcome: {}", outcome.message)
                Result.retry()
            }

            is HealthConnectSyncOutcome.PermanentFailure -> {
                LOG.error("Health Connect sync worker failed permanently: {}", outcome.message, outcome.cause)
                Result.failure()
            }
        }
    }

    private suspend fun performHealthConnectSync(runtime: AndroidHealthConnectRuntime): HealthConnectSyncOutcome {
        LOG.info("SyncWorker: Starting HC data sync")

        // Extract device address from input data, if provided
        val deviceAddress = inputData.getString(INPUT_DEVICE_ADDRESS)
        if (!deviceAddress.isNullOrEmpty()) {
            LOG.info("SyncWorker: Syncing specific device: {}", deviceAddress)
        } else {
            LOG.info("SyncWorker: Syncing all selected devices")
        }

        val summaryCallback: suspend (String, Boolean) -> Unit = { summary, _ ->
            setProgress(Data.Builder().putString("progress", summary).build())
        }

        val outcome = runtime.runner.sync(
            summaryCallback = summaryCallback,
            deviceAddress = deviceAddress
        )
        LOG.info("SyncWorker: HC data sync completed with outcome: {}", outcome)
        return outcome
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val context = applicationContext
        val channelId = GB.NOTIFICATION_CHANNEL_ID_HEALTH_CONNECT_SYNC
        val title = context.getString(R.string.health_connect_sync_notification_title)
        val message = context.getString(R.string.health_connect_sync_notification_message)

        val notification: Notification = NotificationCompat.Builder(context, channelId)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
