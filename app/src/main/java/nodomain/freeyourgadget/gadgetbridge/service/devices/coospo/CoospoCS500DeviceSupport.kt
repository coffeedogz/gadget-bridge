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

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.SetDeviceStateAction
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.IntentListener
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.battery.BatteryInfo
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.battery.BatteryInfoProfile
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfo
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfoProfile
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Coospo CS500 device support.
 *
 * Handles the bluetooth protocol:
 * - the standard services deviceInfo and batteryInfo,
 * - the different coospo proprietary channels (at raw level, more logic
 *   in CoospoCS500FetchActivitiesOperation)
 * - frame reassembly
 * - crc check (currently without dropping the data)
 * - timeout, retry
 *
 * Channels from the proprietary service fda0:
 *   fda1  request / response channel
 *   fda2  second command channel (settings, transfer confirmation)
 *   fda3  transfer control channel, the device announces, the app acknowledges
 *   fda4  bulk data (file content in chunks)
 *
 * File download flow as seen in the captures of the official app:
 *
 *   App    -> fda1  request   op 0x32 (prepare, no payload)
 *   Device -> fda1  response  op 0x32                              -> App acknowledges (0x2_)
 *   App    -> fda1  request   op 0x29  payload: 0A <len> <file name>
 *   Device -> fda1  response  (short confirmation, content not decoded) -> App acknowledges (0x2_)
 *   Device -> fda3  notice    op 0x2B  payload: 0A <len> <file name> 10 <size, doubled> -> App acknowledges (0xA_)
 *   Device -> fda4  N chunks  [ index(4) ][ data ][ checksum ]
 *   Device -> fda3  notice    op 0x2E  (transfer is over)           -> App acknowledges (0xA_)
 *   App    -> fda2  request   op 0x2F  payload: 08 01
 */
class CoospoCS500DeviceSupport : AbstractBTLESingleDeviceSupport(LOG) {

    private val deviceInfoProfile: DeviceInfoProfile<CoospoCS500DeviceSupport>
    private val batteryInfoProfile: BatteryInfoProfile<CoospoCS500DeviceSupport>

    override fun useAutoConnect(): Boolean {
        return false
    }

    private enum class TransferState { IDLE, AWAITING_PREPARE_REPLY, AWAITING_ANNOUNCEMENT, RECEIVING_CHUNKS }

    fun interface FileDownloadCallback {
        fun onFileReceived(filename: String, content: ByteArray)
    }

    private class DownloadRequest(
        val filename: String,
        val expectedSize: Long?,
        val onProgress: ((bytesReceived: Long) -> Unit)?,
        val onFailed: (filename: String, reason: String) -> Unit,
        val callback: FileDownloadCallback
    ) {
        var attempt = 1
    }

    private var transferState = TransferState.IDLE
    private var request: DownloadRequest? = null
    private val chunks = CoospoCS500Protocol.ChunkBuffer()
    private var announcedSize: Long? = null
    private var lastProgressReportMs = 0L

    private val fda1Rx = CoospoCS500Protocol.FrameAssembler()
    private val fda2Rx = CoospoCS500Protocol.FrameAssembler()
    private val fda3Rx = CoospoCS500Protocol.FrameAssembler()

    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = Runnable { onWatchdog() }

    // Same value as before. TODO: compare with the ATT "Exchange MTU Request" in the capture and log the
    // negotiated MTU (onMtuChanged) - the device sends 193-byte chunks.
    private val mtuSize = 247

    init {
        addSupportedService(GattService.SERVICE_GAP.uuid)
        addSupportedService(GattService.SERVICE_BATTERY.uuid)
        addSupportedService(GattService.SERVICE_DEVICE_INFORMATION.uuid)
        addSupportedService(SERVICE_FDA0)

        val mListener = IntentListener { intent ->
            when (intent?.action) {
                DeviceInfoProfile.ACTION_DEVICE_INFO ->
                    handleDeviceInfo(intent.getParcelableCompat<DeviceInfo>(DeviceInfoProfile.EXTRA_DEVICE_INFO)!!)

                BatteryInfoProfile.ACTION_BATTERY_INFO ->
                    handleBatteryInfo(intent.getParcelableCompat<BatteryInfo>(BatteryInfoProfile.EXTRA_BATTERY_INFO)!!)
            }
        }

        deviceInfoProfile = DeviceInfoProfile(this)
        deviceInfoProfile.addListener(mListener)
        addSupportedProfile(deviceInfoProfile)

        batteryInfoProfile = BatteryInfoProfile(this)
        batteryInfoProfile.addListener(mListener)
        addSupportedProfile(batteryInfoProfile)
    }

