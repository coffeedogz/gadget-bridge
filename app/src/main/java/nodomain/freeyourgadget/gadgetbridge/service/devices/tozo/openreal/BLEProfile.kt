package nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo
import nodomain.freeyourgadget.gadgetbridge.devices.tozo.openreal.OpenRealCoordinator.Companion.ACTIVE_EQ_BANDS
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.AbstractBleProfile
import nodomain.freeyourgadget.gadgetbridge.util.GB.hexdump
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.UUID

class BLEProfile(support: DeviceSupportImpl) : AbstractBleProfile<DeviceSupportImpl>(support) {

    fun getVersion(builder: TransactionBuilder) {
        val packet = Packet.encode(Command.READ, Property.VERSION)
        builder.write(getCharacteristic(WRITER), *packet)
    }

    fun getBattery(builder: TransactionBuilder) {
        val packet = Packet.encode(Command.READ, Property.BATTERY)
        builder.write(getCharacteristic(WRITER), *packet)
    }

    fun getEQBands(builder: TransactionBuilder) {
        val packet = Packet.encode(Command.READ, Property.EQUALIZER)
        builder.write(getCharacteristic(WRITER), *packet)
    }

    fun setEQBands(builder: TransactionBuilder, bands: EQBands) {
        val packet = Packet.encode(Command.WRITE, Property.EQUALIZER, bands.encode())
        builder.write(getCharacteristic(WRITER), *packet)
    }

    override fun enableNotify(builder: TransactionBuilder, enable: Boolean) {
        super.enableNotify(builder, enable)

        builder.notify(getCharacteristic(NOTIFIER), true)
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        chr: BluetoothGattCharacteristic,
        bytes: ByteArray
    ): Boolean {
        if (NOTIFIER != chr.uuid) {
            LOG.warn("Unhandled Read {} -> {}", chr.uuid, hexdump(bytes))
            return false
        }

        val packet = try {
            Packet.decode(bytes)
        } catch (e: IllegalArgumentException) {
            LOG.warn("{}: {}", e.message, hexdump(bytes))
            return false
        }

        val event = when (packet.cmd to packet.prop) {
            Command.READ to Property.VERSION -> packet.data.takeIf(List<Byte>::isNotEmpty)
                ?.run {
                    GBDeviceEventVersionInfo().apply {
                        fwVersion = joinToString(".")
                    }
                } ?: LOG.debug(packet)

            Command.READ to Property.BATTERY,
            Command.NOTIFY to Property.BATTERY_UPDATE -> packet.data.firstOrNull()
                ?.run {
                    GBDeviceEventBatteryInfo().apply {
                        batteryIndex = 0
                        level = toInt()
                    }
                } ?: LOG.debug(packet)

            Command.READ to Property.EQUALIZER -> runCatching {
                EQBands.decode(packet.bytes)
            }.fold(onSuccess = {
                GBDeviceEventUpdatePreferences(ACTIVE_EQ_BANDS, hexdump(it.bytes))
            }, onFailure = {
                LOG.debug("Invalid EQ Packet: {}", hexdump(packet.bytes), it)
            })

            Command.WRITE to Property.EQUALIZER -> when (packet.data) {
                EQBands.SET_OK -> performInitialized("getEQ").runCatching {
                    getEQBands(this)
                    queueConnected()
                }

                else -> LOG.debug(packet)
            }

            else -> LOG.debug(packet)
        }

        return when (event) {
            is GBDeviceEvent -> event.evaluate(context, device).let { true }
            else -> false
        }
    }

    companion object {

        private val WRITER = UUID.fromString("0000b611-0000-1000-8000-00805f9b34fb")
        private val NOTIFIER = UUID.fromString("0000b612-0000-1000-8000-00805f9b34fb")
        private val LOG = LoggerFactory.getLogger(BLEProfile::class.java)
        private fun Logger.debug(packet: Packet) = debug(
            "Action: {}, Property: {}, data: {}",
            packet.cmd.value,
            packet.prop.value,
            hexdump(packet.bytes)
        )
    }
}
