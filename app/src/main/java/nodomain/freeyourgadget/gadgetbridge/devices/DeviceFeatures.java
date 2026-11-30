package nodomain.freeyourgadget.gadgetbridge.devices;

import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.capabilities.HeartRateCapability;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.BarcodeFormat;
import nodomain.freeyourgadget.gadgetbridge.capabilities.password.PasswordCapabilityImpl;
import nodomain.freeyourgadget.gadgetbridge.capabilities.widgets.WidgetManager;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.AbstractNotificationPattern;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig;
import nodomain.freeyourgadget.gadgetbridge.model.workouts.spec.WorkoutTemplateSpec;

/**
 * What a device can do for the user beyond health data: alarms, reminders, notifications and calls, weather, music,
 * find device, world clocks, contacts, vibration and LED patterns, battery, loyalty cards and the like.
 */
public interface DeviceFeatures {
    @Nullable
    Class<? extends Activity> getCalibrationActivity();

    /**
     * Whether the device supports fetching debug logs.
     */
    boolean supportsDebugLogs(@NonNull final GBDevice device);

    /**
     * Returns true if this device/coordinator supports taking screenshots.
     *
     * @return
     */
    boolean supportsScreenshots(@NonNull final GBDevice device);

    /**
     * Returns the number of alarms this device/coordinator supports
     * Shall return 0 also if it is not possible to set alarms via
     * protocol, but only on the smart device itself.
     *
     * @return
     */
    int getAlarmSlotCount(@NonNull final GBDevice device);

    /**
     * Returns true if this device/coordinator supports an alarm with smart wakeup for the current position
     * @param alarmPosition Position of the alarm
     */
    boolean supportsSmartWakeup(@NonNull final GBDevice device, int alarmPosition);

    /**
     * Returns true if the smart alarm at the specified position supports setting an interval for this device/coordinator
     * @param alarmPosition Position of the alarm
     */
    boolean supportsSmartWakeupInterval(@NonNull final GBDevice device, int alarmPosition);

    /**
     * Returns the maximum smart wakeup interval in minutes supported by this device.
     * Defaults to 255. Override to restrict (e.g. Scanwatch supports 0-60).
     */
    int getSmartWakeupMaxInterval(@NonNull GBDevice device);

    /**
     * Returns an optional human-readable description explaining how smart wakeup works on this
     * device, or {@code null} if no description should be shown.
     */
    @Nullable
    String getSmartWakeupDescription(@NonNull GBDevice device);

    /**
     * Returns true if the alarm at the specified position *must* be a smart alarm for this device/coordinator
     * @param alarmPosition Position of the alarm
     * @return True if it must be a smart alarm, false otherwise
     */
    boolean forcedSmartWakeup(@NonNull final GBDevice device, int alarmPosition);

    /**
     * Returns true if this device/coordinator supports alarm snoozing
     * @return
     */
    boolean supportsAlarmSnoozing(@NonNull final GBDevice device);

    /**
     * Returns true if this device/coordinator supports alarm titles
     * @return
     */
    boolean supportsAlarmTitle(@NonNull final GBDevice device);

    /**
     * Returns the character limit for the alarm title, negative if no limit.
     * @return
     */
    int getAlarmTitleLimit(@NonNull final GBDevice device);

    /**
     * Returns true if this device/coordinator supports alarm descriptions
     * @return
     */
    boolean supportsAlarmDescription(@NonNull final GBDevice device);

    boolean supportsAlarmSounds(@NonNull final GBDevice device);

    boolean supportsAlarmBacklight(@NonNull final GBDevice device);

    boolean supportsAlarmTitlePresets(@NonNull final GBDevice device);

    @NonNull
    List<Alarm.ALARM_LABEL> getAlarmTitlePresets(@NonNull final GBDevice device);

