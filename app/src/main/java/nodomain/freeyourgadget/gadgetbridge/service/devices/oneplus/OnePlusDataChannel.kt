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

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The watch's second RFCOMM link (SDP "SPP SERVER3"). It is opened one second after the command link and carries the
 * file-transfer messages (service 3); the watch only offers files once it is open. Frames are the same as on the command link.
 */
@SuppressLint("MissingPermission")
class OnePlusDataChannel(
    private val address: String,
    private val onConnected: () -> Unit,
    private val onData: (ByteArray) -> Unit,
) {
    private val writer = Executors.newSingleThreadExecutor()

    @Volatile
    private var socket: BluetoothSocket? = null

    @Volatile
    private var closed = false

    val isConnected: Boolean
        get() = socket?.isConnected == true

    fun connect() {
        Thread({
            try {
                Thread.sleep(CONNECT_DELAY_MS)
                if (closed) return@Thread
                val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(address)
                val s = device.createRfcommSocketToServiceRecord(DATA_UUID)
                socket = s
                s.connect()
                if (closed) {
                    s.close()
                    return@Thread
                }
                LOG.info("Data channel connected")
                onConnected()
                val input = s.inputStream
                val buf = ByteArray(BUFFER_SIZE)
                while (!closed) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) onData(buf.copyOf(n))
                }
            } catch (e: IOException) {
                if (!closed) LOG.warn("Data channel failed: {}", e.message)
            } catch (e: InterruptedException) {
                return@Thread
            } finally {
                LOG.info("Data channel closed")
                try {
                    socket?.close()
                } catch (_: IOException) {
                }
                socket = null
            }
        }, "OnePlusDataChannel").start()
    }

    /** False when the link is not open; the caller can fall back to the command link. */
    fun write(data: ByteArray): Boolean {
        val s = socket ?: return false
        if (!s.isConnected) return false
        writer.execute {
            try {
                s.outputStream.write(data)
                s.outputStream.flush()
            } catch (e: IOException) {
                LOG.warn("Data channel write failed: {}", e.message)
            }
        }
        return true
    }

    fun close() {
        closed = true
        try {
            socket?.close()
        } catch (_: IOException) {
        }
        writer.shutdown()
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(OnePlusDataChannel::class.java)

        /** SDP service "SPP SERVER3". */
        val DATA_UUID: UUID = UUID.fromString("db764ac8-4b08-7f25-aafe-59d03c27bae4")
        private const val CONNECT_DELAY_MS = 1000L
        private const val BUFFER_SIZE = 8192
    }
}
