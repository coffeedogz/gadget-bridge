package nodomain.freeyourgadget.gadgetbridge.devices;

import android.bluetooth.le.ScanFilter;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import java.util.Collection;

import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;

/**
 * Which model a device is: how a scan recognises it, how it's named and shown, and how a {@link GBDevice} is made
 * for it.
 */
public interface DeviceDiscovery {
    /**
     * Checks whether this coordinator handles the given candidate.
     *
     * @param candidate
     * @return true if this coordinator handles the given candidate.
     */
    boolean supports(@NonNull final GBDeviceCandidate candidate);

    /**
     * Returns a list of scan filters that shall be used to discover devices supported
     * by this coordinator.
     * @return the list of scan filters, may be empty
     */
    @NonNull
    Collection<? extends ScanFilter> createBLEScanFilters();

    /**
     * Creates a GBDevice from a candidate device. This is used to create a device based on the
     * results of a device scan (bluetooth or otherwise).
     *
     * @param candidate - The candidate that should be converted to a GBDevice.
     * @param type      - The type of the device.
     * @return - The constructed GBDevice.
     */
    @NonNull
    GBDevice createDevice(@NonNull final GBDeviceCandidate candidate, @NonNull final DeviceType type);

    /**
     * Creates a GBDevice from a database device. This is used to deserialize the device from the
     * persistent storage.
     *
     * @param dbDevice - The device object pulled from persistent storage.
     * @param type     - The type of the device.
     * @return - The constructed GBDevice.
     */
    @NonNull
    GBDevice createDevice(@NonNull final Device dbDevice, @NonNull final DeviceType type);

    /**
     * Returns the readable name of the manufacturer.
     */
    @NonNull
    String getManufacturer();

    /**
     * Returns true if this device is in an experimental state / not tested.
     */
    boolean isExperimental();

    int getOrderPriority();

    @StringRes
    int getDeviceNameResource();

    @DrawableRes
    int getDefaultIconResource();

    @NonNull
    DeviceKind getDeviceKind(@NonNull final GBDevice device);

    enum DeviceKind {
        UNKNOWN,
        WATCH,
        PHONE,
        SCALE,
        RING,
        HEAD_MOUNTED,
        FITNESS_BAND,
        CHEST_STRAP,
        SMART_DISPLAY,
        SPEAKER,
        HEADPHONES,
        SMART_GLASSES,
        EARBUDS,
        BIKE_COMPUTER,
        SMART_CLOCK,
        THERMOMETER,
        PV_EQUIPMENT,
        GLUCOSE_METER,
        BLOOD_PRESSURE_METER,
        BATTERY_MONITOR,
        SCOOTER,
        CAMERA,
        VACUUM,
        GAMEPAD,
        GYM_EQUIPMENT,
        PULSE_OXIMETER,
    }
}
