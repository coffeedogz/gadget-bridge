package nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.AbstractHeadphoneBLEDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import org.slf4j.LoggerFactory
import java.util.UUID

class DeviceSupportImpl : AbstractHeadphoneBLEDeviceSupport(LOG) {
    private val bleProfile = BLEProfile(this)

    init {
        addSupportedService(SERVICE)
        addSupportedProfile(bleProfile)
    }

    override fun initializeDevice(builder: TransactionBuilder): TransactionBuilder {
        builder.setDeviceState(GBDevice.State.INITIALIZING)
        device.firmwareVersion = "N/A"
        bleProfile.enableNotify(builder, true)
        builder.setDeviceState(GBDevice.State.INITIALIZED)

        bleProfile.getVersion(builder)
        bleProfile.getBattery(builder)
        return builder
    }

    override fun useAutoConnect(): Boolean = true

    companion object {
        private val LOG = LoggerFactory.getLogger(DeviceSupportImpl::class.java)
        private val SERVICE = UUID.fromString("0000b610-0000-1000-8000-00805f9b34fb")
    }
}
