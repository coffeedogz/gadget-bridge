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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto

/**
 * Receiving side of the watch's file-transfer service (3), carried in normal frames on the data channel:
 * - `3.4` watch offers a file: `{1 task, 4 uri, 5 file path, 6 size, 7 MD5, 8 service id, 9 options, 10 buffer size}`;
 *   the phone accepts with `3.132` `{1 task, 2 state 0, 9 options, 10 buffer size}`.
 * - `3.2` chunk: `{1 task, 4 index (from 0), 5 content, 6 end point}`; the phone answers each with `3.130`
 *   `{1 task, 2 state, 4 index, 6 bytes received}`.
 * - `3.3` done: `{1 task}`; the phone answers `3.131` `{1 task, 2 state}` after checking the MD5.
 * - `3.5` cancel.
 * Replies are the request command + 0x80. States: 0 ok, 501 write error, 510 wrong chunk index, 509 cancelled.
 *
 * Sending (phone -> watch, e.g. a watch face) is the mirror image: the phone offers
 * with `3.4` (uri, name, size, MD5, service id), the watch answers `3.132` with its buffer size; the phone then sends
 * one chunk at a time, `3.2 {1 task, 4 index, 5 content}`, each answered by `3.130`, and after the last one
 * `3.3 {1 task, 2 state 0}`, answered by `3.131`.
 */
class OnePlusFileTransfer(private val send: (Int, ByteArray) -> Unit, private val onFile: (String, ByteArray?) -> Unit) {
    private class Task(val id: Long, val path: String, val size: Int, val md5: ByteArray?) {
        val data = java.io.ByteArrayOutputStream()
        var lastIndex = -1L
    }

    private val tasks = HashMap<Long, Task>()

    interface UploadListener {
        fun onProgress(sent: Int, total: Int)

        /** Called once; state 0 means the watch accepted the whole file. */
        fun onDone(state: Long)
    }

    private class Upload(val id: Long, val data: ByteArray, val listener: UploadListener) {
        var chunkSize = BUFFER_SIZE
        var index = 0L
        var sent = 0
        var completing = false
        var last: ByteArray? = null
        var lastCommand = 0
    }

    private var upload: Upload? = null
    private var nextUploadId = (System.currentTimeMillis() and 0xFFFFL) shl 8

    val isUploading get() = upload != null

    /** Offers a file to the watch; returns false if another upload is running. */
    fun upload(data: ByteArray, uri: String, name: String, serviceId: Int, listener: UploadListener): Boolean {
        if (upload != null) return false
        val u = Upload(++nextUploadId, data, listener)
        upload = u
        val md5 = java.security.MessageDigest.getInstance("MD5").digest(data)
        LOG.info("Upload: offering {} bytes as {} ({})", data.size, name, uri)
        send(CMD_SEND, Proto.encode(1 to u.id, 4 to uri, 5 to name, 6 to data.size.toLong(), 7 to md5,
            8 to serviceId.toLong(), 9 to SUPPORT_OPTIONS, 10 to BUFFER_SIZE.toLong()))
        return true
    }

    /** Sends the last chunk (or the complete message) again, when the watch did not answer; false if nothing to resend. */
    fun resendLast(): Boolean {
        val u = upload ?: return false
        val last = u.last ?: return false
        LOG.info("Upload: no answer, resending {} (chunk {})", u.lastCommand, u.index)
        send(u.lastCommand, last)
        return true
    }

    /** Stops the running upload without telling the watch (connection lost, timeout). */
    fun abortUpload(state: Long) {
        val u = upload ?: return
        upload = null
        u.listener.onDone(state)
    }

    private fun sendNextChunk(u: Upload) {
        if (u.sent >= u.data.size) {
            u.completing = true
            LOG.info("Upload: all {} bytes sent, completing", u.data.size)
            u.last = Proto.encode(1 to u.id) // state 0 left out
            u.lastCommand = CMD_COMPLETE
            send(CMD_COMPLETE, u.last!!)
            return
        }
        val end = minOf(u.sent + u.chunkSize, u.data.size)
        val content = u.data.copyOfRange(u.sent, end)
        // chunk {1 task, 4 index (0 left out), 5 content, 6 end point = bytes sent including this chunk}
        val fields = ArrayList<Pair<Int, Any>>()
        fields.add(1 to u.id)
        if (u.index != 0L) fields.add(4 to u.index)
        fields.add(5 to content)
        fields.add(6 to end.toLong())
        LOG.info("Upload: chunk {} bytes {}..{} of {}", u.index, u.sent, end, u.data.size)
        u.last = Proto.encode(*fields.toTypedArray())
        u.lastCommand = CMD_CHUNK
        send(CMD_CHUNK, u.last!!)
    }

