package nodomain.freeyourgadget.gadgetbridge.service.devices.tozo.openreal

import android.os.Bundle
import nodomain.freeyourgadget.gadgetbridge.devices.tozo.openreal.OpenRealCoordinator.Companion.ACTIVE_EQ_BANDS
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.AbstractHeadphoneBLEDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.util.GB.hexStringToByteArray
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
        bleProfile.getEQBands(builder)
        return builder
    }

    override fun onSendConfiguration(config: String) {
        super.onSendConfiguration(config)
        when (config) {
            ACTIVE_EQ_BANDS -> devicePrefs.getString(ACTIVE_EQ_BANDS, null)?.let {
                sendEQBands(it)
            }
        }
    }

    override fun onTestNewFunction(options: Bundle?) {
        options?.getString(ACTIVE_EQ_BANDS)
            ?.let { sendEQBands(it) }
    }

    private fun sendEQBands(bands: String) =
        bands.runCatching(::hexStringToByteArray)
            .mapCatching(EQBands::decode)
            .mapCatching {
                performInitialized("setEqBands").apply {
                    bleProfile.setEQBands(this, it)
                    queueConnected()
                }
            }
            .onFailure {
                LOG.error("Failed to send EQ", it)
            }

    override fun useAutoConnect(): Boolean = true

    companion object {
        private val LOG = LoggerFactory.getLogger(DeviceSupportImpl::class.java)
        private val SERVICE = UUID.fromString("0000b610-0000-1000-8000-00805f9b34fb")
    }
}
