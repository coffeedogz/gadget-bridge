/*  Copyright (C) 2015-2026 akasaka / Genjitsu Labs, Alicia Hormann, Andreas
    Böhler, Andreas Shimokawa, Arjan Schrijver, Carsten Pfeiffer, Damien Gaignon,
    Daniel Dakhno, Daniele Gobbetti, Dmitry Markin, JohnnySun, José Rebelo,
    Matthieu Baerts, Nephiel, Petr Vaněk, Uwe Hermann, Johannes Krude, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.devices;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import java.io.File;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.activities.charts.DeviceChartsProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary;
import nodomain.freeyourgadget.gadgetbridge.entities.CyclingSample;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadAcuteSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadChronicSample;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryParser;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrackProvider;
import nodomain.freeyourgadget.gadgetbridge.model.AltitudeSample;
import nodomain.freeyourgadget.gadgetbridge.model.BloodPressureSample;
import nodomain.freeyourgadget.gadgetbridge.model.BodyEnergySample;
import nodomain.freeyourgadget.gadgetbridge.model.SolarChargeSample;
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample;
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample;
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample;
import nodomain.freeyourgadget.gadgetbridge.model.PaiSample;
import nodomain.freeyourgadget.gadgetbridge.model.RespiratoryRateSample;
import nodomain.freeyourgadget.gadgetbridge.model.RestingMetabolicRateSample;
import nodomain.freeyourgadget.gadgetbridge.model.SleepScoreSample;
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample;
import nodomain.freeyourgadget.gadgetbridge.model.StressSample;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.model.TrainingLoadStatus;
import nodomain.freeyourgadget.gadgetbridge.model.Vo2MaxSample;
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample;
import nodomain.freeyourgadget.gadgetbridge.model.WorkoutLoadSample;
import nodomain.freeyourgadget.gadgetbridge.model.heartratezones.HeartRateZonesSpec;
import nodomain.freeyourgadget.gadgetbridge.vendorimport.VendorDataImporter;
import nodomain.freeyourgadget.gadgetbridge.widgets.DeviceWidgetsProvider;

/**
 * This interface is implemented at least once for every supported gadget device.
 * It allows Gadgetbridge to generically deal with different kinds of devices
 * without actually knowing the details of any device.
 * <p/>
 * Instances will be created as needed and asked whether they support a given
 * device. If a coordinator answers true, it will be used to assist in handling
 * the given device.
 */
public interface DeviceCoordinator extends DeviceManagement, DeviceDiscovery, DeviceConnection, DeviceApps, DeviceUiResources, DeviceFeatures {
    String EXTRA_DEVICE_CANDIDATE = "nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate.EXTRA_DEVICE_CANDIDATE";
    String EXTRA_DEVICE_ALL_CANDIDATES =
        "nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate.EXTRA_DEVICE_ALL_CANDIDATES";
    /**
     * Do not attempt to bond after discovery.
     */
    int BONDING_STYLE_NONE = 0;
    /**
     * Bond after discovery.
     * This is not recommended, as there are mobile devices on which bonding does not work.
     * Prefer to use #BONDING_STYLE_ASK instead.
     */
    int BONDING_STYLE_BOND = 1;
    /**
     * Let the user decide whether to bond or not after discovery.
     * Prefer this over #BONDING_STYLE_BOND
     */
    int BONDING_STYLE_ASK = 2;

    /**
     * A secret key has to be entered before connecting
     * @deprecated override {@link #requiresAuthKey} instead
     */
    @Deprecated
    int BONDING_STYLE_REQUIRE_KEY = 3;

    /**
     * Lazy pairing, i.e. device initiated pairing is requested
     */
    int BONDING_STYLE_LAZY = 4;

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

    int getLiveActivityFragmentPulseInterval();

    /**
     * Returns true if data fetching (activity or otherwise) is supported by the device
     * (with this coordinator).
     * This enables the sync button in control center and the device can thus be asked to send the data
     * (as opposed the device pushing the data to us by itself)
     *
     * @return
     */
    boolean supportsDataFetching(@NonNull final GBDevice device);