    /** Replies (command + 0x80) to an upload; returns false if the message is not about the running upload. */
    private fun handleUploadReply(command: Int, id: Long, f: List<Pair<Int, Any>>): Boolean {
        val u = upload?.takeIf { it.id == id } ?: return false
        val state = Proto.long(f, 2) ?: 0L
        if (state != 0L) {
            abortUpload(state)
            return true
        }
        when (command) {
            CMD_SEND or RESPONSE -> {
                // with options bit 2 on both sides the watch's buffer size is used,
                // bigger or smaller (5120 on the W301GB); the watch waits for full buffers
                val buffer = (Proto.long(f, 10) ?: 0L).toInt()
                if (buffer in 1..MAX_UPLOAD_CHUNK) u.chunkSize = buffer
                sendNextChunk(u)
            }
            CMD_CHUNK or RESPONSE -> {
                val index = Proto.long(f, 4) ?: 0L
                if (index != u.index) {
                    // a reply for the previous chunk is ignored; the chunk is resent on timeout
                    LOG.info("Upload: reply for chunk {} while waiting for {}", index, u.index)
                    return true
                }
                u.sent = minOf(u.sent + u.chunkSize, u.data.size)
                u.index++
                u.listener.onProgress(u.sent, u.data.size)
                sendNextChunk(u)
            }
            CMD_COMPLETE or RESPONSE -> {
                upload = null
                u.listener.onDone(0L)
            }
            CMD_CANCEL or RESPONSE -> abortUpload(STATE_CANCELLED)
        }
        return true
    }

    fun handle(command: Int, body: ByteArray) {
        val f = Proto.decode(body)
        val id = Proto.long(f, 1) ?: 0L
        if (command and RESPONSE != 0) {
            handleUploadReply(command, id, f)
            return
        }
        if (command == CMD_CANCEL && upload?.id == id) {
            send(CMD_CANCEL or RESPONSE, Proto.encode(1 to id, 2 to STATE_CANCELLED))
            abortUpload(STATE_CANCELLED)
            return
        }
        when (command) {
            CMD_SEND -> {
                val path = Proto.string(f, 5) ?: ""
                val size = (Proto.long(f, 6) ?: 0L).toInt()
                tasks[id] = Task(id, path, size, Proto.bytes(f, 7))
                val buffer = minOf(Proto.long(f, 10) ?: BUFFER_SIZE.toLong(), BUFFER_SIZE.toLong())
                send(CMD_SEND or RESPONSE, Proto.encode(1 to id, 2 to 0L, 9 to SUPPORT_OPTIONS, 10 to buffer))
            }
            CMD_CHUNK -> {
                val task = tasks[id] ?: return
                val index = Proto.long(f, 4) ?: 0L
                val content = Proto.bytes(f, 5) ?: ByteArray(0)
                val state = if (index == task.lastIndex) {
                    0L // repeated chunk: acknowledge again
                } else if (index != task.lastIndex + 1) {
                    STATE_BAD_INDEX
                } else {
                    task.data.write(content)
                    task.lastIndex = index
                    0L
                }
                send(CMD_CHUNK or RESPONSE, Proto.encode(1 to id, 2 to state, 4 to index, 6 to task.data.size().toLong()))
            }
            CMD_COMPLETE -> {
                val task = tasks.remove(id) ?: return
                val bytes = task.data.toByteArray()
                val ok = bytes.size == task.size && (task.md5 == null || task.md5.isEmpty() ||
                    java.security.MessageDigest.getInstance("MD5").digest(bytes).contentEquals(task.md5))
                send(CMD_COMPLETE or RESPONSE, Proto.encode(1 to id, 2 to if (ok) 0L else STATE_WRITE_ERROR))
                onFile(task.path, if (ok) bytes else null)
            }
            CMD_CANCEL -> {
                val task = tasks.remove(id)
                send(CMD_CANCEL or RESPONSE, Proto.encode(1 to id, 2 to STATE_CANCELLED))
                if (task != null) onFile(task.path, null)
            }
        }
    }

    fun reset() {
        tasks.clear()
        abortUpload(STATE_DISCONNECTED)
    }

    companion object {
        const val SERVICE = 3
        const val CMD_CHUNK = 2
        const val CMD_COMPLETE = 3
        const val CMD_SEND = 4
        const val CMD_CANCEL = 5
        const val RESPONSE = 0x80
        const val BUFFER_SIZE = 2048
        private const val MAX_UPLOAD_CHUNK = 65536
        private val LOG = org.slf4j.LoggerFactory.getLogger(OnePlusFileTransfer::class.java)
        const val SUPPORT_OPTIONS = 3L
        const val STATE_WRITE_ERROR = 501L
        const val STATE_CANCELLED = 509L
        const val STATE_BAD_INDEX = 510L
        /** Local only: the connection dropped or the watch stopped answering. */
        const val STATE_DISCONNECTED = -1L
    }
}
