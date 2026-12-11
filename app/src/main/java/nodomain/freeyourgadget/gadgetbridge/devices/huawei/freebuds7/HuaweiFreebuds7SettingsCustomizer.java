/*  Copyright (C) 2026 Fabian Pegel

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

import android.content.Intent;
import android.os.Bundle;
import android.os.Parcel;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.ListPreference;
import androidx.preference.SeekBarPreference;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen;
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiFreebudsSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class HuaweiFreebuds7SettingsCustomizer extends HuaweiFreebudsSettingsCustomizer {
    public HuaweiFreebuds7SettingsCustomizer(final GBDevice device) {
        super(device);
    }

    @Override
    public void customizeSettings(final DeviceSpecificSettingsHandler handler, final Prefs prefs, final String rootKey) {
        super.customizeSettings(handler, prefs, rootKey);
        final Preference controls = handler.findPreference(DeviceSpecificSettingsScreen.TOUCH_OPTIONS.getKey());
        if (controls != null) {
            controls.setTitle(R.string.huawei_freebuds7_controls);
            controls.setIcon(R.drawable.ic_tune);
        }
        final Preference phoneFeatures = handler.findPreference(DeviceSpecificSettingsScreen.CALLS_AND_NOTIFICATIONS.getKey());
        if (phoneFeatures != null) {
            phoneFeatures.setTitle(R.string.huawei_freebuds7_phone_features);
            phoneFeatures.setSummary(R.string.pref_header_calls_and_notifications);
        }
        final Preference multipoint = handler.findPreference(DeviceSettingsPreferenceConst.PREF_MULTIPOINT);
        if (multipoint != null) {
            multipoint.setSummary(R.string.huawei_freebuds7_multipoint_summary);
        }
        for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
            if (handler.findPreference(setting.getAvailableKey()) == null
                    && handler.getPreferenceScreen() != null) {
                final Preference availability = new Preference(handler.getContext());
                availability.setKey(setting.getAvailableKey());
                availability.setVisible(false);
                availability.setPersistent(false);
                handler.getPreferenceScreen().addPreference(availability);
            }
            // Keep the base audio-mode listener, which controls ANC visibility.
            if (setting != Freebuds7Setting.AUDIO_MODE) {
                handler.addPreferenceHandlerFor(setting.getPreferenceKey());
            }
        }
        final Preference refresh = handler.findPreference(Freebuds7Setting.PREF_REFRESH);
        if (refresh != null) {
            refresh.setOnPreferenceClickListener(preference -> {
                handler.notifyPreferenceChanged(Freebuds7Setting.PREF_REFRESH);
                return true;
            });
        }
        final Preference upload = handler.findPreference(Freebuds7Tone.PREF_UPLOAD);
        if (upload != null) {
            final var picker = handler.registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) {
                    return;
                }
                final Bundle options = new Bundle();
                options.putBoolean(Freebuds7Tone.INSTALL_OPTION, true);
                handler.getContext().startActivity(new Intent(handler.getContext(), FwAppInstallerActivity.class)
                        .setData(uri).putExtra(GBDevice.EXTRA_DEVICE, handler.getDevice())
                        .putExtra(DeviceService.EXTRA_OPTIONS, options)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            });
            upload.setOnPreferenceClickListener(preference -> {
                picker.launch(new String[]{"audio/wav", "audio/x-wav", "audio/wave"});
                return true;
            });
        }
        final Preference defaultTone = handler.findPreference(Freebuds7Tone.PREF_DEFAULT);
        if (defaultTone != null) {
            defaultTone.setOnPreferenceClickListener(preference -> {
                handler.notifyPreferenceChanged(Freebuds7Tone.PREF_DEFAULT);
                return true;
            });
        }
        for (int id = Freebuds7Equalizer.FIRST_CUSTOM_ID; id <= Freebuds7Equalizer.LAST_CUSTOM_ID; id++) {
            final String deleteKey = Freebuds7Equalizer.preferenceKey(id, "delete");
            final Preference delete = handler.findPreference(deleteKey);
            if (delete != null) {
                delete.setOnPreferenceClickListener(preference -> {
                    new AlertDialog.Builder(handler.getContext())
                            .setMessage(R.string.huawei_freebuds7_eq_delete_confirm)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(R.string.delete, (dialog, which) -> handler.notifyPreferenceChanged(deleteKey))
                            .show();
                    return true;
                });
            }
            final String key = Freebuds7Equalizer.preferenceKey(id, "apply");
            final Preference apply = handler.findPreference(key);
            if (apply != null) {
                apply.setOnPreferenceClickListener(preference -> {
                    handler.notifyPreferenceChanged(key);
                    return true;
                });
            }
        }
        updateAvailability(handler);
    }

    @Override
    public void onPreferenceChange(final Preference preference, final DeviceSpecificSettingsHandler handler) {
        super.onPreferenceChange(preference, handler);
        updateAvailability(handler);
    }

    @Override
    public void onDeviceChanged(final DeviceSpecificSettingsHandler handler) {
        updateAvailability(handler);
    }

    private void updateAvailability(final DeviceSpecificSettingsHandler handler) {
        final Prefs prefs = GBApplication.getDevicePrefs(handler.getDevice());
        final boolean ready = handler.getDevice().isInitialized() && !handler.getDevice().isBusy();
        final Preference refresh = handler.findPreference(Freebuds7Setting.PREF_REFRESH);
        if (refresh != null) {
            refresh.setEnabled(ready);
        }
        for (final String key : new String[]{Freebuds7Tone.PREF_UPLOAD, Freebuds7Tone.PREF_DEFAULT}) {
            final Preference preference = handler.findPreference(key);
            if (preference != null) {
                preference.setEnabled(ready && prefs.getBoolean(Freebuds7Setting.CASE_OPEN_SOUND.getAvailableKey(), false));
            }
        }
        for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
            final Preference preference = handler.findPreference(setting.getPreferenceKey());
            if (preference != null) {
                preference.setEnabled(ready && prefs.getBoolean(setting.getAvailableKey(), false));
            }
        }
        final Preference anc = handler.findPreference(Freebuds7Setting.ANC_LEVEL.getPreferenceKey());
        if (anc != null) {
            anc.setVisible("anc".equals(prefs.getString(Freebuds7Setting.AUDIO_MODE.getPreferenceKey(), "off")));
        }
        final ListPreference presetPreference = handler.findPreference(Freebuds7Setting.EQUALIZER_PRESET.getPreferenceKey());
        if (presetPreference != null) {
            final List<CharSequence> entries = new ArrayList<>(Arrays.asList(handler.getContext().getResources()
                    .getStringArray(R.array.huawei_freebuds7_equalizer_preset_names)));
            final List<CharSequence> values = new ArrayList<>(Arrays.asList(handler.getContext().getResources()
                    .getStringArray(R.array.huawei_freebuds7_equalizer_preset_values)));
            for (int id = Freebuds7Equalizer.FIRST_CUSTOM_ID; id <= Freebuds7Equalizer.LAST_CUSTOM_ID; id++) {
                if (prefs.getBoolean(Freebuds7Equalizer.preferenceKey(id, "exists"), false)) {
                    entries.add(prefs.getString(Freebuds7Equalizer.preferenceKey(id, "name"), "EQ " + (id - 99)));
                    values.add(Integer.toString(id));
                }
            }
            presetPreference.setEntries(entries.toArray(new CharSequence[0]));
            presetPreference.setEntryValues(values.toArray(new CharSequence[0]));
        }
        for (int id = Freebuds7Equalizer.FIRST_CUSTOM_ID; id <= Freebuds7Equalizer.LAST_CUSTOM_ID; id++) {
            final Preference delete = handler.findPreference(Freebuds7Equalizer.preferenceKey(id, "delete"));
            if (delete != null) {
                delete.setEnabled(ready && prefs.getBoolean(Freebuds7Setting.EQUALIZER_PRESET.getAvailableKey(), false)
                        && prefs.getBoolean(Freebuds7Equalizer.preferenceKey(id, "exists"), false));
            }
            final Preference apply = handler.findPreference(Freebuds7Equalizer.preferenceKey(id, "apply"));
            if (apply != null) {
                apply.setEnabled(ready && prefs.getBoolean(Freebuds7Setting.EQUALIZER_PRESET.getAvailableKey(), false));
            }
            for (int band = 0; band < Freebuds7Equalizer.BAND_COUNT; band++) {
                final SeekBarPreference preference = handler.findPreference(Freebuds7Equalizer.preferenceKey(id, "band_" + band));
                if (preference != null) {
                    preference.setSummary(String.format(Locale.getDefault(), "%+.1f dB", preference.getValue() / 5.0));
                }
            }
        }
    }

    public static final Creator<HuaweiFreebuds7SettingsCustomizer> CREATOR = new Creator<>() {
        @Override
        public HuaweiFreebuds7SettingsCustomizer createFromParcel(final Parcel in) {
            return new HuaweiFreebuds7SettingsCustomizer(in.readParcelable(HuaweiFreebuds7SettingsCustomizer.class.getClassLoader()));
        }

        @Override
        public HuaweiFreebuds7SettingsCustomizer[] newArray(final int size) {
            return new HuaweiFreebuds7SettingsCustomizer[size];
        }
    };
}
