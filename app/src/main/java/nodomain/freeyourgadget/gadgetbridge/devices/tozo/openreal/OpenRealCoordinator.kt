package nodomain.freeyourgadget.gadgetbridge.devices.tozo.openreal

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator.DeviceKind
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal.DeviceSupportImpl
import java.util.regex.Pattern

class OpenRealCoordinator : AbstractBLEDeviceCoordinator() {
    override fun getDeviceNameResource():
        Int = R.string.devicetype_tozo_openreal

    override fun getDefaultIconResource():
        Int = R.drawable.ic_device_headphones

    override fun getManufacturer():
        String = "TOZO"

    override fun getSupportedDeviceName():
        Pattern = Pattern.compile("^TOZO OpenReal$")

    override fun getDeviceKind(device: GBDevice):
        DeviceKind = DeviceKind.HEADPHONES

    override fun createDeviceSupport(device: GBDevice):
        DeviceSupport = DeviceSupportImpl()

    override fun getBatteryConfig(device: GBDevice):
        Array<out BatteryConfig?> = arrayOf(BatteryConfig(0,
            GBDevice.BATTERY_ICON_DEFAULT.toInt(),
            GBDevice.BATTERY_LABEL_DEFAULT.toInt(),
            20, 100
    ))

    companion object {
        const val ACTIVE_EQ_BANDS = "tozo_openreal_active_eq_bands"
    }
}
