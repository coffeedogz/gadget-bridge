package nodomain.freeyourgadget.gadgetbridge.devices;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.install.InstallHandlerV2;

/**
 * What a device offers for apps and firmware: installing files, managing apps and watchfaces, and the app cache.
 */
public interface DeviceApps {
    /**
     * Returns true if this device/coordinator supports installing files like firmware,
     * watchfaces, gps, resources, fonts...
     *
     * @return
     */
    boolean supportsFlashing(@NonNull final GBDevice device);

    /**
     * Finds an {@link InstallHandler} for the given {@link Uri} that can install the given
     * uri on the device being managed.
     * @return the {@link InstallHandler} or {@code null} if the {@link Uri} cannot be installed
     *   on the device
     * @deprecated For new implementations, prefer {@link #findInstallHandlerV2}
     */
    @Nullable
    @Deprecated
    InstallHandler findInstallHandler(@NonNull Uri uri, @NonNull final Bundle options, @NonNull final Context context);

    /**
     * Finds the {@link InstallHandlerV2} that accepts the files, or null if not supported.
     */
    @Nullable
    InstallHandlerV2 findInstallHandlerV2(@NonNull List<Uri> files, @NonNull Context context);

    /**
     * Returns true if this device/coordinator supports managing device apps.
     *
     * @return
     */
    boolean supportsAppsManagement(@NonNull final GBDevice device);

    /**
     * Returns true if the phone can send messages to apps installed on this device.
     */
    boolean supportsWatchAppMessages(@NonNull final GBDevice device);

    boolean supportsCachedAppManagement(@NonNull final GBDevice device);

    boolean supportsInstalledAppManagement(@NonNull final GBDevice device);

    boolean supportsWatchfaceManagement(@NonNull final GBDevice device);

    /**
     * Returns the Activity class that will be used to manage device apps.
     *
     * @return
     */
    @Nullable
    Class<? extends Activity> getAppsManagementActivity(@NonNull final GBDevice device);

    /**
     * Returns the Activity class that will be used to design watchfaces.
     *
     * @return
     */
    @Nullable
    Class<? extends Activity> getWatchfaceDesignerActivity(@NonNull final GBDevice device);

    /**
     * Returns the Activity class that will be used to download apps/watchfaces.
     */
    @Nullable
    Class<? extends Activity> getAppStoreActivity(@NonNull final GBDevice device);

    /**
     * Returns the Activity class that will be used to configure apps.
     */
    @Nullable
    Class<? extends Activity> getAppConfigurationActivity(@NonNull final GBDevice device);

    /**
     * Returns the device app cache directory.
     */
    @Nullable
    File getAppCacheDir() throws IOException;

    /**
     * Returns a String containing the device app sort order filename.
     */
    @Nullable
    String getAppCacheSortFilename();

    /**
     * Returns a String containing the file extension for watch apps.
     */
    @Nullable
    String getAppFileExtension();

    /**
     * Indicated whether the device supports fetching a list of its apps.
     */
    boolean supportsAppListFetching(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports reordering of apps.
     */
    boolean supportsAppReordering(@NonNull final GBDevice device);
}
