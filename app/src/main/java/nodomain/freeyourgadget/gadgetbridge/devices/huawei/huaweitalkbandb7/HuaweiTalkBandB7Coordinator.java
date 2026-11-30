package nodomain.freeyourgadget.gadgetbridge.devices.huawei.huaweitalkbandb7;

import androidx.annotation.NonNull;

import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceDiscovery;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiBRCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public class HuaweiTalkBandB7Coordinator extends HuaweiBRCoordinator {
    @Override
    public boolean isTransactionCrypted() {
        return false;
    }

    @Override
    protected Pattern getSupportedDeviceName() {
        return Pattern.compile(HuaweiConstants.HU_TALKBANDB7_NAME + ".*", Pattern.CASE_INSENSITIVE);
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_huawei_talk_band_b7;
    }

    @Override
    public DeviceDiscovery.DeviceKind getDeviceKind(@NonNull GBDevice device) {
        return DeviceDiscovery.DeviceKind.FITNESS_BAND;
    }
}
