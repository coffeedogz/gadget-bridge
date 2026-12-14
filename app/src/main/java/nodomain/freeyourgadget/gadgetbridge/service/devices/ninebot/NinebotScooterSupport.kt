/*  Copyright (C) 2026 fds2610, Yeia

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.ninebot

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdateDeviceInfo
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import org.slf4j.LoggerFactory
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.UUID

/**
 * Support for Ninebot / Segway KickScooters speaking the classic Ninebot protocol over the Nordic
 * UART service (see [NinebotProtocol]) with encrypted frames (see [NinebotCrypto]). The board
 * addresses and registers of the family are described by [model].
 *
 * A connection starts with INIT, which gives the key material of the BLE module and the serial
 * number. The scooter then has to know the app key (16 random bytes chosen and stored by
 * Gadgetbridge): a new key is announced with PING and has to be confirmed by pressing the power
 * button on the scooter, a known key only needs PAIR. Afterwards, registers are read and written
 * with READ / WRITE.
 *
 * The scooter keeps just one app key, so using the original app in between makes a new pairing
 * necessary.
 *
 * The MAX G3 only accepts setting writes at standstill (checked by reading its speed register) and
 * is switched on and off with vehicle action commands of the BLE module that carry the `ident`
 * authorization token of the official app instead of register writes.
 */
class NinebotScooterSupport(private val model: NinebotModel) : AbstractBTLESingleDeviceSupport(LOG) {
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val crypto = NinebotCrypto()
    private val reassembler = NinebotProtocol.Reassembler()

    /** Board of the BLE module, taken from the source of the INIT answer. */
    private var bleBoard = model.bleBoard

    /**
     * Where the frames go: the Nordic UART service (Gen2) or, as a fallback for scooters whose firmware
     * only answers there, the Ninebot GATT service (Gen3). The custom service also exposes two more
     * write channels (RCTP `…0003` and factory test `…0005`), and the G3 configuration lists a command
     * based handshake entry (`ble` cmd 0x6F `getInfo`) — the first combination without an answer during
     * pairing is switched for the next attempt.
     */
    private class Transport(
        val tx: UUID,
        val sync: Int,
        val gen2: Boolean,
        val cmd: Int = NinebotProtocol.CMD_INIT,
        val index: Int = 0,
    )

    private val transports = if (model.gen3Fallback) {
        listOf(
            Transport(UUID_CHARACTERISTIC_TX, NinebotProtocol.SYNC_GEN2, true),
            Transport(UUID_CHARACTERISTIC_TX_GEN3, NinebotProtocol.SYNC_GEN3, false),
            Transport(UUID_CHARACTERISTIC_TX_GEN3_RCTP, NinebotProtocol.SYNC_GEN2, true),
            Transport(UUID_CHARACTERISTIC_TX_GEN3_RCTP, NinebotProtocol.SYNC_GEN3, false),
            Transport(UUID_CHARACTERISTIC_TX_GEN3_TEST, NinebotProtocol.SYNC_GEN2, true),
            Transport(UUID_CHARACTERISTIC_TX, NinebotProtocol.SYNC_GEN2, true, CMD_GET_INFO, 1),
            Transport(UUID_CHARACTERISTIC_TX_GEN3, NinebotProtocol.SYNC_GEN3, false, CMD_GET_INFO, 1),
        )
    } else {
        listOf(Transport(UUID_CHARACTERISTIC_TX, NinebotProtocol.SYNC_GEN2, true))
    }
    private var transport = transports.first()

    /** Enough attempts to try every handshake combination once. */
    private val maxAttempts = maxOf(6, transports.size)

    /** Set when the current PAIR attempt runs with a stored key, so a failure falls back to a fresh pairing. */
    private var usingStoredKey = false

    private var step = Step.IDLE
    private var serial = ByteArray(0)
    private var appKey: ByteArray? = null
    private var pingPayload = ByteArray(0)
    private var attempts = 0

    /** Set while the scooter waits for the power-button confirmation of the announced key. */
    private var waitingForButton = false
    private var buttonAcks = 0

    // While the scooter is locked or off, only the BLE module answers
    private var unlocked = true
    private var autoUnlockDone = false

    /** Whether the controller currently answers; the MAX G3 keeps it unreachable while it is off. */
    private var ctrlAlive = true

    // The scooter may ignore the first unlock right after the connection, try again while it still reports locked
    private var powerOnRetries = 0

    // Requests are sent one at a time, each waits for its answer (or a timeout)
    private val queue = ArrayDeque<ByteArray>()
    private var requestPending = false
    private var lastSentDst = 0

    /** Write that waits for the standstill check of the speed register (MAX G3), or null. */
    private var gatedAction: (() -> Unit)? = null

    /** Set while the range display register is read in order to modify it (MAX G3). */
    private var rangeDisplayWritePending = false

    private val requestTimeout = Runnable {
        synchronized(lock) {
            LOG.warn("No answer to request, continuing")
            if (lastSentDst == model.ctrlBoard) {
                // The controller is off or locked: stop the status reads and only probe it
                ctrlAlive = false
            }
            requestPending = false
            sendNext()
        }
    }
    private val pairTimeout = Runnable { onPairTimeout() }

