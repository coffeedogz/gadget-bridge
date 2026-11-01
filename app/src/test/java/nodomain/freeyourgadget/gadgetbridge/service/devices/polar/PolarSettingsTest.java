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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.content.Context;
import android.content.SharedPreferences;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarPreferencesProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarSettingsProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarUserProto;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.DevicePrefs;

public class PolarSettingsTest extends TestBase {
    /** /U/0/S/UDEVSET.BPB as written by Polar Flow after enabling smart notifications */
    private static final String UDEVSET =
            "0a221801200138004001480050035802680178028a010a08011001100210031004900102120c08011208080a10001800"
            + "20001a0a0a0808001000180020002a0e0a0c0801120808001001180020004a20080110011a1608011208081610001800"
            + "20001a080807100018002000280130015a19080012150a0708d00f100118011208080010001800200018018a011a0a15"
            + "0a0708ea0f100a1819120808011000180020001801109f389201020800a20118080012140a0808161000180020001208"
            + "0807100018002000aa01260a24080112140a080816100018002000120808071000180020001a0a0a0808161000180020"
            + "00b2010e0a0c080110011800200128003000c201050d0000c040ca01020801d201020801aa06160a0708ea0f100a1813"
            + "12090815101c182520cb021801";

    private SharedPreferences prefs() {
        final SharedPreferences prefs = getContext().getSharedPreferences("polar_settings_test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        return prefs;
    }

    private static PolarSettingsProto.PbUserDeviceSettings withoutVolatile(final PolarSettingsProto.PbUserDeviceSettings settings) {
        return settings.toBuilder().clearLastModified().clearDaylightSaving().build();
    }

    @Test
    public void importThenApplyKeepsWatchSettings() throws Exception {
        final PolarSettingsProto.PbUserDeviceSettings watch = PolarSettingsProto.PbUserDeviceSettings.parseFrom(GB.hexStringToByteArray(UDEVSET));
        final SharedPreferences prefs = prefs();
        final SharedPreferences.Editor editor = prefs.edit();
        PolarSettings.importDeviceSettings(watch, editor);
        editor.commit();

        assertEquals(true, prefs.getBoolean(PolarSettings.PREF_WATCH_NOTIFICATIONS, false));
        assertEquals("off", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, null));
        assertEquals("22:00", prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_START, null));
        assertEquals("always", prefs.getString(PolarSettings.PREF_CONTINUOUS_HR, null));

