/*
    Copyright (C) 2026 JPRG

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
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package nodomain.freeyourgadget.gadgetbridge.service.devices.coospo

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLEOperation
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitAsyncProcessor
import nodomain.freeyourgadget.gadgetbridge.service.devices.miband.operations.OperationStatus
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils
import nodomain.freeyourgadget.gadgetbridge.util.FormatUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.notifications.GBProgressNotification
import org.slf4j.LoggerFactory
import java.io.File
import java.time.ZoneId

/**
 * Logic to download activity (.fit), the raw bluetooth support is in CoospoCS500DeviceSupport.
 *
 * Download files that are newer than the last fetch time and hands them to FitAsyncProcessor.
 *
 * This is a regular Gadgetbridge [AbstractBTLEOperation]: it is started with perform() (which calls
 * doPerform()) and MUST end in operationFinished(), which clears the busy state.
 *
 * Fetch time: like the other workout devices, the operation remembers the start time of the newest
 * imported workout in the device preference "lastSportsActivityTimeMillis". The entry "Reset fetch date"
 * in the menu of the workout list writes the same preference for every device, so it works here too:
 * set the date back, sync again, and the activities after that date are downloaded and imported again
 * (importing an activity that already exists updates it, it does not create a copy).
 *
 * All new activities are fetched in one run (as iGPSport does) as I find it better as only one
 * activity per run. The files are fetched oldest first and the run STOPS at the first file that
 * cannot be fetched. The fetch time then stays right in front of it, so that the file will get
 * tried again on the next sync. A file that never works can be skipped with "Reset fetch date".
 *
 * The operation itself does no GATT work. The transfer state machine lives in
 * [CoospoCS500DeviceSupport.requestFile]; this class only decides WHICH files to fetch, writes them
 * to disk and imports them. Therefore it never sets itself as a GattCallback, and all GATT events keep
 * going straight to the support class.
 */