    /**
     * Indicates whether the device has some kind of calendar we can sync to.
     * Also used for generated sunrise/sunset events
     */
    boolean supportsCalendarEvents(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports current weather and/or weather
     * forecast display.
     */
    boolean supportsWeather(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports being found by vibrating,
     * making some sound or lighting up
     */
    boolean supportsFindDevice(@NonNull final GBDevice device);

    /**
     * Indicates whether the "find device" function can be sent to a single
     * earbud, so that the user can choose between each or both of them.
     */
    default boolean supportsFindDevicePerEarbud(@NonNull final GBDevice device) {
        return false;
    }

    /**
     * Indicates whether the device supports displaying music information
     * like artist, title, album, play state etc.
     */
    boolean supportsMusicInfo(@NonNull final GBDevice device);

    /**
     * Indicates whether the device support provides a GallerySource to manage photos and videos on the device.
     */
    default boolean supportsGallery(@NonNull final GBDevice device) {
        return false;
    }

    /**
     * Indicates whether the device supports features required by Sleep As Android
     */
    boolean supportsSleepAsAndroid(@NonNull final GBDevice device);

    /**
     * Indicates the maximum reminder message length.
     */
    int getMaximumReminderMessageLength();

    /**
     * Indicates the maximum number of reminder slots available in the device.
     */
    int getReminderSlotCount(@NonNull final GBDevice device);

    /**
     * Indicates whether reminders have a time of day.
     */
    boolean getRemindersHaveTime();

    /**
     * Indicates whether some reminder slots are used for calendar events.
     */
    boolean getReserveReminderSlotsForCalendar();

    /**
     * Indicates the maximum number of canned replies available in the device.
     */
    int getCannedRepliesSlotCount(@NonNull final GBDevice device);

    /**
     * Indicates the maximum number of slots available for world clocks in the device.
     */
    int getWorldClocksSlotCount();

    /**
     * Indicates the maximum label length for a world clock in the device.
     */
    int getWorldClocksLabelLength();

    /**
     * Indicates whether the device supports disabled world clocks that can be enabled through
     * a menu on the device.
     */
    boolean supportsDisabledWorldClocks(@NonNull final GBDevice device);

    /**
     * Indicates whether the device supports recording and syncing audio recordings.
     */
    boolean supportsAudioRecordings(@NonNull final GBDevice device);

    /**
     * Indicates the maximum number of slots available for contacts in the device.
     */
    int getContactsSlotCount(@NonNull final GBDevice device);

    /**
     * Indicates whether the device has an LED which supports custom colors
     */
    boolean supportsLedColor(@NonNull final GBDevice device);

    /**
     * Indicates whether the device's led supports any RGB color,
     * or only preset colors
     */
    boolean supportsRgbLedColor(@NonNull final GBDevice device);

    /**
     * Returns the preset colors supported by the device, if any, in ARGB, with alpha = 255
     */
    @NonNull
    int[] getColorPresets();

    /**
     * Indicates whether the device supports Unicode emojis.
     */
    boolean supportsUnicodeEmojis(@NonNull final GBDevice device);

    /**
     * Returns the set of supported sleep as Android features
      * @return Set
     */
    @NonNull
    Set<SleepAsAndroidFeature> getSleepAsAndroidFeatures(@NonNull final GBDevice device);

    /**
     * The workout template capabilities of this device: sports, step types, durations, targets
     * and fields.
     */
    @Nullable
    default WorkoutTemplateSpec getWorkoutTemplateSpec(@NonNull final GBDevice device) {
        return null;
    }

    /**
     *
     * Multiple battery support: Indicates how many batteries the device has.
     * 1 is default, 3 is maximum at the moment (as per UI layout)
     * 0 will disable the battery from the UI
     */
    int getBatteryCount(@NonNull final GBDevice device);

    @NonNull
    BatteryConfig[] getBatteryConfig(@NonNull final GBDevice device);

    /**
     * Returns true if the device battery level is reported by the OS (usually for headsets)
     */
    boolean supportsOSBatteryLevel(@NonNull final GBDevice device);

    boolean supportsPowerOff(@NonNull final GBDevice device);

    /**
     * @deprecated prefer to use {@link nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.components.PasswordComponentKt}
     */
    @Deprecated
    @NonNull
    PasswordCapabilityImpl.Mode getPasswordCapability();

    @NonNull
    List<HeartRateCapability.MeasurementInterval> getHeartRateMeasurementIntervals();

    /**
     * Whether the device supports screens with configurable widgets.
     */
    boolean supportsWidgets(@NonNull final GBDevice device);

    /**
     * Gets the {@link WidgetManager} for this device. Must not be null if supportsWidgets is true.
     * <p/>
     * Not to be confused with {@link DeviceCoordinator#getWidgetsProvider()}, which lets this coordinator
     * declare its own dashboard widgets.
     */
    @Nullable
    WidgetManager getWidgetManager(@NonNull final GBDevice device);

    boolean supportsNavigation(@NonNull final GBDevice device);

    boolean supportsAppNotifications(@NonNull final GBDevice device);

    /**
     * Returns true if the device supports receiving phone call notifications.
     */
    boolean supportsPhoneCalls(@NonNull final GBDevice device);

    /**
     * Returns true if the device supports controlling calls on the phone (accept/reject/end).
     */
    boolean supportsCallControl(@NonNull final GBDevice device);

    /**
     * Returns true if the device has features that need network access from the phone.
     */
    boolean supportsInternetAccess(@NonNull final GBDevice device);

    /**
     * Returns true if the device can reply to a call with an SMS.
     */
    boolean supportsSmsReply(@NonNull final GBDevice device);

    /**
     * Returns true if the device can change the phone's silent mode / do not disturb.
     */
    boolean supportsPhoneSilentMode(@NonNull final GBDevice device);

    /**
     * Returns true if the device can receive the real-time GPS location of the phone.
     */
    boolean supportsGpsSharing(@NonNull final GBDevice device);

    /**
     * Whether the device supports a variety of vibration patterns for notifications.
     */
    boolean supportsNotificationVibrationPatterns(@NonNull final GBDevice device);

    /**
     * Whether the device supports a variety of vibration pattern repetitions for notifications.
     */
    boolean supportsNotificationVibrationRepetitionPatterns(@NonNull final GBDevice device);

    boolean supportsCustomVibrationPatterns(@NonNull final GBDevice device);

    int getVibrationPresetNameRes(final int presetId);

    boolean isProtectedVibrationPatternId(final int id);

    /**
     * Whether the device supports a variety of LED patterns for notifications.
     */
    boolean supportsNotificationLedPatterns(@NonNull final GBDevice device);

    /**
     * What vibration pattern repetitions for notifications are supported by the device.
     */
    @NonNull
     AbstractNotificationPattern[] getNotificationVibrationPatterns();

    /**
     * What vibration pattern repetitions for notifications are supported by the device.
     * Technote: this is not an int or a range because some devices (e.g. Wena 3) only allow
     * a very specific set of value combinations here.
     */
    @NonNull
    AbstractNotificationPattern[] getNotificationVibrationRepetitionPatterns();

    /**
     * What LED patterns for notifications are supported by the device.
     */
    @NonNull
    AbstractNotificationPattern[] getNotificationLedPatterns();

    @NonNull
    Set<BarcodeFormat> getSupportedBarcodeFormats(@NonNull final GBDevice device);

    boolean supportsLoyaltyCards(@NonNull final GBDevice device);

    /**
     * Whether the device can request a sync of loyalty cards.
     */
    boolean supportsLoyaltyCardsSyncRequest(@NonNull final GBDevice device);
}
