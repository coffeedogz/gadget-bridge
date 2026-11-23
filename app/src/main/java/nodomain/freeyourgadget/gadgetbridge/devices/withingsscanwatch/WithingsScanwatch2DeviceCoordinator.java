/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.devices.withingsscanwatch;

import androidx.annotation.NonNull;

import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.ComputedHrvSummarySampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHrvValueSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericTemperatureSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample;
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;

/**
 * ScanWatch 2 and ScanWatch Nova.
 *
 * <p>In #3595 a ScanWatch Nova was seen as "ScanWatch 2 52" and a first-generation ScanWatch as
 * "ScanWatch 5D". The plain ScanWatch 2 is assumed to advertise like the Nova, which Withings
 * describes as having the same sensors and features. What the trailing suffix means is unknown.
 *
 * <p>Compared with the first generation, the ScanWatch 2 adds 24/7 skin temperature, overnight HRV,
 * respiratory rate and on-watch cycle tracking. Temperature, HRV and respiratory rate are
 * synchronised, but cycle tracking is not.
 *
 * <p>Temperature is exposed as a body-temperature wrist reading and HRV as a single-value sample
 * carrying RMSSD, which is the convention the generic HRV table follows elsewhere in this codebase.
 */
public class WithingsScanwatch2DeviceCoordinator extends WithingsScanwatchDeviceCoordinator {
    @Override
    public Pattern getSupportedDeviceName() {
        return Pattern.compile("(?i)^ScanWatch 2(\\s.*)?$");
    }

    @Override
    public int getDeviceNameResource() {
        return R.string.devicetype_withings_scanwatch_2;
    }

    @Override
    public boolean supportsRespiratoryRate(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsTemperatureMeasurement(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public boolean supportsHrvMeasurement(@NonNull final GBDevice device) {
        return true;
    }

    @Override
    public TimeSampleProvider<? extends TemperatureSample> getTemperatureSampleProvider(
            @NonNull final GBDevice device, @NonNull final DaoSession session) {
        return new GenericTemperatureSampleProvider(device, session,
                TemperatureSample.TYPE_BODY, TemperatureSample.LOCATION_WRIST);
    }

    @Override
    public TimeSampleProvider<? extends HrvValueSample> getHrvValueSampleProvider(
            @NonNull final GBDevice device, @NonNull final DaoSession session) {
        return new GenericHrvValueSampleProvider(device, session);
    }

    /**
     * The watch sends raw HRV values only. The HRV widget and the HRV status chart read summary
     * samples, so the summaries are computed from the values, the same way Huami, Huawei and
     * Ultrahuman do it.
     */
    @Override
    public TimeSampleProvider<? extends HrvSummarySample> getHrvSummarySampleProvider(
            @NonNull final GBDevice device, @NonNull final DaoSession session) {
        return new ComputedHrvSummarySampleProvider(getHrvValueSampleProvider(device, session), device, session);
    }
}
