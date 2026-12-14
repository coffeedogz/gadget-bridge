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

/**
 * Board addresses and registers of the supported Ninebot / Segway kick scooter families. They all
 * speak the same BLE-UART protocol ([NinebotProtocol]) with the same handshake and the same frame
 * encryption ([NinebotCrypto]), but the boards moved and the registers were renumbered between the
 * families.
 *
 * F2 Pro: checked against hardware. MAX G3: registers from the scooter's device configuration
 * (published by the Segway app reverse engineering at https://codeberg.org/NootNooot/segway-ninebot-ble),
 * board addresses and settings registers verified against hardware by g3-connect
 * (https://github.com/sfw9/g3-connect).
 */
sealed interface NinebotModel {
    /** Board the handshake (INIT / PING / PAIR) is sent to. The answer tells the real [bleBoard]. */
    val handshakeBoard: Int
    val ctrlBoard: Int
    val bleBoard: Int

    val regFirmware: Int
    val regBattery: Int
    val regRange: Int
    val regOdometer: Int
    val regTemperature: Int

    /** Riding mode (F2 Pro) or sport acceleration level (MAX G3), see [modes]. */
    val regMode: Int

    /**
     * Speed register read before writes that the scooter only accepts at standstill, or null when
     * the family accepts writes at any speed.
     */
    val regSpeed: Int?

    /** Register of the kinetic energy recovery on the controller, or null. */
    val regKers: Int?

    /** Board of the battery management system, or null. */
    val battBoard: Int?

    /** Charge limit register on the battery board, or null. */
    val regChargeLimit: Int?

    /** Register based lock of the BLE module, or null when the family locks differently. */
    val lock: Lock?

    /** Bit in [regRangeDisplay] that toggles the range on the scooter display, or null. */
    val regRangeDisplay: Int?
    val rangeDisplayBit: Int

    /**
     * Vehicle actions of the BLE module that switch the scooter on and off, sent as a write
     * without reply with the `ident` authorization token of the official app as payload, or null.
     */
    val identActionOpen: Int?
    val identActionClose: Int?

    /** Selectable values of [regMode], in the order a click of the mode card item cycles through. */
    val modes: List<NinebotModeEntry>

    /** Whether PING announces the app key with the 32 bytes of the original app (F2 Pro). */
    val longPing: Boolean

    /**
     * Whether to also try the Gen3 transport when the scooter does not answer the handshake on the
     * Nordic UART service: Ninebot GATT service, sync `5A B5`, zero key stream (MAX G3).
     */
    val gen3Fallback: Boolean

    /**
     * Whether the scooter only processes handshake writes sent without ATT response. Verified on the
     * MAX G3 by the g3-connect web app, which pairs with `writeValueWithoutResponse` while a write
     * with response is silently dropped by the firmware.
     */
    val preferWriteWithoutResponse: Boolean

    /**
     * Whether the PING that announces the app key is repeated while the scooter waits for the
     * power-button confirmation, and the user is reminded of the press: the MAX G3 reports the
     * confirmation only in answer to a PING, so its reference client g3-connect keeps repeating
     * the handshake during the whole wait. The F2 Pro flow is hardware-verified without repeats.
     */
    val pollPowerConfirmation: Boolean

    /** Register written to switch the scooter off ([identActionClose] is used instead if set). */
    val regPowerOff: Int?

    class Lock(
        val regLockState: Int,
        val regUnlock: Int,
        val regCodeProtection: Int,
        val regCode: Int,
    )

    /** Ninebot KickScooter F2 Pro (BLE name `NAGV` and ten more characters). */
    object F2Pro : NinebotModel {
        override val handshakeBoard = 0x21
        override val ctrlBoard = 0x20
        override val bleBoard = 0x21
        override val regFirmware = 0x1A
        override val regBattery = 0x22
        override val regRange = 0x25
        override val regOdometer = 0x29
        override val regTemperature = 0x3E
        override val regMode = 0x75
        override val regSpeed: Int? = null
        override val regKers = 0x7B
        override val battBoard = 0x22
        override val regChargeLimit = 0x3F
        override val lock = Lock(regLockState = 0x4D, regUnlock = 0x1E, regCodeProtection = 0x1C, regCode = 0x1D)
        override val regRangeDisplay: Int? = null
        override val rangeDisplayBit = 0
        override val identActionOpen: Int? = null
        override val identActionClose: Int? = null
        override val modes = NinebotRideMode.entries.toList()
        override val longPing = true
        override val gen3Fallback = false
        override val preferWriteWithoutResponse = false
        override val pollPowerConfirmation = false
        override val regPowerOff = 0x79
    }

    /**
     * Segway eKickScooter MAX G3 / G3 Plus (BLE name `1C` and twelve more characters). The VCU is
     * reachable at 0x16, the display at 0x23; the scooter only accepts setting writes at
     * standstill and switches on and off with ident token commands on the BLE module.
     */
    object MaxG3 : NinebotModel {
        override val handshakeBoard = 0x04
        override val ctrlBoard = 0x16
        override val bleBoard = 0x21
        override val regFirmware = 0x17
        override val regBattery = 0x55
        override val regRange = 0x5F
        override val regOdometer = 0x62
        override val regTemperature = 0x6B
        override val regMode = 0x6E
        override val regSpeed = 0x57
        override val regKers: Int? = null
        override val battBoard: Int? = null
        override val regChargeLimit: Int? = null
        override val lock: Lock? = null
        override val regRangeDisplay = 0x2F
        override val rangeDisplayBit = 0x10
        override val identActionOpen = 0x4E
        override val identActionClose = 0x46
        override val modes = NinebotAcceleration.entries.toList()
        override val longPing = false
        override val gen3Fallback = true
        override val preferWriteWithoutResponse = true
        override val pollPowerConfirmation = true
        override val regPowerOff: Int? = null
    }
}