    // The MAX G3 reports the power-button confirmation only in answer to a PING (see
    // NinebotModel.pollPowerConfirmation), so the announced key is polled during the wait
    private val pingPoll = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (step == Step.PING && waitingForButton) {
                    sendPing()
                    handler.postDelayed(this, PING_POLL_MS)
                }
            }
        }
    }

    // Keeps trying to reach the scooter while the search is switched on, independent of the connection state
    private val search = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (!searchEnabled()) return
                val state = getDevice().state
                if (state == GBDevice.State.NOT_CONNECTED || state == GBDevice.State.WAITING_FOR_RECONNECT || state == GBDevice.State.WAITING_FOR_SCAN) {
                    LOG.debug("Searching for the scooter")
                    GBApplication.deviceService(getDevice()).connect()
                }
            }
            handler.postDelayed(this, SEARCH_INTERVAL_MS)
        }
    }
    // The lock state and the riding mode can be changed at the scooter, so look at them more often
    private val fastPoll = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (step != Step.READY) return@run
                val lock = model.lock
                if (lock != null) {
                    enqueue(NinebotProtocol.read(bleBoard, lock.regLockState, 2))
                    if (unlocked) enqueue(NinebotProtocol.read(model.ctrlBoard, model.regMode, 2))
                }
            }
            handler.postDelayed(this, FAST_POLL_INTERVAL_MS)
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            synchronized(lock) {
                if (step != Step.READY) return
                requestStatus()
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    init {
        addSupportedService(UUID_SERVICE_UART)
        addSupportedService(UUID_SERVICE_NINEBOT)
        addSupportedService(UUID_SERVICE_GAP)
    }

    override fun useAutoConnect(): Boolean = true

    override fun initializeDevice(builder: TransactionBuilder): TransactionBuilder {
        synchronized(lock) {
            stopTimers()
            queue.clear()
            requestPending = false
            reassembler.reset()
            serial = ByteArray(0)
            appKey = null
            attempts = 0
            autoUnlockDone = false
            powerOnRetries = 0
            ctrlAlive = true
            gatedAction = null
            rangeDisplayWritePending = false
            bleBoard = model.handshakeBoard
            transport = transports.first()
            usingStoredKey = false
            waitingForButton = false
            crypto.setName(getDevice().name.toByteArray())
            crypto.configure(transport.gen2)
            crypto.reset()
            step = Step.INIT

            builder.setDeviceState(GBDevice.State.INITIALIZING)
            // The handshake answer of the MAX G3 is larger than the default MTU of 23 and its
            // firmware does not fragment notifications, so it stays silent without a negotiated
            // MTU. The Segway app and Chrome (verified with g3-connect) negotiate about 512.
            builder.requestMtu(512)
            builder.notify(UUID_CHARACTERISTIC_RX, true)
            builder.notify(UUID_CHARACTERISTIC_RX_GEN3, true)
            builder.notify(UUID_CHARACTERISTIC_RX_GEN3_TEST, true)
            val gapName = getCharacteristic(UUID_CHARACTERISTIC_GAP_NAME)
            if (gapName != null) {
                // The Bluetooth name of the scooter is key material of the handshake, so the name of the
                // database must not be trusted: it may be stale, renamed or truncated. Read what the
                // scooter itself advertises and send the handshake once it arrived.
                builder.read(gapName)
            } else {
                sendInit(builder)
            }
            handler.postDelayed(pairTimeout, PAIR_TIMEOUT_MS)
        }
        return builder
    }

    override fun setContext(gbDevice: GBDevice, btAdapter: BluetoothAdapter?, context: Context) {
        super.setContext(gbDevice, btAdapter, context)
        restartSearch()
    }

    override fun dispose() {
        synchronized(lock) {
            handler.removeCallbacks(search)
            stopTimers()
            step = Step.IDLE
        }
        super.dispose()
    }

    /**
     * The write characteristic of the current transport, with the write type to use. The MAX G3
     * only processes handshake writes without ATT response (verified by g3-connect, which pairs
     * with `writeValueWithoutResponse` while writes with response are silently dropped).
     */
    private fun writeCharacteristic(): BluetoothGattCharacteristic? {
        val characteristic = getCharacteristic(transport.tx) ?: return null
        val properties = characteristic.properties
        if (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 &&
            (model.preferWriteWithoutResponse || properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0)
        ) {
            LOG.info("Writing to {} without response", transport.tx)
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return characteristic
    }

    /**
     * A write without ATT response, which never gets an acknowledgment callback, so the transaction
     * queue must not wait for one. Needs a characteristic with the write type already set to
     * [BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE].
     */
    private class WriteNoResponseAction(characteristic: BluetoothGattCharacteristic, data: ByteArray) :
        WriteAction(characteristic, data) {
        override fun expectsResult(): Boolean = false
    }

    /** Adds the chunks of an encrypted frame to [builder], matching the write type of [tx]. */
    private fun writeChunks(builder: TransactionBuilder, tx: BluetoothGattCharacteristic, frame: ByteArray) {
        for (chunk in chunks(crypto.encrypt(frame))) {
            if (tx.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                builder.add(WriteNoResponseAction(tx, chunk))
            } else {
                builder.write(tx, *chunk)
            }
        }
    }

    /** Writes the encrypted handshake frame into an open [builder]. */
    private fun sendInit(builder: TransactionBuilder) {
        val frame = initFrame()
        LOG.info(
            "Sending handshake (cmd 0x%02x) to board 0x%02x on %s (Gen%d), name \"%s\"".format(
                transport.cmd, model.handshakeBoard, transport.tx, if (transport.gen2) 2 else 3, getDevice().name
            )
        )
        val tx = writeCharacteristic() ?: return
        writeChunks(builder, tx, frame)
    }

    override fun onCharacteristicRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ): Boolean {
        if (characteristic.uuid == UUID_CHARACTERISTIC_GAP_NAME && step == Step.INIT && attempts == 0) {
            synchronized(lock) {
                // The read of the device name completes the first transaction, the INIT goes out in
                // its own one so that it follows the notifications for sure
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val end = value.indexOfFirst { it == 0.toByte() }.takeIf { it >= 0 } ?: value.size
                    val name = value.copyOfRange(0, end).toString(Charsets.UTF_8).trim()
                    if (name.isNotEmpty() && name != getDevice().name) {
                        LOG.info("Using the name from the scooter for the handshake: \"{}\" (database has \"{}\")", name, getDevice().name)
                        crypto.setName(name.toByteArray())
                        crypto.configure(transport.gen2)
                        crypto.reset()
                    } else if (name.isNotEmpty()) {
                        LOG.info("Handshake name \"{}\" matches the database", name)
                    }
                } else {
                    LOG.warn("Could not read the device name (status {}), continuing with \"{}\"", status, getDevice().name)
                }
                sendUnqueued(initFrame())
            }
            return true
        }
        return super.onCharacteristicRead(gatt, characteristic, value, status)
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        if (characteristic.uuid == UUID_CHARACTERISTIC_RX ||
            characteristic.uuid == UUID_CHARACTERISTIC_RX_GEN3 ||
            characteristic.uuid == UUID_CHARACTERISTIC_RX_GEN3_TEST
        ) {
            synchronized(lock) {
                // Raw dump while pairing: shows whether the scooter answers at all and with what
                if (step != Step.READY) {
                    LOG.info("GATT data on {} ({} bytes): {}", characteristic.uuid, value.size, GB.hexdump(value))
                }
                for (frame in reassembler.feed(value)) {
                    val decrypted = crypto.decrypt(frame)
                    if (decrypted == null || !decrypted.authentic) {
                        LOG.warn("Dropping frame that fails the check: {}", GB.hexdump(frame))
                        continue
                    }
                    val message = NinebotProtocol.parse(decrypted.frame)
                    if (message == null) {
                        LOG.warn("Cannot parse frame: {}", GB.hexdump(decrypted.frame))
                        continue
                    }
                    LOG.debug("Received {}", message)
                    handleMessage(message)
                }
            }
            return true
        }
        return super.onCharacteristicChanged(gatt, characteristic, value)
    }

    // =======================================================================
    // Connection setup
    // =======================================================================

    private fun handleMessage(message: NinebotProtocol.Message) {
        when (message.cmd) {
            NinebotProtocol.CMD_INIT -> onInit(message)
            NinebotProtocol.CMD_PING -> onPing(message)
            NinebotProtocol.CMD_PAIR -> onPair(message)
            NinebotProtocol.CMD_READ_ACK, NinebotProtocol.CMD_WRITE_ACK -> {
                handler.removeCallbacks(requestTimeout)
                requestPending = false
                if (message.cmd == NinebotProtocol.CMD_WRITE_ACK) {
                    LOG.debug("Write acknowledged: {}", message)
                }
                if (message.cmd == NinebotProtocol.CMD_READ_ACK) {
                    if (message.src == model.ctrlBoard) ctrlAlive = true
                    onRegister(message)
                }
                sendNext()
            }

            else -> if (message.src == bleBoard && step == Step.READY) {
                val lock = model.lock ?: return
                // The BLE module reports changes of its registers (e.g. the lock state) by itself
                LOG.debug("Push from BLE module: {}", message)
                enqueue(NinebotProtocol.read(bleBoard, lock.regLockState, 2))
            }
        }
    }

    private fun onInit(message: NinebotProtocol.Message) {
        if (step != Step.INIT || message.data.size < 30) {
            LOG.warn("Unexpected INIT answer in step {}: {}", step, message)
            return
        }
        if (message.src == NinebotProtocol.ID_BLE_F2 || message.src == NinebotProtocol.ID_BLE_MOPED) {
            bleBoard = message.src
        }
        crypto.setBleData(message.data.copyOfRange(0, 16))
        crypto.startSn()
        serial = message.data.copyOfRange(16, 30)

        val stored = storedAppKey()
        if (stored != null) {
            LOG.debug("Pairing with the stored app key")
            appKey = stored
            usingStoredKey = true
            crypto.setAppData(stored)
            step = Step.PAIR
            attempts = 0
            handler.removeCallbacks(pairTimeout)
            handler.postDelayed(pairTimeout, RETRY_TIMEOUT_MS)
            sendUnqueued(build(bleBoard, NinebotProtocol.CMD_PAIR, 0, serial))
        } else {
            LOG.debug("Announcing a new app key")
            announceNewKey()
        }
    }

    /** Generates a new app key and switches to announcing it with PING. */
    private fun announceNewKey() {
        // The original app sends 32 random bytes, of which the first 16 are the app key
        pingPayload = ByteArray(32).also { SecureRandom().nextBytes(it) }
        appKey = pingPayload.copyOf(16)
        attempts = 0
        waitingForButton = false
        step = Step.PING
        handler.removeCallbacks(pairTimeout)
        handler.postDelayed(pairTimeout, RETRY_TIMEOUT_MS)
        sendPing()
    }

    private fun onPing(message: NinebotProtocol.Message) {
        val key = appKey
        if (step != Step.PING || key == null) {
            LOG.warn("Unexpected PING answer in step {}", step)
            return
        }
        if (message.index == 0) {
            if (!waitingForButton) {
                waitingForButton = true
                buttonAcks = 0
                LOG.info("Waiting for the power button to be pressed")
                handler.removeCallbacks(pairTimeout)
                handler.postDelayed(pairTimeout, BUTTON_TIMEOUT_MS)
                if (model.pollPowerConfirmation) {
                    handler.removeCallbacks(pingPoll)
                    handler.postDelayed(pingPoll, PING_POLL_MS)
                }
            }
            // Remind of the press every ten seconds, a single short toast right at the start of
            // the wait is easy to miss while the scooter itself shows nothing
            if (buttonAcks++ % PING_POLLS_PER_TOAST == 0) {
                GB.toast(context, R.string.ninebot_press_power_button, Toast.LENGTH_LONG, GB.INFO)
            }
            return
        }
        waitingForButton = false
        handler.removeCallbacks(pingPoll)
        crypto.setAppData(key)
        step = Step.PAIR
        attempts = 0
        handler.removeCallbacks(pairTimeout)
        handler.postDelayed(pairTimeout, RETRY_TIMEOUT_MS)
        sendUnqueued(build(bleBoard, NinebotProtocol.CMD_PAIR, 0, serial))
    }

    private fun onPair(message: NinebotProtocol.Message) {
        val key = appKey
        if (step != Step.PAIR || key == null || message.index != 1) {
            LOG.warn("Unexpected PAIR answer in step {}: {}", step, message)
            return
        }
        LOG.info("Paired")
        handler.removeCallbacks(pairTimeout)
        handler.removeCallbacks(pingPoll)
        waitingForButton = false
        sharedPrefs().edit().putString(PREF_AUTH_KEY, GB.hexdump(key).replace(" ", "")).apply()
        step = Step.READY

        evaluateGBDeviceEvent(
            GBDeviceEventUpdateDeviceInfo("SERIAL: ", String(serial, Charsets.US_ASCII).trim { it <= ' ' })
        )
        // First, otherwise the reads that the switched off scooter does not answer delay it by several timeouts
        powerOnIfRequested()
        requestInitial()
        getDevice().setUpdateState(GBDevice.State.INITIALIZED, context)
        handler.postDelayed(poll, POLL_INTERVAL_MS)
        handler.postDelayed(fastPoll, FAST_POLL_INTERVAL_MS)
    }

    /** The device card asked for the scooter to be switched on once the connection is up. */
    private fun powerOnIfRequested() {
        val prefs = sharedPrefs()
        val requested = prefs.getLong(PREF_POWER_ON_PENDING, 0)
        if (requested == 0L) return
        prefs.edit().remove(PREF_POWER_ON_PENDING).apply()
        if (System.currentTimeMillis() - requested < POWER_ON_REQUEST_MAX_AGE_MS) {
            LOG.info("Switching on as requested")
            autoUnlockDone = true
            powerOnRetries = POWER_ON_RETRIES
            unlock()
        }
    }

    private fun onPairTimeout() {
        synchronized(lock) {
            if (step == Step.READY || step == Step.IDLE) return
            LOG.warn("Pairing timed out in step {} (attempt {})", step, attempts)
            // Stop asking for the button: the wait is over, a retry starts a new one
            handler.removeCallbacks(pingPoll)
            waitingForButton = false
            if (!getDevice().isConnected) {
                // The scooter was switched off or went out of range: keep the key and leave the reconnect to the queue
                LOG.info("Connection lost while pairing, giving up this attempt")
                queue.clear()
                requestPending = false
                step = Step.IDLE
                return
            }
            if (step == Step.PAIR && usingStoredKey && attempts >= 2) {
                // The scooter does not accept the stored key (wrong import or the original app replaced
                // it): clear it and pair freshly, which needs the power button, in the same connection
                LOG.warn("Stored key rejected, pairing freshly instead")
                sharedPrefs().edit().remove(PREF_AUTH_KEY).apply()
                usingStoredKey = false
                announceNewKey()
                return
            }
            if (attempts < maxAttempts && (step == Step.INIT || step == Step.PING || step == Step.PAIR)) {
                attempts++
                GB.toast(
                    context, context.getString(R.string.ninebot_retrying, attempts, maxAttempts),
                    Toast.LENGTH_SHORT, GB.INFO
                )
                handler.postDelayed(pairTimeout, RETRY_TIMEOUT_MS)
                when (step) {
                    Step.INIT -> {
                        // Try the next combination of write channel, protocol generation and handshake entry
                        val candidates = transports.drop(attempts % transports.size) + transports
                        transport = candidates.firstOrNull { getCharacteristic(it.tx) != null } ?: transports.first()
                        LOG.info(
                            "Handshake attempt {} on {} (Gen{}, cmd 0x{:02x})",
                            attempts, transport.tx, if (transport.gen2) 2 else 3, transport.cmd
                        )
                        crypto.configure(transport.gen2)
                        crypto.reset()
                        reassembler.reset()
                        sendUnqueued(initFrame())
                    }

                    Step.PING -> sendPing()

                    else -> sendUnqueued(build(bleBoard, NinebotProtocol.CMD_PAIR, 0, serial))
                }
                return
            }
            if (step == Step.PAIR) {
                // The scooter did not accept the stored key (the original app replaced it), pair anew next time
                sharedPrefs().edit().remove(PREF_AUTH_KEY).apply()
            }
            step = Step.IDLE
            GB.toast(context, R.string.ninebot_pairing_failed, Toast.LENGTH_LONG, GB.WARN)
            GBApplication.deviceService(getDevice()).disconnect()
        }
    }

    /**
     * The F2 Pro expects the 32 bytes the original app sends (16 key bytes plus padding), the
     * MAX G3 only the 16 byte key itself. Odd attempts of the F2 fall back to 16 bytes like
     * other libraries do.
     */
    private fun sendPing() {
        val payload = if (model.longPing && attempts % 2 == 0) pingPayload else pingPayload.copyOf(16)
        sendUnqueued(build(bleBoard, NinebotProtocol.CMD_PING, 0, payload))
    }

    /** Builds a clear frame for the transport that is currently in use (see [Transport.sync]). */
    private fun build(dst: Int, cmd: Int, index: Int, data: ByteArray = ByteArray(0)): ByteArray =
        NinebotProtocol.build(dst, cmd, index, data, transport.sync)

    /** The handshake frame of the current transport: INIT, or the `getInfo` entry of newer scooters. */
    private fun initFrame(): ByteArray = build(model.handshakeBoard, transport.cmd, transport.index)

    private fun storedAppKey(): ByteArray? {
        val stored = sharedPrefs().getString(PREF_AUTH_KEY, null)?.trim().orEmpty()
        // What Gadgetbridge itself stores after a successful pairing: 16 bytes as hex
        if (stored.length == 32) {
            runCatching { GB.hexStringToByteArray(stored) }.getOrNull()?.let { return it }
        }
        // What the Segway app stores (the "serial_decrypt" entry): 16 bytes as Base64
        return runCatching { java.util.Base64.getMimeDecoder().decode(stored) }.getOrNull()
            ?.takeIf { it.size == 16 }
    }

    private fun sharedPrefs() = GBApplication.getDeviceSpecificSharedPrefs(getDevice().address)

    // =======================================================================
    // Requests
    // =======================================================================

    private fun requestInitial() {
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regFirmware, 2))
        model.lock?.let {
            enqueue(NinebotProtocol.read(bleBoard, it.regCodeProtection, 2))
            enqueue(NinebotProtocol.read(bleBoard, it.regCode, 2))
        }
        model.regKers?.let { enqueue(NinebotProtocol.read(model.ctrlBoard, it, 2)) }
        val battBoard = model.battBoard
        val regChargeLimit = model.regChargeLimit
        if (battBoard != null && regChargeLimit != null) {
            enqueue(NinebotProtocol.read(battBoard, regChargeLimit, 2))
        }
        model.regRangeDisplay?.let { enqueue(NinebotProtocol.read(model.ctrlBoard, it, 2)) }
        requestStatus()
    }

    private fun requestStatus() {
        model.lock?.let { enqueue(NinebotProtocol.read(bleBoard, it.regLockState, 2)) }
        if (model.lock != null && !unlocked) return
        if (!ctrlAlive) {
            // Probe whether the controller woke up in the meantime
            enqueue(NinebotProtocol.read(model.ctrlBoard, model.regBattery, 2))
            return
        }
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regBattery, 2))
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regRange, 2))
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regOdometer, 4))
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regTemperature, 2))
        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regMode, 2))
    }

    /**
     * Runs [action] once the scooter stands still: The MAX G3 rejects setting writes otherwise, so
     * the speed register is read first and the write follows its answer. Families without the
     * restriction run [action] at once.
     */
    private fun requestGated(action: () -> Unit) {
        val speedRegister = model.regSpeed
        if (speedRegister == null || step != Step.READY) {
            action()
            return
        }
        gatedAction = action
        enqueue(NinebotProtocol.read(model.ctrlBoard, speedRegister, 2))
    }

    private fun enqueue(frame: ByteArray) {
        queue.addLast(frame)
        if (!requestPending) {
            sendNext()
        }
    }

    private fun sendNext() {
        if (step != Step.READY) return
        val frame = queue.pollFirst() ?: return
        sendUnqueued(frame)
        if ((frame[5].toInt() and 0xff) == NinebotProtocol.CMD_WRITE_NOREPLY) {
            sendNext()
            return
        }
        requestPending = true
        handler.postDelayed(requestTimeout, REQUEST_TIMEOUT_MS)
    }

    /** Encrypts and sends a frame to the scooter in chunks of 20 bytes. */
    private fun sendUnqueued(frame: ByteArray) {
        // The frame builders do not all know the transport, so the sync byte of the current one is
        // stamped here, before the MAC is computed over the frame
        frame[1] = transport.sync.toByte()
        lastSentDst = frame[4].toInt() and 0xff
        val tx = writeCharacteristic() ?: return
        val builder = createTransactionBuilder("ninebot_send")
        writeChunks(builder, tx, frame)
        builder.queue()
    }

    private fun chunks(frame: ByteArray): List<ByteArray> {
        // Whole frames in one write when the MTU allows it (g3-connect does the same); the
        // scooter firmware might not reassemble fragmented writes either
        val size = maxOf(CHUNK_SIZE, getMTU(0) - 3)
        return frame.toList().chunked(size).map { it.toByteArray() }
    }

    private fun stopTimers() {
        handler.removeCallbacks(requestTimeout)
        handler.removeCallbacks(pairTimeout)
        handler.removeCallbacks(pingPoll)
        handler.removeCallbacks(poll)
        handler.removeCallbacks(fastPoll)
    }

    // =======================================================================
    // Registers
    // =======================================================================

    private fun onRegister(message: NinebotProtocol.Message) {
        val event = GBDeviceEventUpdatePreferences()
        var hasPreferences = true
        when (message.src) {
            model.ctrlBoard -> when (message.index) {
                model.regFirmware -> {
                    val v = message.uint(2)
                    val versionEvent = GBDeviceEventVersionInfo()
                    versionEvent.fwVersion = "%d.%d.%d".format((v shr 8) and 0xf, (v shr 4) and 0xf, v and 0xf)
                    evaluateGBDeviceEvent(versionEvent)
                    hasPreferences = false
                }

                model.regBattery -> {
                    val batteryEvent = GBDeviceEventBatteryInfo()
                    batteryEvent.level = message.uint(2)
                    evaluateGBDeviceEvent(batteryEvent)
                    hasPreferences = false
                }

                model.regRange ->
                    event.withPreference(PREF_RANGE, "%.1f km".format(message.uint(2) / 100.0))

                model.regOdometer ->
                    event.withPreference(PREF_ODOMETER, "%.1f km".format(message.uint(4) / 1000.0))

                model.regTemperature ->
                    event.withPreference(PREF_TEMPERATURE, "%.1f °C".format(message.uint(2) / 10.0))

                model.regMode -> {
                    LOG.debug("Mode register: {}", message.uint(2))
                    val mode = model.modes.find { it.code == message.uint(2) }
                    if (mode == null) hasPreferences = false
                    else event.withPreference(PREF_MODE, mode.prefName)
                }

                model.regSpeed -> {
                    val action = gatedAction
                    gatedAction = null
                    if (action != null) {
                        if (message.uint(2) == 0) {
                            action()
                        } else {
                            LOG.warn("Not writing while the scooter is riding")
                            GB.toast(context, R.string.ninebot_standstill_required, Toast.LENGTH_SHORT, GB.WARN)
                        }
                    }
                    hasPreferences = false
                }

                model.regKers -> {
                    val kers = NinebotKers.fromCode(message.uint(2))
                    if (kers == null) hasPreferences = false
                    else event.withPreference(PREF_KERS, kers.name.lowercase())
                }

                model.regRangeDisplay -> {
                    val enabled = message.uint(2) and model.rangeDisplayBit != 0
                    if (rangeDisplayWritePending) {
                        rangeDisplayWritePending = false
                        val wanted = if (sharedPrefs().getBoolean(PREF_RANGE_DISPLAY, false)) {
                            message.uint(2) or model.rangeDisplayBit
                        } else {
                            message.uint(2) and model.rangeDisplayBit.inv()
                        }
                        if (wanted != message.uint(2)) {
                            enqueue(NinebotProtocol.write(model.ctrlBoard, message.index, wanted))
                            enqueue(NinebotProtocol.read(model.ctrlBoard, message.index, 2))
                        }
                    }
                    event.withPreference(PREF_RANGE_DISPLAY, enabled)
                }

                else -> hasPreferences = false
            }

            bleBoard -> model.lock?.let { lock ->
                when (message.index) {
                    lock.regLockState -> {
                        val wasUnlocked = unlocked
                        unlocked = message.uint(2) == 1
                        if (unlocked && !wasUnlocked) requestStatus()
                        autoUnlockDone = autoUnlockDone || unlocked
                        if (unlocked) {
                            powerOnRetries = 0
                        } else if (powerOnRetries > 0) {
                            powerOnRetries--
                            LOG.info("Still locked after switching on, trying again")
                            handler.postDelayed({ synchronized(lock) { if (step == Step.READY) unlock() } }, POWER_ON_RETRY_DELAY_MS)
                        }
                        event.withPreference(
                            PREF_LOCK_STATE,
                            context.getString(if (unlocked) R.string.ninebot_lock_state_unlocked else R.string.ninebot_lock_state_locked)
                        )
                        // Only once per connection, otherwise switching the scooter off would switch it on again
                        if (!unlocked && !autoUnlockDone && (sharedPrefs().getBoolean(PREF_AUTO_UNLOCK, false) || searchEnabled()) && !switchedOffRecently()) {
                            autoUnlockDone = true
                            LOG.info("Unlocking automatically")
                            // Right after the connection the scooter ignores the first unlock, so try again like on a manual switch on
                            powerOnRetries = POWER_ON_RETRIES
                            unlock()
                        }
                    }

                    lock.regCodeProtection ->
                        event.withPreference(PREF_CODE_PROTECTION, message.uint(2) == 1)

                    lock.regCode ->
                        event.withPreference(PREF_CODE, "%04d".format(message.uint(2)))

                    else -> hasPreferences = false
                }
            } ?: run { hasPreferences = false }

            model.battBoard -> when (message.index) {
                model.regChargeLimit -> {
                    val limit = NinebotChargeLimit.fromPercent(message.uint(2))
                    if (limit == null) hasPreferences = false
                    else event.withPreference(PREF_CHARGE_LIMIT, limit.name.lowercase())
                }

                else -> hasPreferences = false
            }

            else -> hasPreferences = false
        }
        if (hasPreferences) {
            evaluateGBDeviceEvent(event)
        }
    }

    private fun searchEnabled() = sharedPrefs().getBoolean(PREF_SEARCH, false)

    private fun restartSearch() {
        handler.removeCallbacks(search)
        if (searchEnabled()) {
            handler.postDelayed(search, SEARCH_INTERVAL_MS)
        }
    }

    override fun onSendConfiguration(config: String) {
        if (config == PREF_SEARCH) {
            synchronized(lock) { restartSearch() }
            return
        }
        synchronized(lock) {
            if (step != Step.READY) {
                super.onSendConfiguration(config)
                return
            }
            val prefs = Prefs(sharedPrefs())
            when (config) {
                PREF_CODE_PROTECTION ->
                    model.lock?.let {
                        enqueue(
                            NinebotProtocol.write(
                                bleBoard, it.regCodeProtection,
                                if (prefs.getBoolean(config, false)) 1 else 0
                            )
                        )
                    }

                PREF_CODE -> {
                    val code = prefs.getString(config, "").toIntOrNull()
                    if (code != null && code in 0..9999) {
                        model.lock?.let { enqueue(NinebotProtocol.write(bleBoard, it.regCode, code)) }
                    } else {
                        LOG.warn("Ignoring invalid security code")
                    }
                }

                PREF_MODE -> model.modes.find { it.prefName == prefs.getString(config, "") }?.let { mode ->
                    LOG.info("Setting the mode register to {} (register value {})", mode, mode.code)
                    requestGated {
                        enqueue(NinebotProtocol.write(model.ctrlBoard, model.regMode, mode.code, reply = true))
                        enqueue(NinebotProtocol.read(model.ctrlBoard, model.regMode, 2))
                    }
                }

                PREF_KERS -> model.regKers?.let { register ->
                    NinebotKers.entries.find { it.name.lowercase() == prefs.getString(config, "") }?.let {
                        enqueue(NinebotProtocol.write(model.ctrlBoard, register, it.code))
                    }
                }

                PREF_CHARGE_LIMIT -> {
                    val register = model.regChargeLimit
                    val board = model.battBoard
                    if (register != null && board != null) {
                        NinebotChargeLimit.entries.find { it.name.lowercase() == prefs.getString(config, "") }?.let {
                            enqueue(NinebotProtocol.write(board, register, it.percent, reply = true))
                        }
                    }
                }

                PREF_RANGE_DISPLAY -> model.regRangeDisplay?.let { register ->
                    requestGated {
                        rangeDisplayWritePending = true
                        enqueue(NinebotProtocol.read(model.ctrlBoard, register, 2))
                    }
                }

                PREF_UNLOCK, PREF_POWER_ON -> unlock()

                PREF_POWER_OFF -> powerOff()

                else -> super.onSendConfiguration(config)
            }
        }
    }

    override fun onPowerOff() {
        synchronized(lock) {
            if (step == Step.READY) powerOff()
        }
    }

    private fun powerOff() {
        // The scooter drops the connection when switching off, the reconnect must not switch it on again
        autoUnlockDone = true
        sharedPrefs().edit().putLong(PREF_POWER_OFF_AT, System.currentTimeMillis()).apply()
        val register = model.regPowerOff
        if (register != null) {
            enqueue(NinebotProtocol.write(model.ctrlBoard, register, 1))
            return
        }
        val action = model.identActionClose
        if (action != null) {
            identToken()?.let { enqueue(build(bleBoard, NinebotProtocol.CMD_WRITE_NOREPLY, action, it)) }
        }
    }

    private fun switchedOffRecently(): Boolean =
        System.currentTimeMillis() - sharedPrefs().getLong(PREF_POWER_OFF_AT, 0) < POWER_OFF_SUPPRESS_AUTO_UNLOCK_MS

    private fun unlock() {
        model.lock?.let {
            enqueue(NinebotProtocol.write(bleBoard, it.regUnlock, 1))
            enqueue(NinebotProtocol.read(bleBoard, it.regLockState, 2))
            return
        }
        val action = model.identActionOpen
        if (action != null) {
            identToken()?.let { enqueue(build(bleBoard, NinebotProtocol.CMD_WRITE_NOREPLY, action, it)) }
        }
    }

    /** The `ident` authorization token of the official app, needed for the vehicle actions. */
    private fun identToken(): ByteArray? {
        val hex = sharedPrefs().getString(PREF_IDENT, null)?.filterNot { it.isWhitespace() }
        if (hex == null || hex.length != 32 || hex.any { it.lowercaseChar() !in '0'..'9' && it.lowercaseChar() !in 'a'..'f' }) {
            LOG.warn("Missing or invalid ident token")
            GB.toast(context, R.string.ninebot_ident_missing, Toast.LENGTH_LONG, GB.WARN)
            return null
        }
        return GB.hexStringToByteArray(hex)
    }

    private enum class Step { IDLE, INIT, PING, PAIR, READY }

    companion object {
        private val LOG = LoggerFactory.getLogger(NinebotScooterSupport::class.java)

        val UUID_SERVICE_UART: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val UUID_CHARACTERISTIC_TX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val UUID_CHARACTERISTIC_RX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")

        /** Ninebot GATT service of the Gen3 scooters ("hospitality"). */
        val UUID_SERVICE_NINEBOT: UUID = UUID.fromString("6e400001-0000-0000-006e-696e65626f74")
        val UUID_CHARACTERISTIC_TX_GEN3: UUID = UUID.fromString("6e400002-0000-0000-006e-696e65626f74")
        val UUID_CHARACTERISTIC_RX_GEN3: UUID = UUID.fromString("6e400004-0000-0000-006e-696e65626f74")

        /** Secondary (RCTP) and factory test channels of the Ninebot GATT service. */
        val UUID_CHARACTERISTIC_TX_GEN3_RCTP: UUID = UUID.fromString("6e400003-0000-0000-006e-696e65626f74")
        val UUID_CHARACTERISTIC_TX_GEN3_TEST: UUID = UUID.fromString("6e400005-0000-0000-006e-696e65626f74")
        val UUID_CHARACTERISTIC_RX_GEN3_TEST: UUID = UUID.fromString("6e400006-0000-0000-006e-696e65626f74")

        /** Command based handshake entry of the BLE module of newer scooters (`ble` cmd 0x6F, index 1). */
        private const val CMD_GET_INFO = 0x6F

        /** Generic Access service, where the scooter keeps the name it advertises. */
        val UUID_SERVICE_GAP: UUID = UUID.fromString("00001800-0000-1000-8000-00805f9b34fb")
        val UUID_CHARACTERISTIC_GAP_NAME: UUID = UUID.fromString("00002a00-0000-1000-8000-00805f9b34fb")

        private const val CHUNK_SIZE = 20
        private const val REQUEST_TIMEOUT_MS = 3000L
        private const val PAIR_TIMEOUT_MS = 10_000L
        private const val RETRY_TIMEOUT_MS = 5000L
        private const val BUTTON_TIMEOUT_MS = 60_000L
        private const val PING_POLL_MS = 2000L
        private const val PING_POLLS_PER_TOAST = 5
        private const val POLL_INTERVAL_MS = 30_000L
        private const val FAST_POLL_INTERVAL_MS = 5000L
        private const val SEARCH_INTERVAL_MS = 3000L

        const val PREF_AUTH_KEY = DeviceSettingsPreferenceConst.PREF_AUTH_KEY
        const val PREF_POWER_ON_PENDING = "ninebot_power_on_pending"
        private const val POWER_ON_REQUEST_MAX_AGE_MS = 120_000L
        private const val POWER_ON_RETRIES = 4
        private const val POWER_ON_RETRY_DELAY_MS = 3000L
        private const val PREF_POWER_OFF_AT = "ninebot_power_off_at"
        private const val POWER_OFF_SUPPRESS_AUTO_UNLOCK_MS = 300_000L

        const val PREF_CODE_PROTECTION = DeviceSettingsPreferenceConst.PREF_PASSWORD_ENABLED
        const val PREF_CODE = DeviceSettingsPreferenceConst.PREF_PASSWORD
        const val PREF_UNLOCK = DeviceSettingsPreferenceConst.PREF_NINEBOT_UNLOCK
        const val PREF_AUTO_UNLOCK = DeviceSettingsPreferenceConst.PREF_NINEBOT_AUTO_UNLOCK
        const val PREF_LOCK_STATE = DeviceSettingsPreferenceConst.PREF_NINEBOT_LOCK_STATE
        const val PREF_KERS = DeviceSettingsPreferenceConst.PREF_NINEBOT_KERS
        const val PREF_CHARGE_LIMIT = DeviceSettingsPreferenceConst.PREF_NINEBOT_CHARGE_LIMIT
        const val PREF_POWER_ON = DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_ON
        const val PREF_POWER_OFF = DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_OFF
        const val PREF_RANGE = DeviceSettingsPreferenceConst.PREF_NINEBOT_RANGE
        const val PREF_ODOMETER = DeviceSettingsPreferenceConst.PREF_NINEBOT_ODOMETER
        const val PREF_TEMPERATURE = DeviceSettingsPreferenceConst.PREF_NINEBOT_TEMPERATURE
        const val PREF_MODE = DeviceSettingsPreferenceConst.PREF_NINEBOT_MODE
        const val PREF_SEARCH = DeviceSettingsPreferenceConst.PREF_NINEBOT_SEARCH
        const val PREF_RANGE_DISPLAY = DeviceSettingsPreferenceConst.PREF_NINEBOT_RANGE_DISPLAY
        const val PREF_IDENT = DeviceSettingsPreferenceConst.PREF_NINEBOT_IDENT
    }
}