class CoospoCS500FetchActivitiesOperation(
    support: CoospoCS500DeviceSupport
) : AbstractBTLEOperation<CoospoCS500DeviceSupport>(support) {

    companion object {
        private val LOG = LoggerFactory.getLogger(CoospoCS500FetchActivitiesOperation::class.java)

        /**
         * There is always a file with this name on the device. It contains the names of all
         * currently available activities files.
         */
        private const val FILELIST_NAME = "filelist.txt"

        /**
         * Gadgetbridge's standard fetch time for workouts, also set by "Reset fetch date" in the workout list,
         * see [nodomain.freeyourgadget.gadgetbridge.activities.workouts.WorkoutListActivity.resetFetchTimestampToChosenDate]
         * */
        private const val PREF_LAST_SPORTS_ACTIVITY_TIME = "lastSportsActivityTimeMillis"
    }

    private var pendingFiles: MutableList<CoospoCS500Protocol.ActivityFileEntry> = mutableListOf()
    private val downloadedFiles = mutableListOf<File>()
    private var newestDownloadedStartMillis = 0L
    private var totalToDownload = 0

    /** Used to display progress information in android's notification center */
    private val transferNotification = GBProgressNotification(context, GB.NOTIFICATION_CHANNEL_ID_TRANSFER)

    init {
        name = "CS500 fetch activities"
    }

    /** Called by perform(). Asynchronous: returns as soon as the first request is queued. */
    override fun doPerform() {
        LOG.info("CS500: starting activity fetch")

        if (!device.isBusy) {
            device.setBusyTask(R.string.busy_task_fetch_activity_data, context)
            device.sendDeviceUpdateIntent(context)
        }

        support.requestFile(
            FILELIST_NAME,
            onFailed = { _, reason ->
                LOG.error("CS500: could not read {}: {}", FILELIST_NAME, reason)
                finishAllDownloads()
            },
            callback = { _, content ->
                onFilelistReceived(content)
            }
        )
    }

    /** MUST be called exactly once when everything is done, successfully or not. */
    override fun operationFinished() {
        operationStatus = OperationStatus.FINISHED
        unsetBusy() // clears the busy task and sends the device update intent
    }

    private fun onFilelistReceived(content: ByteArray) {
        val list = CoospoCS500Protocol.parseFilelist(content, ZoneId.systemDefault())
        LOG.info("CS500: {} lists {} activities", FILELIST_NAME, list.size)

        val lastFetch = getLastFetchTime()
        // Entries without a readable time in the name cannot be compared with the fetch time. Fetching
        // them every time would import them again and again, so they are left out. But all activities
        // I saw until now have a time in the name.
        val undated = list.count { it.startTimeMillis == null }
        if (undated > 0) {
            LOG.warn("CS500: {} file(s) have no readable time in the name and are skipped", undated)
        }

        pendingFiles = list
            .filter { val t = it.startTimeMillis; t != null && t > lastFetch }
            .sortedBy { it.startTimeMillis ?: 0L }
            .toMutableList()
        totalToDownload = pendingFiles.size

        LOG.info("CS500: {} activities are newer than the fetch time {}", pendingFiles.size, lastFetch)

        if (pendingFiles.isNotEmpty()) {
            // Progress in bytes: the sizes are known from filelist.txt. Finished files count as total progress,
            // the file that is being received counts as "chunk" progress (see GBProgressNotification).
            transferNotification.start(
                R.string.busy_task_fetch_activity_data,
                0,
                pendingFiles.sumOf { it.size.toLong() }
            ) { progress, total ->
                context.getString(R.string.busy_task_progress_str, FormatUtils.formatBytes(progress), FormatUtils.formatBytes(total))
            }
        }
        downloadNextPendingFile()
    }

    private fun downloadNextPendingFile() {
        val next = pendingFiles.removeFirstOrNull()
        if (next == null) {
            finishAllDownloads()
            return
        }
        if (!device.isInitialized) {
            LOG.warn("CS500: device is no longer connected, stopping the fetch")
            pendingFiles.clear()
            finishAllDownloads()
            return
        }

        LOG.debug("CS500: requesting activity file '{}' ({} bytes)", next.filename, next.size)

        // expectedSize lets the device support verify the download against the size from filelist.txt
        support.requestFile(
            next.filename,
            expectedSize = next.size.toLong(),
            onProgress = { received -> transferNotification.setChunkProgress(received) },
            onFailed = { name, reason -> onActivityFileFailed(name, reason) }
        ) { filename, fileBytes ->
            onActivityFileReceived(next, filename, fileBytes)
        }
    }

    private fun onActivityFileReceived(entry: CoospoCS500Protocol.ActivityFileEntry, filename: String, bytes: ByteArray) {
        LOG.info("CS500: received '{}' ({} bytes)", filename, bytes.size)

        // Diagnostic only: the transfer itself is already verified (gaps + size).
        CoospoCS500Protocol.validateFit(bytes)?.let {
            LOG.warn("CS500: '{}' does not look like a complete FIT file: {}", filename, it)
        }

        val outputFile = try {
            val dir = support.getWritableExportDirectory()
            val file = File(dir, filename)
            FileUtils.copyStreamToFile(bytes.inputStream(), file)
            entry.startTimeMillis?.let { file.setLastModified(it) }
            file
        } catch (e: Exception) {
            onActivityFileFailed(filename, "cannot write the file: ${e.message}")
            return
        }

        downloadedFiles.add(outputFile)
        entry.startTimeMillis?.let { newestDownloadedStartMillis = maxOf(newestDownloadedStartMillis, it) }
        transferNotification.incrementTotalProgress(entry.size.toLong()) // also resets the "chunk" part

        downloadNextPendingFile()
    }

    private fun onActivityFileFailed(filename: String, reason: String) {
        LOG.error("CS500: download of '{}' failed: {}. Stopping here: this file and the newer ones are " +
                "fetched again on the next sync.", filename, reason)
        pendingFiles.clear() // the fetch time must not jump over the failed file
        downloadNextPendingFile() // ends the run and imports what was fetched so far
    }

    private fun finishAllDownloads() {
        // Local copies: used inside the anonymous callback object below
        val gbDevice = device
        val ctx = context

        transferNotification.finish() // harmless if it was never started

        if (downloadedFiles.isEmpty()) {
            LOG.info("CS500: no new activities to process")
            operationFinished()
            return
        }

        LOG.info("CS500: handing {} files to FitAsyncProcessor", downloadedFiles.size)
        transferNotification.start(R.string.busy_task_processing_files, 0, downloadedFiles.size.toLong())

        val fitAsyncProcessor = FitAsyncProcessor(ctx, gbDevice)
        fitAsyncProcessor.process(downloadedFiles, false, object : FitAsyncProcessor.Callback {
            override fun onProgress(i: Int) {
                transferNotification.setTotalProgress(i.toLong())
            }

            override fun onFinish() {
                saveLastFetchTime(newestDownloadedStartMillis) // only after the import
                transferNotification.finish()
                operationFinished() // busy cleared first ...
                GB.signalActivityDataFinish(gbDevice) // ... then the UI is told that new data is available
            }
        })
    }

    // --- fetch time ------------------------------------------------------------------------

    private fun getLastFetchTime(): Long =
        getDevicePrefs().getLong(PREF_LAST_SPORTS_ACTIVITY_TIME, 0L)

    private fun saveLastFetchTime(millis: Long) {
        if (millis <= getLastFetchTime()) return
        getDevicePrefs().edit().putLong(PREF_LAST_SPORTS_ACTIVITY_TIME, millis).apply()
    }

    private fun getDevicePrefs() =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)
}