    /**
     * Returns true if activity tracking is supported by the device
     * (with this coordinator).
     * This enables the ActivityChartsActivity.
     *
     * @return
     */
    boolean supportsActivityTracking(@NonNull final GBDevice device);

    /**
     * Returns true if cycling data is supported by the device
     * (with this coordinator).
     * This enables the ChartsActivity.
     *
     * @return
     */
    boolean supportsCyclingData(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports recording dedicated activities, like
     * walking, hiking, running, swimming, etc. and retrieving the recorded
     * data. This is different from the constant activity tracking since the tracks are
     * usually recorded with higher precision and additional features, like e.g. GPS.
     */
    boolean supportsRecordedActivities(@NonNull final GBDevice device);

    /**
     * Returns true if stress measurement and fetching is supported by the device
     * (with this coordinator).
     */
    boolean supportsStressMeasurement(@NonNull final GBDevice device);

    boolean supportsBodyEnergy(@NonNull final GBDevice device);
    boolean supportsHrvMeasurement(@NonNull final GBDevice device);
    boolean supportsVO2Max(@NonNull final GBDevice device);

    /**
     * Returns true if this device supports distinguishing VO2 max per sport (running / cycling).
     */
    boolean supportsVO2MultiSport(@NonNull final GBDevice device);
    boolean supportsSleepMeasurement(@NonNull final GBDevice device);
    boolean supportsStepCounter(@NonNull final GBDevice device);
    boolean supportsSpeedzones(@NonNull final GBDevice device);
    boolean supportsCharts(@NonNull final GBDevice device);
    boolean supportsActiveCalories(@NonNull final GBDevice device);
    boolean supportsActivityDistance(@NonNull final GBDevice device);
    boolean supportsTrainingLoad(@NonNull final GBDevice device);
    boolean supportsTrainingLoadChronic(@NonNull final GBDevice device);
    boolean supportsRacePrediction(@NonNull final GBDevice device);
    boolean supportsTrainingReadiness(@NonNull final GBDevice device);
    boolean supportsTrainingStatus(@NonNull final GBDevice device);
    boolean supportsGlucoseMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if solar charging measurement and fetching is supported by the device
     * (with this coordinator).
     */
    boolean supportsSolarCharging(@NonNull final GBDevice device);

    DeviceChartsProvider getChartsProvider();

    /**
     * Allows the coordinator to return device-specific dashboard widgets.
     * <p/>
     * Not to be confused with {@link #getWidgetManager(GBDevice)}, which manages a device's own
     * on-watch widget screens.
     */
    DeviceWidgetsProvider getWidgetsProvider();

    /**
     * Returns true if measurement and fetching of body temperature is supported by the device
     * (with this coordinator).
     */
    boolean supportsTemperatureMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if continuous temperature measurement used in device
     * (with this coordinator).
     */
    boolean supportsContinuousTemperature(@NonNull final GBDevice device);

    /**
     * Returns true if SpO2 measurement and fetching is supported by the device
     * (with this coordinator).
     */
    boolean supportsSpo2(@NonNull final GBDevice device);

    /**
     * Returns true if heart rate stats (max, resting, manual) measurement and fetching is supported
     * by the device (with this coordinator).
     */
    boolean supportsHeartRateStats(@NonNull final GBDevice device);

    /**
     * Returns true if blood pressure measurement (systolic, diastolic, pulse) measurement and
     * fetching is supported by the device (with this coordinator).
     */
    boolean supportsBloodPressureMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if PAI (Personal Activity Intelligence) measurement and fetching is supported by
     * the device (with this coordinator).
     */
    boolean supportsPai(@NonNull final GBDevice device);

    /**
     * Returns the device-specific name for PAI (eg. Vitality Score).
     */
    @StringRes
    int getPaiName();

    /**
     * Returns true if the device is capable of providing the time contribution for each PAI type
     * (light, moderate, high).
     */
    boolean supportsPaiTime(@NonNull final GBDevice device);

    /**
     * Returns true if the device is capable of providing the time contribution for light PAI type.
     */
    boolean supportsPaiLow(@NonNull final GBDevice device);

    /**
     * Returns the PAI target - usually 100.
     */
    int getPaiTarget();

    /**
     * Indicates whether the device supports respiratory rate tracking.
     */
    boolean supportsRespiratoryRate(@NonNull final GBDevice device);

    /**
     * Indicates whether the device tracks respiratory rate during the day, will be false
     * if only during the night.
     */
    boolean supportsDayRespiratoryRate(@NonNull final GBDevice device);

    /**
     * Returns true if sleep respiratory rate measurement and fetching is supported by
     * the device (with this coordinator).
     */
    boolean supportsSleepRespiratoryRate(@NonNull final GBDevice device);

    /**
     * Returns true if measurement and fetching of body weight is supported by the device
     * (with this coordinator).
     */
    boolean supportsWeightMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if altitude measurement and fetching is supported by the device
     * (with this coordinator).
     */
    boolean supportsPointAltitudeMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if storing hydration entries is supported for the device.
     */
    boolean supportsHydration(@NonNull final GBDevice device);

    /**
     * Returns true if the device supports ECG measurements.
     */
    boolean supportsEcgMeasurement(@NonNull final GBDevice device);

    /**
     * Returns the ECG data provider for the device, or null if the device does not provide ECG data.
     */
    @Nullable
    EcgDataProvider getEcgDataProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for the device being supported.
     */
    @Nullable
    SampleProvider<? extends ActivitySample> getSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for stress data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends StressSample> getStressSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for body energy data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends BodyEnergySample> getBodyEnergySampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for solar charging data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends SolarChargeSample> getSolarChargeSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for HRV summary, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends HrvSummarySample> getHrvSummarySampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for HRV values, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends HrvValueSample> getHrvValueSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for Workout load values, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends WorkoutLoadSample> getWorkoutLoadSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for training acute load values, for the device being supported.
     * @deprecated see {@link #getMetricsSampleProvider(GBDevice, DaoSession)} and {@link MetricSample.Metric#GENERIC_TRAINING_LOAD_ACUTE}
     */
    @Deprecated
    @Nullable
    TimeSampleProvider<? extends GenericTrainingLoadAcuteSample> getTrainingAcuteLoadSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for training chronic load values, for the device being supported.
     * @deprecated see {@link #getMetricsSampleProvider(GBDevice, DaoSession)} and {@link MetricSample.Metric#GENERIC_TRAINING_LOAD_CHRONIC}
     */
    @Deprecated
    @Nullable
    TimeSampleProvider<? extends GenericTrainingLoadChronicSample> getTrainingChronicLoadSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * The latest training-load status the device itself reported at or before {@code untilTs} (in
     * milliseconds). {@code null} means the device reports no status of its own, and the Load chart
     * derives one from the acute and chronic load instead.
     */
    @Nullable
    default TrainingLoadStatus getTrainingLoadStatus(@NonNull final GBDevice device, @NonNull final DaoSession session, final long untilTs) {
        return null;
    }

    /**
     * Returns the sample provider for VO2 max values, for the device being supported.
     */
    @Nullable
    Vo2MaxSampleProvider<? extends Vo2MaxSample> getVo2MaxSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the stress ranges (relaxed, mild, moderate, high), so that stress can be categorized.
     */
    int[] getStressRanges();

    /**
     * Returns true if stress level percentages are displayed instead of actual time.
     */
    boolean showStressLevelInPercents();

    /**
     * Returns the stress data parameters (sampleRate, interval, delta) used for chart drawing
     */
    int[] getStressChartParameters();
    /**
     * Returns the sample provider for temperature data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends TemperatureSample> getTemperatureSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for SpO2 data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends Spo2Sample> getSpo2SampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for Cycling data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<CyclingSample> getCyclingSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for max HR data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends HeartRateSample> getHeartRateMaxSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for resting HR data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends HeartRateSample> getHeartRateRestingSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for manual HR data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends HeartRateSample> getHeartRateManualSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for PAI data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends PaiSample> getPaiSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for sleep respiratory rate data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends RespiratoryRateSample> getRespiratoryRateSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for weight data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends WeightSample> getWeightSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for altitude data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends AltitudeSample> getAltitudeSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for hydration data, for the device being supported.
     */
    @Nullable
    HydrationSampleProvider getHydrationSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /// @deprecated see {@link #getMetricsSampleProvider(GBDevice, DaoSession)} and {@link MetricSample.Metric#GENERIC_RESTING_METABOLIC_RATE}
    @Deprecated
    @Nullable
    TimeSampleProvider<? extends RestingMetabolicRateSample> getRestingMetabolicRateProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    @Nullable
    TimeSampleProvider<? extends SleepScoreSample> getSleepScoreProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the {@link SleepSessionProvider} for the device being supported. A device that records
     * sleep sessions natively can override this to supply them directly.
     */
    @NonNull
    SleepSessionProvider getSleepSessionProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the sample provider for blood pressure data, for the device being supported.
     */
    @Nullable
    TimeSampleProvider<? extends BloodPressureSample> getBloodPressureSampleProvider(@NonNull final GBDevice device, @NonNull final DaoSession session);

    /**
     * Returns the {@link ActivitySummaryParser} for the device being supported.
     *
     * @return
     */
    ActivitySummaryParser getActivitySummaryParser(@NonNull final GBDevice device, @NonNull final Context context);

    /**
     * Returns the {@link ActivityTrackProvider} for the device being supported.
     */
    ActivityTrackProvider getActivityTrackProvider(@NonNull final GBDevice device, @NonNull final Context context);

    /**
     * Returns the raw per-sample file the device sent for a workout, as stored on disk, or null
     * when there is none. May query the database, so call it off the main thread.
     */
    @Nullable
    File getWorkoutRawDetailsFile(@NonNull final GBDevice device, @NonNull final BaseActivitySummary summary);

    /**
     * Returns the raw GPS track file for devices that send it apart from the details file, or
     * null. May query the database, so call it off the main thread.
     */
    @Nullable
    File getWorkoutRawGpsFile(@NonNull final GBDevice device, @NonNull final BaseActivitySummary summary);

    /**
     * Returns true if the given device supports heart rate measurements.
     * @return
     */
    boolean supportsHeartRateMeasurement(@NonNull final GBDevice device);

    /** Maximum gap between heart-rate measurements that chart lines should bridge, in minutes. */
    default int getMaxHeartRateMeasurementsGapMinutes(@NonNull final GBDevice device) {
        return nodomain.freeyourgadget.gadgetbridge.activities.HeartRateUtils.MAX_HR_MEASUREMENTS_GAP_MINUTES;
    }

    /**
     * Returns true if the given device supports resting heart rate measurements.
     */
    boolean supportsHeartRateRestingMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if the device supports triggering manual one-shot heart rate measurements.
     */
    boolean supportsManualHeartRateMeasurement(@NonNull final GBDevice device);

    /**
     * Returns true if the heart rate display should only show live realtime values
     * (non-clickable, auto-hiding when stale) rather than supporting manual on-demand
     * measurement via the heart rate dialog.
     */
    boolean supportsLiveOnlyHeartRateDisplay(@NonNull GBDevice device);

    /**
     * Indicates whether the device supports getting a stream of live data.
     * This can be live HR, steps etc.
     */
    boolean supportsRealtimeData(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports REM sleep tracking.
     */
    boolean supportsRemSleep(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports Awake sleep tracking.
     */
    boolean supportsAwakeSleep(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports determining a sleep score in a 0-100 range.
     */
    boolean supportsSleepScore(@NonNull final GBDevice device);

    /**
     * An importer for data exports of the vendor app, null if not supported for this device.
     */
    @Nullable
    default VendorDataImporter getVendorDataImporter(@NonNull final GBDevice device) {
        return null;
    }

    HeartRateZonesSpec getHeartRateZonesSpec(@NonNull final GBDevice device);

    /// @see MetricSample
    /// @see #getMetricsSampleProvider(GBDevice, DaoSession)
    @NonNull
    Set<MetricSample.Metric> supportsMetrics(@NonNull GBDevice device);

    /// @see MetricSample
    /// @see #supportsMetrics(GBDevice)
    @Nullable
    GenericMetricSampleProvider getMetricsSampleProvider(@NonNull GBDevice device, @NonNull DaoSession session);
}
