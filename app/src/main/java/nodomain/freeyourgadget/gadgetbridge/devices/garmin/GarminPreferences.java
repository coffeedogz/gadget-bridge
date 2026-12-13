package nodomain.freeyourgadget.gadgetbridge.devices.garmin;

import nodomain.freeyourgadget.gadgetbridge.util.CheckSums;

public class GarminPreferences {
    public static final String PREF_GARMIN_CAPABILITIES = "garmin_capabilities";
    public static final String PREF_GARMIN_INSTALLED_APPS = "garmin_installed_apps";
    public static final String PREF_GARMIN_RFCOMM_FILE_TRANSFER = "garmin_rfcomm_file_transfer";
    public static final String PREF_FEAT_CANNED_MESSAGES = "feat_canned_messages";
    public static final String PREF_FEAT_CONTACTS = "feat_contacts";
    public static final String PREF_AGPS_KNOWN_URLS = "garmin_agps_known_urls";
    public static final String PREF_GARMIN_AGPS_STATUS = "garmin_agps_status_%s";
    public static final String PREF_GARMIN_AGPS_UPDATE_TIME = "garmin_agps_update_time_%s";
    public static final String PREF_GARMIN_AGPS_FOLDER = "garmin_agps_folder";
    public static final String PREF_GARMIN_AGPS_FILENAME = "garmin_agps_filename_%s";
    public static final String PREF_GARMIN_REALTIME_SETTINGS = "garmin_realtime_settings";
    public static final String PREF_GARMIN_SEND_WAYPOINT = "garmin_send_waypoint";
    public static final String PREF_GARMIN_MLR = "garmin_mlr";
    public static final String PREF_GARMIN_PRG_TRANSFER_MLR = "garmin_prg_transfer_mlr";
    public static final String PREF_GARMIN_EXPLORE_SYNC = "garmin_exploresync";
    public static final String PREF_GARMIN_LEGACY_SYNC_FLUSH = "garmin_legacy_sync_flush";
    public static final String PREF_GARMIN_HYDRATION_SUPPORTED = "garmin_hydration_supported";
    public static final String PREF_GARMIN_ECG_SUPPORTED = "garmin_ecg_supported";
    /** How Sleep as Android rings the watch: with find device, or with a wake-up alarm of the watch and its sound. */
    public static final String PREF_GARMIN_SAA_ALARM = "garmin_sleepasandroid_alarm";
    public static final String SAA_ALARM_FIND_DEVICE = "find_device";
    public static final String SAA_ALARM_VIBRATION = "vibration";
    public static final String SAA_ALARM_TONE_AND_VIBRATION = "tone_and_vibration";
    public static final String SAA_ALARM_TONE = "tone";
    /** The time Sleep as Android last asked the watch alarm to ring at, 0 if none. */
    public static final String PREF_GARMIN_SAA_ALARM_TARGET = "garmin_sleepasandroid_alarm_target";
    /** The time of day, in seconds, of the wake-up alarm Gadgetbridge set on the watch, -1 if none. */
    public static final String PREF_GARMIN_SAA_ALARM_TIME = "garmin_sleepasandroid_alarm_time";

    public static String agpsStatus(final String url) {
        return String.format(GarminPreferences.PREF_GARMIN_AGPS_STATUS, CheckSums.md5(url));
    }

    public static String agpsUpdateTime(final String url) {
        return String.format(GarminPreferences.PREF_GARMIN_AGPS_UPDATE_TIME, CheckSums.md5(url));
    }

    public static String agpsFilename(final String url) {
        return String.format(GarminPreferences.PREF_GARMIN_AGPS_FILENAME, CheckSums.md5(url));
    }
}