    override fun dispose() {
        synchronized(ConnectionMonitor) {
            cancelTimers()
            super.dispose()
        }
    }

    override fun initializeDevice(builder: TransactionBuilder): TransactionBuilder {
        // A previous connection may have died mid-transfer. Without this reset the state machine
        // would stay in RECEIVING_CHUNKS / AWAITING_* and every further requestFile() was ignored.
        synchronized(this) {
            failCurrentRequest("connection (re-)initialised, previous transfer aborted")
        }
        fda1Rx.reset()
        fda2Rx.reset()
        fda3Rx.reset()
        sidCounter = 0

        builder.requestMtu(mtuSize)
        builder.add(SetDeviceStateAction(device, GBDevice.State.INITIALIZING, context))

        deviceInfoProfile.requestDeviceInfo(builder)
        batteryInfoProfile.requestBatteryInfo(builder)
        batteryInfoProfile.enableNotify(builder, true)

        // Subscription order mirrors what the official app does in the capture: fda1..fda4.
        // The device does not react at all if one of them is left unsubscribed.
        builder.notify(getCharacteristic(CHAR_FDA1), true)
        builder.notify(getCharacteristic(CHAR_FDA2), true)
        builder.notify(getCharacteristic(CHAR_FDA3), true)
        builder.notify(getCharacteristic(CHAR_FDA4), true)

        builder.add(SetDeviceStateAction(device, GBDevice.State.INITIALIZED, context))
        return builder
    }

    private fun handleDeviceInfo(deviceInfo: DeviceInfo) {
        LOG.debug("Device info: {}", deviceInfo)
        val versionCmd = GBDeviceEventVersionInfo()

        if (deviceInfo.hardwareRevision != null) {
            versionCmd.hwVersion = deviceInfo.hardwareRevision
        }

        if (deviceInfo.firmwareRevision != null) {
            versionCmd.fwVersion = deviceInfo.firmwareRevision
            versionCmd.fwVersion2 = deviceInfo.softwareRevision
        } else if (deviceInfo.softwareRevision != null) {
            versionCmd.fwVersion = deviceInfo.softwareRevision
        }

        handleGBDeviceEvent(versionCmd)
    }

    private fun handleBatteryInfo(info: BatteryInfo) {
        LOG.debug("Battery info: {}", info)
        val batteryCmd = GBDeviceEventBatteryInfo()
        batteryCmd.level = info.percentCharged
        handleGBDeviceEvent(batteryCmd)
    }

    // =======================================================================================
    // Bluetooth notifications
    // =======================================================================================

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        if (characteristic.uuid != CHAR_FDA4) { // fda4 is far too chatty for per-chunk logging
            LOG.debug("CS500 notify {}: {}", characteristic.uuid, CoospoCS500Protocol.hex(value))
        }
        super.onCharacteristicChanged(gatt, characteristic, value)

