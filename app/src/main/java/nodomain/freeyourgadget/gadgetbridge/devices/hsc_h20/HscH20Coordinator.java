/*  Copyright (C) 2026 Freeyourgadget

    This file is part of GadgetBridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20;

import android.bluetooth.le.ScanFilter;
import android.os.ParcelUuid;

import androidx.annotation.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericSpo2SampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.gloryfit.GloryFitActivitySampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20.HscH20DeviceSupport;

/** Coordinator for M99 H20 / Rogbid S / HiSportPro watches. */
public class HscH20Coordinator extends AbstractBLEDeviceCoordinator {
    private static final Pattern DEVICE_NAME = Pattern.compile(
            ".*(M99|H20|ROGBID|HISPORT).*",
            Pattern.CASE_INSENSITIVE
    );

    @NonNull
    @Override
    public Collection<? extends ScanFilter> createBLEScanFilters() {
        return Collections.singletonList(
                new ScanFilter.Builder()
                        .setServiceUuid(new ParcelUuid(HscH20Constants.UUID_SERVICE))
                        .build()
        );
    }

    @Override
    protected Pattern getSupportedDeviceName() {
        return DEVICE_NAME;
    }

    @Override
    public boolean supports(@NonNull final GBDeviceCandidate candidate) {
        final String name = candidate.getName();
        if (name != null && name.matches("(?i).*(Gadgetbridge\\s*Watch|GBW[-_ ]?M99|M99[-_ ]?Custom(\\s*APK)?).*")) {
            return false;
        }
        return super.supports(candidate);
    }

    @Override
    public int getBondingStyle() {
        return BONDING_STYLE_NONE;
    }

    @Override
    public boolean supportsActivityTracking(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsDataFetching(@NonNull final GBDevice device) {
        // No vendor TX fetch command was verified: data arrives only through RX pushes.
        return false;
    }

    @Override
    public boolean supportsSleepMeasurement(@NonNull final GBDevice device) {
        // AbstractDeviceCoordinator inherits this from activity tracking; no sleep data verified.
        return false;
    }

    @Override
    public boolean supportsStepCounter(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsSpeedzones(@NonNull final GBDevice device) {
        // Also inherited from activity tracking by default; no speed data verified.
        return false;
    }

    @Override
    public boolean supportsHeartRateMeasurement(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsManualHeartRateMeasurement(@NonNull final GBDevice device) {
        // No vendor TX trigger for an on-demand HR reading was verified.
        return false;
    }

    @Override
    public boolean supportsHeartRateStats(@NonNull final GBDevice device) {
        // min/max statistics exist only in the vendor database; no GB entity verified.
        return false;
    }

    @Override
    public boolean supportsSpo2(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public int getContactsSlotCount(@NonNull final GBDevice device) {
        return 10;
    }

    @Override
    public boolean supportsPhoneSilentMode(@NonNull final GBDevice device) {
        // No defensible mapping from phone ringer mode to the time-based 0x19 DND schedule.
        return false;
    }

    @NonNull
    @Override
    public TimeSampleProvider<? extends Spo2Sample> getSpo2SampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session) {
        return new GenericSpo2SampleProvider(device, session);
    }

    @Override
    public boolean supportsAppNotifications(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsPhoneCalls(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public SampleProvider<? extends ActivitySample> getSampleProvider(final GBDevice device, final DaoSession session) {
        return new GloryFitActivitySampleProvider(device, session);
    }

    @NonNull
    @Override
    public DeviceSupport createDeviceSupport(final GBDevice device) {
        return new HscH20DeviceSupport();
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_hsc_h20;
    }

    @Override
    public int getDefaultIconResource() {
        return R.drawable.ic_device_hplus;
    }

    @Override
    public String getManufacturer() {
        return "HSC / Hesuncheng";
    }

    @NonNull
    @Override
    public DeviceKind getDeviceKind(@NonNull final GBDevice device) {
        return DeviceKind.WATCH;
    }
}
