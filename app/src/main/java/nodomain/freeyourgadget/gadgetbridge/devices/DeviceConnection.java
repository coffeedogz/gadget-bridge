package nodomain.freeyourgadget.gadgetbridge.devices;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import java.util.EnumSet;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.ServiceDeviceSupport;

/**
 * How Gadgetbridge connects to a device: transport, pairing and bonding, authentication, reconnecting, and the
 * support that talks to it.
 */
public interface DeviceConnection {
    String EXTRA_DEVICE_CANDIDATE = "nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate.EXTRA_DEVICE_CANDIDATE";
    String EXTRA_DEVICE_ALL_CANDIDATES =
        "nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate.EXTRA_DEVICE_ALL_CANDIDATES";
    /**
     * How/if a device should be bonded before connecting to it.
     */
    enum BondingStyle {
        /**
         * Do not attempt to bond after discovery.
         */
        NONE,
        /**
         * Bond after discovery.
         * This is not recommended, as there are mobile devices on which bonding does not work.
         * Prefer to use {@link #ASK} instead.
         */
        BOND,
        /**
         * Let the user decide whether to bond or not after discovery.
         * Prefer this over {@link #BOND}
         */
        ASK,
        /**
         * A secret key has to be entered before connecting
         * @deprecated override {@link DeviceConnection#requiresAuthKey} instead
         */
        @Deprecated
        REQUIRE_KEY,
        /**
         * Lazy pairing, i.e. device initiated pairing is requested
         */
        LAZY,
    }

    enum ConnectionType{
        BLE(false, true),
        BT_CLASSIC(true, false),
        BOTH(true, true),
        // Neither classic BT nor BLE - e.g. USB accessory mode.
        USB(false, false)
        ;
        boolean usesBluetoothClassic, usesBluetoothLE;

        ConnectionType(boolean usesBluetoothClassic, boolean usesBluetoothLE) {
            this.usesBluetoothClassic = usesBluetoothClassic;
            this.usesBluetoothLE = usesBluetoothLE;
        }

        public boolean usesBluetoothLE(){
            return usesBluetoothLE;
        }

        public boolean usesBluetoothClassic(){
            return usesBluetoothClassic;
        }
    }

    /**
     * Returns the type of connection, Classic of BLE
     *
     * @return ConnectionType
     */
    @NonNull
    ConnectionType getConnectionType();

    /**
     * Returns false is the Device is not connectable,
     * only scannable, like beacons
     *
     * @return boolean
     */
    boolean isConnectable();

    /**
     * Returns the Activity class to be started in order to perform a pairing of a
     * given device after its discovery.
     *
     * @return the activity class for pairing/initial authentication, or null for the default pairing activity
     */
    @Nullable
    Class<? extends Activity> getPairingActivity();

    /**
     * Returns a text that the default pairing activity displays during the pairing, for example a PIN or an
     * action to do on the device.
     */
    @Nullable
    CharSequence getPairingHint(@NonNull Context context, @NonNull GBDeviceCandidate candidate);

    /**
     * Returns how/if the given device should be bonded before connecting to it.
     */
    @NonNull
    BondingStyle getBondingStyle();

    /**
     * Whether the given device requires the user to input an auth key before connecting to it.
     */
    boolean requiresAuthKey();

    /**
     * Returns the preferred BLE PHY mask for GATT connections, as passed to
     * {@link android.bluetooth.BluetoothDevice#connectGatt}. Defaults to
     * {@link android.bluetooth.BluetoothDevice#PHY_LE_1M_MASK} and
     * {@link android.bluetooth.BluetoothDevice#PHY_LE_CODED_MASK}.
     */
    int getBlePhyMask();

    /**
     * Whether it is recommended to unbind the device before pairing due to compatibility issues. Returns false
     * if the device is known to pair without issues even when already bound in Android bluetooth settings.
     */
    boolean suggestUnbindBeforePair();

    /**
     * Instantiates a new {@link  DeviceSupport}.
     */
    @NonNull
    DeviceSupport createDeviceSupport(@NonNull final GBDevice device);

    @NonNull
    EnumSet<ServiceDeviceSupport.Flags> getInitialFlags();

    boolean validateAuthKey(@NonNull String authKey);

    /**
     * Returns a url to the authentication help page, if necessary, to instruct the user on how to
     * obtain an auth key for the device.
     */
    @Nullable
    String getAuthHelp();

    /**
     * Returns the preference key of a second credential this device needs alongside the auth key,
     * or null if the auth key is enough. When set, the pairing screen asks for it as well.
     */
    @Nullable
    String getSecondaryAuthKeyPref();

    /**
     * Returns the label to show for the second credential, if there is one.
     */
    @StringRes
    int getSecondaryAuthKeyHint();

    /**
     * @return delay in ms for this device to wait before a reconnection attempt is made.
     */
    int getReconnectionDelay();

    /**
     * Returns whether the device supports changing bluetooth connection priority.
     * @return
     */
    boolean supportsConnectionPriority();
}
