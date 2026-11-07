package nodomain.freeyourgadget.gadgetbridge.devices.tozo.openreal

import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCardAction
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator.DeviceKind
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal.DeviceSupportImpl
import java.util.regex.Pattern
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControl
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlDialog
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlOption
import nodomain.freeyourgadget.gadgetbridge.devices.deviceCardAction
import nodomain.freeyourgadget.gadgetbridge.util.GB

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

    override fun getCustomActions():
        List<DeviceCardAction> = listOf(activeEQAction)

    private val activeEQAction = deviceCardAction {
        id = "tozo_openreal_eq"
        icon = { _ -> R.drawable.ic_equalizer }
        isVisible = { device -> device.isConnected }
        description = { device, _ -> "Equalizer: %s".format(getEQPreset(device).name) }
        label = { device, _ -> getEQPreset(device).name }
        onClick = { _, ctx ->
            GB.toast(ctx, "Not implemented", Toast.LENGTH_SHORT, GB.INFO)
        }
    }

    private fun getEQPreset(device: GBDevice):
        EQPresetInfo = scopedPrefs.getDevicePrefs(device)
        .getString(ACTIVE_EQ_BANDS, null)
        ?.let(EQPreset::fromData) ?: EQPreset.STANDARD.info

    companion object {
        const val ACTIVE_EQ_BANDS = "tozo_openreal_active_eq_bands"
    }
}