        final PolarSettingsProto.PbUserDeviceSettings applied = PolarSettings.applyDeviceSettings(watch, new DevicePrefs(prefs, null));
        // at most the daylight saving switch and the modification time may change
        final PolarSettingsProto.PbUserDeviceSettings result = applied != null ? applied : watch;
        assertEquals(withoutVolatile(watch), withoutVolatile(result));
    }

    @Test
    public void applyChangesOnlyWhatChanged() throws Exception {
        final PolarSettingsProto.PbUserDeviceSettings watch = PolarSettingsProto.PbUserDeviceSettings.parseFrom(GB.hexStringToByteArray(UDEVSET));
        final SharedPreferences prefs = prefs();
        final SharedPreferences.Editor editor = prefs.edit();
        PolarSettings.importDeviceSettings(watch, editor);
        editor.putString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "scheduled");
        editor.putString(PolarSettings.PREF_CONTINUOUS_HR, "night");
        editor.commit();

        final PolarSettingsProto.PbUserDeviceSettings applied = PolarSettings.applyDeviceSettings(watch, new DevicePrefs(prefs, null));
        assertNotNull(applied);
        assertEquals(PolarSettingsProto.PbUserDeviceDoNotDisturbSettings_v2.PbDoNotDisturbState.TIMED,
                applied.getDoNotDisturbSettingsV2().getState());
        assertEquals(PolarSettingsProto.PbAutomaticMeasurementSettings.PbAutomaticMeasurementState.INTELLIGENT_TIMED,
                applied.getAutomaticMeasurementSettings().getAutomaticOhrMeasurement().getState());
        assertEquals(watch.getGeneralSettings(), applied.getGeneralSettings());
        assertEquals(watch.getSmartWatchNotificationSettings(), applied.getSmartWatchNotificationSettings());
        // unknown fields survive the round trip
        assertEquals(watch.getGnssSettings(), applied.getGnssSettings());
    }

    @Test
    public void unsetProfileValuesAreNotWritten() {
        final PolarUserProto.PbUserPhysData watch = PolarUserProto.PbUserPhysData.newBuilder()
                .setHeight(PolarUserProto.PbUserHeight.newBuilder().setValue(190))
                .setWeight(PolarUserProto.PbUserWeight.newBuilder().setValue(80))
                .setSleepGoal(PolarUserProto.PbSleepGoal.newBuilder().setSleepGoalMinutes(480))
                .build();
        final Prefs userPrefs = GBApplication.getPrefs();
        final SharedPreferences prefs = userPrefs.getPreferences();
        prefs.edit()
                .remove(ActivityUser.PREF_USER_DATE_OF_BIRTH)
                .remove(ActivityUser.PREF_USER_GENDER)
                .remove(ActivityUser.PREF_USER_HEIGHT_CM)
                .remove(ActivityUser.PREF_USER_WEIGHT_KG)
                .remove(ActivityUser.PREF_USER_SLEEP_DURATION_MINUTES)
                .commit();
        assertNull(PolarSettings.applyUserProfile(watch, new ActivityUser(), userPrefs));

        prefs.edit().putString(ActivityUser.PREF_USER_HEIGHT_CM, "185").commit();
        final PolarUserProto.PbUserPhysData applied = PolarSettings.applyUserProfile(watch, new ActivityUser(), userPrefs);
        prefs.edit().remove(ActivityUser.PREF_USER_HEIGHT_CM).commit();
        assertNotNull(applied);
        assertEquals(185, applied.getHeight().getValue(), 0);
        assertEquals(80, applied.getWeight().getValue(), 0);
        assertEquals(480, applied.getSleepGoal().getSleepGoalMinutes());
    }

    private static nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm(final int repetition) {
        final nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm = new nodomain.freeyourgadget.gadgetbridge.entities.Alarm();
        alarm.setEnabled(true);
        alarm.setRepetition(repetition);
        alarm.setHour(6);
        alarm.setMinute(45);
        return alarm;
    }

    @Test
    public void alarmDaysAreWidenedToWhatTheWatchKnows() {
        final PolarSettingsProto.PbUserDeviceSettings watch = PolarSettingsProto.PbUserDeviceSettings.getDefaultInstance();

        final PolarSettingsProto.PbUserDeviceAlarmSettings once = PolarSettings.applyAlarm(watch, alarm(nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_ONCE)).getAlarmSettings();
        assertEquals(PolarSettingsProto.PbUserDeviceAlarmSettings.PbAlarmMode.ALARM_MODE_ONCE, once.getAlarmMode());
        assertEquals(6, once.getAlarmTime().getHour());
        assertEquals(45, once.getAlarmTime().getMinute());

        assertEquals(PolarSettingsProto.PbUserDeviceAlarmSettings.PbAlarmMode.ALARM_MODE_MON_TO_FRI,
                PolarSettings.applyAlarm(watch, alarm(nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_TUE)).getAlarmSettings().getAlarmMode());
        assertEquals(PolarSettingsProto.PbUserDeviceAlarmSettings.PbAlarmMode.ALARM_MODE_EVERY_DAY,
                PolarSettings.applyAlarm(watch, alarm(nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_SAT)).getAlarmSettings().getAlarmMode());
        assertEquals(PolarSettingsProto.PbUserDeviceAlarmSettings.PbAlarmMode.ALARM_MODE_OFF,
                PolarSettings.applyAlarm(watch, null).getAlarmSettings().getAlarmMode());
    }

    @Test
    public void satellitesAndMusicControlsAreApplied() throws Exception {
        final PolarSettingsProto.PbUserDeviceSettings watch = PolarSettingsProto.PbUserDeviceSettings.parseFrom(GB.hexStringToByteArray(UDEVSET)).toBuilder()
                .setGnssSettings(PolarSettingsProto.PbGnssSettings.newBuilder().setSatelliteSystemSettings(
                        PolarSettingsProto.PbSatelliteSystemSettings.newBuilder().setGpsEnabled(true).setGlonassEnabled(true).setSbasEnabled(true)))
                .build();
        final SharedPreferences prefs = prefs();
        final SharedPreferences.Editor editor = prefs.edit();
        PolarSettings.importDeviceSettings(watch, editor);
        editor.commit();
        assertEquals("gps_glonass", prefs.getString(PolarSettings.PREF_SATELLITES, null));

        prefs.edit().putString(PolarSettings.PREF_SATELLITES, "gps_galileo")
                .putString(PolarSettings.PREF_MEDIA_CONTROLS, "ALWAYS_ON").commit();
        final PolarSettingsProto.PbUserDeviceSettings applied = PolarSettings.applyDeviceSettings(watch, new DevicePrefs(prefs, null));

        assertNotNull(applied);
        final PolarSettingsProto.PbSatelliteSystemSettings satellites = applied.getGnssSettings().getSatelliteSystemSettings();
        assertEquals(true, satellites.getGpsEnabled());
        assertEquals(false, satellites.getGlonassEnabled());
        assertEquals(true, satellites.getGalileoEnabled());
        assertEquals(true, satellites.getSbasEnabled());
        assertEquals(PolarSettingsProto.PbMediaControlSettings.PbMediaControlMode.ALWAYS_ON, applied.getMediaControlSettings().getMode());
    }

    @Test
    public void dateFormatAndFirstDayAreImportedAndApplied() {
        final PolarPreferencesProto.PbGeneralPreferences watch = PolarPreferencesProto.PbGeneralPreferences.newBuilder()
                .setLocalizationPreferences(PolarPreferencesProto.PbLocalizationPreferences.newBuilder()
                        .setTimeFormat(PolarPreferencesProto.PbTimeFormat.TIME_FORMAT_24H)
                        .setUnitSystem(PolarPreferencesProto.PbUnitSystem.METRIC)
                        .setDateFormat(PolarPreferencesProto.PbDateFormat.DD_MM_YYYY)
                        .setDateFormatSeparator(PolarPreferencesProto.PbDateFormatSeparator.DOT)
                        .setFirstdayOfWeek(PolarPreferencesProto.PbStartDayOfWeek.MONDAY))
                .build();
        final SharedPreferences prefs = prefs();
        final SharedPreferences.Editor editor = prefs.edit();
        PolarSettings.importGeneralPreferences(watch, editor);
        editor.putString(DeviceSettingsPreferenceConst.PREF_TIMEFORMAT, "24h");
        editor.commit();
        assertEquals("DD_MM_YYYY", prefs.getString(PolarSettings.PREF_DATE_FORMAT, null));
        assertNull(PolarSettings.applyGeneralPreferences(watch, new DevicePrefs(prefs, null),
                nodomain.freeyourgadget.gadgetbridge.model.DistanceUnit.METRIC));

        prefs.edit().putString(PolarSettings.PREF_DATE_FORMAT, "YYYY_MM_DD")
                .putString(PolarSettings.PREF_FIRST_DAY_OF_WEEK, "SUNDAY").commit();
        final PolarPreferencesProto.PbGeneralPreferences applied = PolarSettings.applyGeneralPreferences(watch, new DevicePrefs(prefs, null),
                nodomain.freeyourgadget.gadgetbridge.model.DistanceUnit.METRIC);

        assertNotNull(applied);
        assertEquals(PolarPreferencesProto.PbDateFormat.YYYY_MM_DD, applied.getLocalizationPreferences().getDateFormat());
        assertEquals(PolarPreferencesProto.PbStartDayOfWeek.SUNDAY, applied.getLocalizationPreferences().getFirstdayOfWeek());
        assertEquals(PolarPreferencesProto.PbDateFormatSeparator.DOT, applied.getLocalizationPreferences().getDateFormatSeparator());
    }
}
