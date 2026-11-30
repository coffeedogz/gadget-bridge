package nodomain.freeyourgadget.gadgetbridge.devices.bm2

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceConnection.BondingStyle
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceDiscovery
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.bm2.Bm2Support
import java.util.regex.Pattern

class Bm2Coordinator : AbstractBLEDeviceCoordinator() {
    override fun getSupportedDeviceName(): Pattern {
        return Pattern.compile("^MATSON Monitor$")
    }

    override fun getManufacturer(): String {
        return "Matson"
    }

    override fun createDeviceSupport(device: GBDevice): DeviceSupport {
        return Bm2Support()
    }

    override fun getDeviceNameResource(): Int {
        return R.string.devicetype_battery_monitor
    }

    override fun suggestUnbindBeforePair(): Boolean {
        return false
    }

    override fun getBondingStyle(): BondingStyle {
        return BondingStyle.NONE
    }

    override fun getDefaultIconResource(): Int {
        return R.drawable.ic_device_car
    }

    override fun getDeviceKind(device: GBDevice): DeviceDiscovery.DeviceKind {
        return DeviceDiscovery.DeviceKind.BATTERY_MONITOR
    }
}