        when (characteristic.uuid) {
            CHAR_FDA1 -> for (wire in fda1Rx.feed(value)) handleFda1(wire)
            CHAR_FDA2 -> for (wire in fda2Rx.feed(value)) handleFda2(wire)
            CHAR_FDA3 -> for (wire in fda3Rx.feed(value)) handleFda3(wire)
            CHAR_FDA4 -> handleFda4(value)
        }
        return true
    }

    private fun parseRx(wire: ByteArray, channel: String): CoospoCS500Protocol.Frame? {
        val frame = CoospoCS500Protocol.parseFrame(wire)
        if (frame == null) {
            LOG.warn("CS500: unparsable frame on {}: {}", channel, CoospoCS500Protocol.hex(wire))
            return null
        }
        if (!frame.crcOk) {
            // Processed anyway (the first working version never checked the CRC). If this shows up in
            // real logs, the receive-side handling of byte stuffing needs another look.
            LOG.warn("CS500: CRC mismatch on {} (processing anyway): {}", channel, CoospoCS500Protocol.hex(wire))
        }
        return frame
    }

    /** fda1: responses to our requests. Every response is acked (0x2_). */
    @Synchronized
    private fun handleFda1(wire: ByteArray) {
        val frame = parseRx(wire, "fda1") ?: return
        if (frame.role != CoospoCS500Protocol.ROLE_FDA1_RESPONSE) return
        sendAck(CHAR_FDA1, CoospoCS500Protocol.ROLE_FDA1_ACK, frame.sid)

        if (frame.opcode == CoospoCS500Protocol.OP_PREPARE) {
            onPrepareReply()
        } else {
            // e.g. the short confirmation of the file request; its content was never decoded
            LOG.debug("CS500: fda1 response, opcode={}", frame.opcode)
        }
    }

    /** fda2: currently only logged as not really needed to download the activities. */
    @Synchronized
    private fun handleFda2(wire: ByteArray) {
        val frame = parseRx(wire, "fda2") ?: return
        LOG.debug("CS500: fda2 frame role=0x{} sid={} opcode={}",
            Integer.toHexString(frame.role), frame.sid, frame.opcode)
    }

    /** fda3: the DEVICE sends notices (0x8_), we ack every one of them (0xA_), even unknown ones. */
    @Synchronized
    private fun handleFda3(wire: ByteArray) {
        val frame = parseRx(wire, "fda3") ?: return
        if (frame.role != CoospoCS500Protocol.ROLE_FDA3_NOTICE) return
        sendAck(CHAR_FDA3, CoospoCS500Protocol.ROLE_FDA3_ACK, frame.sid)

        when (frame.opcode) {
            CoospoCS500Protocol.OP_FILE_ANNOUNCEMENT -> onAnnouncement(frame.payload)
            CoospoCS500Protocol.OP_TRANSFER_END -> onTransferEnd()
            else -> LOG.warn("CS500: unknown fda3 notice, opcode={}", frame.opcode)
        }
    }

    /** fda4: raw bulk data: [ index(4) ][ data ][ checksum ]. */
    @Synchronized
    private fun handleFda4(raw: ByteArray) {
        if (transferState != TransferState.RECEIVING_CHUNKS) return

        val chunk = CoospoCS500Protocol.parseChunk(raw)
        if (chunk == null) {
            LOG.warn("CS500: could not parse fda4 chunk ({} bytes), ignoring", raw.size)
            return
        }
        if (!chunk.checksumValid) {
            LOG.warn("CS500: chunk #{} checksum mismatch", chunk.index)
        }
        chunks.add(chunk)
        reportProgress()
        armWatchdog(CHUNK_IDLE_TIMEOUT_MS)
    }

    /** At most every PROGRESS_REPORT_INTERVAL_MS: a notification cannot show more, and a large file has ~1300 chunks. */
    private fun reportProgress() {
        val onProgress = request?.onProgress ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgressReportMs < PROGRESS_REPORT_INTERVAL_MS) return
        lastProgressReportMs = now
        onProgress(chunks.totalBytes)
    }

    // =======================================================================================
    // Transfer state machine
    // =======================================================================================

    private fun onPrepareReply() {
        if (transferState != TransferState.AWAITING_PREPARE_REPLY) return
        sendFileRequest()
    }

    private fun onAnnouncement(payload: ByteArray) {
        val req = request
        if (req == null || transferState == TransferState.IDLE) {
            LOG.warn("CS500: file announcement without an active request, ignoring")
            return
        }
        val info = CoospoCS500Protocol.parseFileAnnouncement(payload)
        LOG.debug("CS500: file announcement name={} size={}", info.filename, info.size)

        if (info.filename != null && info.filename != req.filename) {
            LOG.warn("CS500: announced '{}' but '{}' was requested", info.filename, req.filename)
        }
        announcedSize = info.size
        chunks.clear()
        lastProgressReportMs = 0L
        req.onProgress?.invoke(0L) // also resets the bar when this is a retry
        transferState = TransferState.RECEIVING_CHUNKS
        armWatchdog(CHUNK_IDLE_TIMEOUT_MS)
    }

    private fun onTransferEnd() {
        if (transferState != TransferState.RECEIVING_CHUNKS) {
            LOG.warn("CS500: 'transfer end' notice in state {}, ignoring", transferState)
            return
        }
        finishTransfer()
    }

    private fun sizeCandidates(req: DownloadRequest): List<Long> =
        listOfNotNull(announcedSize, req.expectedSize)

    private fun finishTransfer() {
        cancelTimers()
        val req = request
        if (req == null) {
            resetTransferState()
            return
        }

        val missing = chunks.missingIndices()
        val data = chunks.assemble()
        val candidates = sizeCandidates(req)
        // The announced size and the size from filelist.txt should agree.
        val sizeOk = candidates.isEmpty() || candidates.any { it == data.size.toLong() }

        if (missing.isEmpty() && sizeOk) {
            if (chunks.checksumErrors > 0) {
                LOG.warn("CS500: '{}' complete but {} chunk checksum(s) did not match", req.filename, chunks.checksumErrors)
            }
            LOG.info("CS500: file '{}' fully received ({} bytes, {} chunks)", req.filename, data.size, chunks.count)

            resetTransferState() // state reset FIRST: the callback may immediately request the next file
            sendConfirm()
            req.callback.onFileReceived(req.filename, data)
            return
        }

        retryOrFail(
            "incomplete transfer of '${req.filename}': ${data.size}/${candidates.firstOrNull() ?: "?"} bytes, " +
                    "${missing.size} missing chunk(s), ${chunks.checksumErrors} checksum error(s)"
        )
    }

    @Synchronized
    private fun onWatchdog() {
        when (transferState) {
            TransferState.IDLE -> Unit
            TransferState.AWAITING_PREPARE_REPLY, TransferState.AWAITING_ANNOUNCEMENT ->
                retryOrFail("no answer from the device while $transferState")

            TransferState.RECEIVING_CHUNKS -> {
                // The end notice may have been lost: accept the data if it is demonstrably complete.
                val req = request
                val complete = req != null &&
                        chunks.missingIndices().isEmpty() &&
                        sizeCandidates(req).any { it == chunks.totalBytes }
                if (complete) {
                    LOG.warn("CS500: end notice missing but data is complete, finishing anyway")
                    finishTransfer()
                } else {
                    retryOrFail("timeout while receiving (${chunks.count} chunks, ${chunks.totalBytes} bytes)")
                }
            }
        }
    }

    private fun startAttempt() {
        chunks.clear()
        announcedSize = null
        transferState = TransferState.AWAITING_PREPARE_REPLY
        sendFrame(CHAR_FDA1, CoospoCS500Protocol.buildPrepare(nextSid()), "CS500 prepare")
        armWatchdog(PREPARE_TIMEOUT_MS)
    }

    private fun sendFileRequest() {
        val req = request ?: return
        val frame = try {
            CoospoCS500Protocol.buildFileRequest(req.filename, nextSid())
        } catch (e: IllegalArgumentException) {
            failCurrentRequest("cannot encode request for '${req.filename}': ${e.message}")
            return
        }
        transferState = TransferState.AWAITING_ANNOUNCEMENT
        sendFrame(CHAR_FDA1, frame, "CS500 request file ${req.filename}")
        armWatchdog(ANNOUNCE_TIMEOUT_MS)
    }

    private fun sendConfirm() {
        sendFrame(CHAR_FDA2, CoospoCS500Protocol.buildTransferConfirm(nextSid()), "CS500 transfer confirm")
    }

    private fun retryOrFail(reason: String) {
        val req = request
        if (req == null) {
            resetTransferState()
            return
        }
        if (req.attempt < MAX_ATTEMPTS) {
            req.attempt++
            LOG.warn("CS500: {} - retrying (attempt {}/{})", reason, req.attempt, MAX_ATTEMPTS)
            cancelTimers()
            startAttempt()
        } else {
            LOG.error("CS500: {} - giving up", reason)
            failCurrentRequest(reason)
        }
    }

    /**
     * Resets the state machine FIRST, then reports the failure: the callback is allowed to
     * request the next file immediately (requestFile() rejects calls while the state is not IDLE).
     */
    private fun failCurrentRequest(reason: String) {
        val req = request
        resetTransferState()
        req?.onFailed(req.filename, reason)
    }

    private fun resetTransferState() {
        cancelTimers()
        transferState = TransferState.IDLE
        request = null
        chunks.clear()
        announcedSize = null
    }

    private fun armWatchdog(ms: Long) {
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, ms)
    }

    private fun cancelTimers() {
        handler.removeCallbacks(watchdog)
    }

    // =======================================================================================
    // Public API used by the fetch operation
    // =======================================================================================

    /**
     * Starts downloading [filename] from the device's virtual file system.
     *
     * @param expectedSize size in bytes if known (filelist.txt lists it) - used to verify the download
     * @param onProgress   optional: number of bytes of THIS file received so far, reported at most twice a
     *                     second, and 0 when a (re)try begins
     * @param onFailed     called once if the download finally fails (after automatic retries)
     * @param callback     called with the verified file content
     * @return false if another transfer is still running ([onFailed] is called as well)
     */
    @Synchronized
    fun requestFile(
        filename: String,
        expectedSize: Long? = null,
        onProgress: ((bytesReceived: Long) -> Unit)? = null,
        onFailed: (filename: String, reason: String) -> Unit = { name, reason ->
            LOG.warn("CS500: download of '{}' failed: {}", name, reason)
        },
        callback: FileDownloadCallback
    ): Boolean {
        if (transferState != TransferState.IDLE) {
            LOG.warn("CS500: requestFile('{}') rejected, transfer already in progress", filename)
            onFailed(filename, "another transfer is in progress")
            return false
        }
        request = DownloadRequest(filename, expectedSize, onProgress, onFailed, callback)
        startAttempt()
        return true
    }

    override fun onFetchRecordedData(dataTypes: Int) {
        // The operation marks the device busy while it runs (setBusyTask) and clears it again in
        // operationFinished(). That is Gadgetbridge's own "something is running" flag.
        if (device.isBusy) {
            LOG.info("CS500: device is busy, ignoring fetch request")
            return
        }
        CoospoCS500FetchActivitiesOperation(this).perform()
    }

    @Throws(java.io.IOException::class)
    fun getWritableExportDirectory(): java.io.File {
        return device.deviceCoordinator.getWritableExportDirectory(device, true)
    }

    // =======================================================================================
    // Low level helpers
    // =======================================================================================

    /** Sequence number (0..15, then wraps) for the next request we send. */
    private var sidCounter = 0

    private fun nextSid(): Int {
        val sid = sidCounter
        sidCounter = (sidCounter + 1) and 0x0F
        return sid
    }

    private fun sendAck(channel: UUID, ackRole: Int, sid: Int) {
        sendFrame(channel, CoospoCS500Protocol.buildAck(ackRole, sid), "CS500 ack")
    }

    private fun sendFrame(channel: UUID, frame: ByteArray, taskName: String) {
        createTransactionBuilder(taskName)
            .apply { write(getCharacteristic(channel), *frame) }
            .queue()
    }

    companion object {
        private val LOG: Logger = LoggerFactory.getLogger(CoospoCS500DeviceSupport::class.java)

        // --- fda0 service, verified via nRF Connect + Wireshark ---
        private val SERVICE_FDA0: UUID = UUID.fromString("0000fda0-0000-1000-8000-00805f9b34fb")
        private val CHAR_FDA1: UUID = UUID.fromString("0000fda1-0000-1000-8000-00805f9b34fb")
        private val CHAR_FDA2: UUID = UUID.fromString("0000fda2-0000-1000-8000-00805f9b34fb")
        private val CHAR_FDA3: UUID = UUID.fromString("0000fda3-0000-1000-8000-00805f9b34fb")
        private val CHAR_FDA4: UUID = UUID.fromString("0000fda4-0000-1000-8000-00805f9b34fb")

        private const val PREPARE_TIMEOUT_MS = 5_000L
        private const val ANNOUNCE_TIMEOUT_MS = 8_000L
        private const val CHUNK_IDLE_TIMEOUT_MS = 8_000L
        private const val MAX_ATTEMPTS = 3
        private const val PROGRESS_REPORT_INTERVAL_MS = 500L
    }
}
