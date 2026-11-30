package nodomain.freeyourgadget.gadgetbridge.devices;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec;
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DeviceCardItem;
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControl;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

/**
 * What a device adds to Gadgetbridge's screens: its settings, how they're customised, its languages, and the items,
 * actions and quick controls on its device card.
 */
public interface DeviceUiResources {
    /**
     * Returns device specific settings related to connection
     *
     * @return int[]
     */
    @NonNull
    int[] getSupportedDeviceSpecificConnectionSettings();

    /**
     * Returns device specific settings related to the Auth key
     * @return int[]
     */
    @NonNull
    int[] getSupportedDeviceSpecificAuthenticationSettings();

    /**
     * Returns device specific debug settings. This section is only shown in debug builds, and all behavior-altering
     * preferences should be gate-kept by the BuildConfig.DEBUG flag.
     */
    @NonNull
    int[] getSupportedDebugSettings(@NonNull final GBDevice device);

    /**
     * Returns device specific experimental settings. This screen is only shown when the global experimental settings
     * is enabled.
     */
    @Nullable
    int[] getSupportedDeviceSpecificExperimentalSettings(@NonNull final GBDevice device);

    /**
     * Indicates which device specific settings the device supports (not per device type or family, but unique per device).
     *
     * @deprecated use {@link #getDeviceSettings} instead
     */
    @Deprecated
    @Nullable
    int[] getSupportedDeviceSpecificSettings(@NonNull final GBDevice device);

    /**
     * Returns the programmatic settings model for this device. When non-null, this supersedes
     * {@link #getDeviceSpecificSettings(GBDevice)} for the device-specific portion of the
     * settings screen. Generic screens (Battery, Connection, Developer, etc.) are always added.
     * <p>
     * Use {@link nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsDslKt#deviceSettings}
     * to build the spec. {@link nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.XmlScreenSetting}
     * nodes can be used as an escape hatch to include legacy XML-based preferences.
     */
    @Nullable
    default DeviceSettingsSpec getDeviceSettings(@NonNull final GBDevice device) {
        return null;
    }

    /**
     * Returns the device-specific settings supported by this specific device. See
     * {@link DeviceSpecificSettings} for more information
     * @deprecated use {@link #getDeviceSettings} instead
     */
    @Nullable
    @Deprecated
    DeviceSpecificSettings getDeviceSpecificSettings(@NonNull final GBDevice device);

    /**
     * Returns the {@link DeviceSpecificSettingsCustomizer}, allowing for the customization of the devices specific settings screen.
     */
    @Nullable
    DeviceSpecificSettingsCustomizer getDeviceSpecificSettingsCustomizer(@NonNull final GBDevice device);

    /**
     * Indicates which device specific language the device supports
     *
     * @deprecated for new implementations, prefer adding it to {@link #getDeviceSettings}
     */
    @Nullable
    @Deprecated
    String[] getSupportedLanguageSettings(@NonNull final GBDevice device);

    boolean addBatteryPollingSettings();

    /**
     * @deprecated for new implementations, prefer adding an {@link nodomain.freeyourgadget.gadgetbridge.devices.cards.ActionCardItem}
     * to {@link #getCardItems}.
     */
    @Deprecated
    @NonNull
    List<DeviceCardAction> getCustomActions();

    /**
     * Returns all the items that the device supports in the device list card's icon row, in the
     * default display order. The preset items are built from the capabilities, and then appended
     * {@link #getCustomActions()}.
     */
    @NonNull
    List<DeviceCardItem> getCardItems(@NonNull final GBDevice device);

    /**
     * Returns the quick controls of the device card, in display order.
     */
    @NonNull
    List<QuickControl> getQuickControls(@NonNull final GBDevice device);
}
