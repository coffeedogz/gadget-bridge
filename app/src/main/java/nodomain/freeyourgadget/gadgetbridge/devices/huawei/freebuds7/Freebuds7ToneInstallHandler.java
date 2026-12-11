/* Copyright (C) 2026 Fabian Pegel

   This file is part of Gadgetbridge.

   Gadgetbridge is free software: you can redistribute it and/or modify
   it under the terms of the GNU Affero General Public License as published
   by the Free Software Foundation, either version 3 of the License, or
   (at your option) any later version.

   Gadgetbridge is distributed in the hope that it will be useful,
   but WITHOUT ANY WARRANTY; without even the implied warranty of
   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
   GNU Affero General Public License for more details.

   You should have received a copy of the GNU Affero General Public License
   along with this program. If not, see <https://www.gnu.org/licenses/>. */

package nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.io.InputStream;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.install.InstallActivity;
import nodomain.freeyourgadget.gadgetbridge.devices.InstallHandler;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.GenericItem;
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils;
import nodomain.freeyourgadget.gadgetbridge.util.UriHelper;

public class Freebuds7ToneInstallHandler implements InstallHandler {
    private final Context context;
    private String filename;
    private boolean validAudio;

    public Freebuds7ToneInstallHandler(final Uri uri, final Context context) {
        this.context = context;
        try {
            final UriHelper helper = UriHelper.get(uri, context);
            filename = helper.getFileName();
            try (InputStream input = helper.openInputStream()) {
                Freebuds7Tone.fromWave(FileUtils.readAll(input, Freebuds7Tone.MAX_FILE_SIZE));
                validAudio = true;
            }
        } catch (final IOException | IllegalArgumentException | SecurityException ignored) {
            validAudio = false;
        }
    }

    @NonNull
    @Override
    public Class<? extends Activity> getInstallActivity() {
        return FwAppInstallerActivity.class;
    }

    @Override
    public boolean isValid() {
        // This handler is selected only through the dedicated opening-melody picker.
        return true;
    }

    @Override
    public void validateInstallation(@NonNull final InstallActivity activity, @NonNull final GBDevice device) {
        final GenericItem item = new GenericItem();
        item.setName(filename == null ? context.getString(R.string.huawei_freebuds7_tone_upload) : filename);
        item.setIcon(device.getDeviceCoordinator().getDefaultIconResource());
        activity.setInstallItem(item);
        activity.setInfoText(context.getString(R.string.huawei_freebuds7_tone_requirements));
        if (device.isBusy()) {
            activity.setInfoText(device.getBusyTask());
        } else if (!device.isInitialized()) {
            activity.setInfoText(context.getString(R.string.fwapp_install_device_not_ready));
        }
        activity.setInstallEnabled(validAudio && device.isInitialized() && !device.isBusy()
                && device.getDeviceCoordinator() instanceof HuaweiFreebuds7Coordinator);
    }

    @Override
    public void onStartInstall(@NonNull final GBDevice device) {
    }
}
