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

package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.annotation.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Setting;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Multipoint;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Equalizer;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Tone;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils;
import nodomain.freeyourgadget.gadgetbridge.util.UriHelper;

public class HuaweiFreebuds7Support extends HuaweiFreebudsSupport {
    private static final Logger LOG = LoggerFactory.getLogger(HuaweiFreebuds7Support.class);
    private static final long READBACK_TIMEOUT_MS = 8000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    // These maps are confined to the main looper, including incoming Bluetooth responses.
    private final Map<Freebuds7Setting, Integer> confirmed = new EnumMap<>(Freebuds7Setting.class);
    private final Map<Freebuds7Setting, Runnable> pending = new EnumMap<>(Freebuds7Setting.class);
    private final Map<Freebuds7Setting, HuaweiPacket> confirmedPackets = new EnumMap<>(Freebuds7Setting.class);
    private final Map<Freebuds7Setting, Integer> requestedValues = new EnumMap<>(Freebuds7Setting.class);
    private Set<String> pendingRefreshQueries;
    private final Runnable refreshTimeout = () -> finishSettingsRefresh(false);
    private Integer pendingDeletedPreset;
    private SettingsListener settingsListener;
    private HuaweiFreebuds7Multipoint multipoint;
    private volatile HuaweiFreebuds7ToneTransfer toneTransfer;
    private Object toneLoadToken;
    private volatile boolean disposed;

    @Override
    protected void initializeDeviceConfigure() {
        handler.post(() -> {
            disposed = false;
            finishSettingsRefresh(false);
            cancelToneTransfer();
            if (settingsListener != null) {
                getSupportProvider().removeInProgressRequests(settingsListener);
            }
            for (final Runnable timeout : pending.values()) {
                handler.removeCallbacks(timeout);
            }
            pending.clear();
            requestedValues.clear();
            confirmed.clear();
            confirmedPackets.clear();
            pendingDeletedPreset = null;
            if (multipoint != null) {
                multipoint.dispose();
            }
            multipoint = new HuaweiFreebuds7Multipoint(this, enabled -> writeSetting(Freebuds7Setting.MULTIPOINT, enabled));
            settingsListener = new SettingsListener();
            getSupportProvider().addInProgressRequest(settingsListener);
            refreshSettings(false);
        });
    }

    private void refreshSettings(final boolean notifyUser) {
        if (disposed || toneTransfer != null || pendingRefreshQueries != null) {
            return;
        }
        if (notifyUser) {
            if (!getDevice().isInitialized() || getDevice().isBusy() || !pending.isEmpty()) {
                GB.toast(getContext(), R.string.huawei_freebuds7_refresh_failed, Toast.LENGTH_LONG, GB.WARN);
                return;
            }
            pendingRefreshQueries = new HashSet<>();
            getDevice().setBusyTask(R.string.huawei_freebuds7_refresh_started, getContext());
            getDevice().sendDeviceUpdateIntent(getContext());
            GB.toast(getContext(), R.string.huawei_freebuds7_refresh_started, Toast.LENGTH_SHORT, GB.INFO);
        }
        final GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();
        final Set<String> queries = new HashSet<>();
        int delay = 0;
        for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
            event.withPreference(setting.getAvailableKey(), false);
            if (queries.add(setting.getQueryKey())) {
                if (pendingRefreshQueries != null) {
                    pendingRefreshQueries.add(setting.getQueryKey());
                }
                handler.postDelayed(() -> query(setting), delay);
                delay += 100;
            }
        }
        evaluateGBDeviceEvent(event);
        if (notifyUser) {
            handler.postDelayed(refreshTimeout, delay + READBACK_TIMEOUT_MS);
        }
    }

    private void finishSettingsRefresh(final boolean success) {
        if (pendingRefreshQueries == null) {
            return;
        }
        if (!success) {
            LOG.warn("FreeBuds 7 settings refresh incomplete: {}", pendingRefreshQueries);
        }
        pendingRefreshQueries = null;
        handler.removeCallbacks(refreshTimeout);
        getDevice().unsetBusyTask();
        getDevice().sendDeviceUpdateIntent(getContext());
        GB.toast(getContext(), success ? R.string.huawei_freebuds7_refresh_complete
                : R.string.huawei_freebuds7_refresh_failed, Toast.LENGTH_SHORT, success ? GB.INFO : GB.WARN);
    }

    private void query(final Freebuds7Setting setting) {
        if (disposed || toneTransfer != null) {
            return;
        }
        try {
            send(setting.query(getSupportProvider().getParamsProvider()));
        } catch (final IOException e) {
            LOG.warn("Failed to read FreeBuds 7 setting {}", setting, e);
            finishSettingsRefresh(false);
        }
    }

    void send(final HuaweiPacket packet) throws IOException {
        new Request(getSupportProvider()) {
            {
                serviceId = packet.serviceId;
                commandId = packet.commandId;
                sendingPacket = packet;
                addToResponse = false;
            }
        }.doPerform();
    }

    @Override
    public void onSendConfiguration(final String config) {
        if (Freebuds7Tone.PREF_DEFAULT.equals(config)) {
            handler.post(() -> startToneTransfer(null));
            return;
        }
        if (Freebuds7Setting.PREF_REFRESH.equals(config)) {
            handler.post(() -> refreshSettings(true));
            return;
        }
        for (int id = Freebuds7Equalizer.FIRST_CUSTOM_ID; id <= Freebuds7Equalizer.LAST_CUSTOM_ID; id++) {
            if (Freebuds7Equalizer.preferenceKey(id, "delete").equals(config)) {
                final int slot = id;
                handler.post(() -> deleteEqualizer(slot));
                return;
            }
            if (Freebuds7Equalizer.preferenceKey(id, "apply").equals(config)) {
                final int slot = id;
                handler.post(() -> writeEqualizer(slot));
                return;
            }
        }
        for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
            if (setting.getPreferenceKey().equals(config)) {
                final Object value = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress())
                        .getAll().get(config);
                handler.post(() -> writeSetting(setting, value));
                return;
            }
        }
        super.onSendConfiguration(config);
    }

    private void writeSetting(final Freebuds7Setting setting, final Object preferenceValue) {
        if (getDevice().isBusy() || !confirmed.containsKey(setting) || pending.containsKey(setting)) {
            restoreSetting(setting);
            return;
        }
        try {
            final int requested = setting.fromPreference(preferenceValue);
            writeAndRead(setting, requested, setting.write(getSupportProvider().getParamsProvider(), requested,
                    confirmedPackets.get(setting)));
        } catch (final IOException | IllegalArgumentException e) {
            restoreSetting(setting);
            GB.toast(getContext(), R.string.huawei_freebuds7_setting_unconfirmed, Toast.LENGTH_LONG, GB.WARN);
            LOG.warn("Failed to write FreeBuds 7 setting {}", setting, e);
        }
    }

    private void writeAndRead(final Freebuds7Setting setting, final int requested, final HuaweiPacket packet) throws IOException {
        final Runnable timeout = () -> {
            pending.remove(setting);
            requestedValues.remove(setting);
            if (setting == Freebuds7Setting.EQUALIZER_PRESET) {
                pendingDeletedPreset = null;
            }
            restoreSetting(setting);
            GB.toast(getContext(), R.string.huawei_freebuds7_setting_unconfirmed, Toast.LENGTH_LONG, GB.WARN);
        };
        send(packet);
        pending.put(setting, timeout);
        requestedValues.put(setting, requested);
        evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences(setting.getAvailableKey(), false));
        handler.postDelayed(() -> query(setting), 250);
        handler.postDelayed(timeout, READBACK_TIMEOUT_MS);
    }

    private void writeEqualizer(final int id) {
        final Freebuds7Setting setting = Freebuds7Setting.EQUALIZER_PRESET;
        if (getDevice().isBusy() || !confirmed.containsKey(setting) || pending.containsKey(setting)) {
            return;
        }
        try {
            final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
            final byte[] gains = new byte[Freebuds7Equalizer.BAND_COUNT];
            for (int band = 0; band < gains.length; band++) {
                final int value = prefs.getInt(Freebuds7Equalizer.preferenceKey(id, "band_" + band), 0);
                if (value < -30 || value > 30) {
                    throw new IllegalArgumentException("Invalid equalizer gain");
                }
                gains[band] = (byte) value;
            }
            final String name = prefs.getString(Freebuds7Equalizer.preferenceKey(id, "name"), "EQ " + (id - 99));
            writeAndRead(setting, id, Freebuds7Equalizer.writePreset(getSupportProvider().getParamsProvider(),
                    new Freebuds7Equalizer.Preset(id, name, gains)));
        } catch (final IOException | IllegalArgumentException e) {
            GB.toast(getContext(), R.string.huawei_freebuds7_invalid_equalizer, Toast.LENGTH_LONG, GB.WARN);
            LOG.warn("Failed to write FreeBuds 7 equalizer", e);
        }
    }

    private void deleteEqualizer(final int id) {
        final Freebuds7Setting setting = Freebuds7Setting.EQUALIZER_PRESET;
        if (getDevice().isBusy() || !confirmed.containsKey(setting) || pending.containsKey(setting)) {
            return;
        }
        try {
            for (final Freebuds7Equalizer.Preset preset : Freebuds7Equalizer.readPresets(confirmedPackets.get(setting))) {
                if (preset.id() == id) {
                    pendingDeletedPreset = id;
                    final int selected = confirmed.get(setting);
                    writeAndRead(setting, selected == id ? 5 : selected,
                            Freebuds7Equalizer.deletePreset(getSupportProvider().getParamsProvider(), preset));
                    return;
                }
            }
        } catch (final HuaweiPacket.ParseException | IOException | IllegalArgumentException e) {
            pendingDeletedPreset = null;
            LOG.warn("Failed to delete FreeBuds 7 equalizer preset", e);
            GB.toast(getContext(), R.string.huawei_freebuds7_setting_unconfirmed, Toast.LENGTH_LONG, GB.WARN);
        }
    }

    private void restoreSetting(final Freebuds7Setting setting) {
        final Integer value = confirmed.get(setting);
        evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences()
                .withPreference(setting.getPreferenceKey(), value == null ? null : setting.toPreference(value))
                .withPreference(setting.getAvailableKey(), value != null));
    }

    private void receiveSettings(final HuaweiPacket packet) {
        final GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();
        final Set<String> receivedQueries = new HashSet<>();
        for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
            try {
                final Integer value = setting.read(packet);
                if (value == null) {
                    if (setting.isUnavailable(packet)) {
                        confirmed.remove(setting);
                        confirmedPackets.remove(setting);
                        event.withPreference(setting.getAvailableKey(), false);
                        receivedQueries.add(setting.getQueryKey());
                    }
                    continue;
                }
                if (setting == Freebuds7Setting.EQUALIZER_PRESET && pendingDeletedPreset != null) {
                    if (!packet.getTlv().contains(8)) {
                        continue;
                    }
                    if (Freebuds7Equalizer.readPresets(packet).stream()
                            .anyMatch(preset -> preset.id() == pendingDeletedPreset)) {
                        continue;
                    }
                    pendingDeletedPreset = null;
                }
                confirmed.put(setting, value);
                if (setting != Freebuds7Setting.EQUALIZER_PRESET || packet.getTlv().contains(8)) {
                    confirmedPackets.put(setting, packet);
                }
                final Runnable timeout = pending.remove(setting);
                if (timeout != null) {
                    handler.removeCallbacks(timeout);
                    if (!value.equals(requestedValues.remove(setting))) {
                        GB.toast(getContext(), R.string.huawei_freebuds7_setting_unconfirmed, Toast.LENGTH_LONG, GB.WARN);
                    }
                }
                event.withPreference(setting.getPreferenceKey(), setting.toPreference(value));
                event.withPreference(setting.getAvailableKey(), true);
                if (setting != Freebuds7Setting.EQUALIZER_PRESET) {
                    receivedQueries.add(setting.getQueryKey());
                }
            } catch (final HuaweiPacket.ParseException | IllegalArgumentException e) {
                LOG.warn("Invalid FreeBuds 7 response for {}", setting, e);
            }
        }
        if (Freebuds7Setting.EQUALIZER_PRESET.matchesResponse(packet)
                && !packet.getTlv().contains(0x7f) && packet.getTlv().contains(8)) {
            try {
                final List<Freebuds7Equalizer.Preset> presets = Freebuds7Equalizer.readPresets(packet);
                if (Freebuds7Setting.EQUALIZER_PRESET.read(packet) != null) {
                    receivedQueries.add(Freebuds7Setting.EQUALIZER_PRESET.getQueryKey());
                }
                for (int id = Freebuds7Equalizer.FIRST_CUSTOM_ID; id <= Freebuds7Equalizer.LAST_CUSTOM_ID; id++) {
                    event.withPreference(Freebuds7Equalizer.preferenceKey(id, "exists"), false);
                }
                for (final Freebuds7Equalizer.Preset preset : presets) {
                    event.withPreference(Freebuds7Equalizer.preferenceKey(preset.id(), "exists"), true);
                    event.withPreference(Freebuds7Equalizer.preferenceKey(preset.id(), "name"), preset.name());
                    final byte[] gains = preset.gains();
                    for (int band = 0; band < gains.length; band++) {
                        event.withPreference(Freebuds7Equalizer.preferenceKey(preset.id(), "band_" + band), (int) gains[band]);
                    }
                }
            } catch (final HuaweiPacket.ParseException | IllegalArgumentException e) {
                LOG.warn("Invalid FreeBuds 7 equalizer state", e);
            }
        }
        if (!event.preferences.isEmpty()) {
            evaluateGBDeviceEvent(event);
        }
        if (pendingRefreshQueries != null) {
            pendingRefreshQueries.removeAll(receivedQueries);
            if (pendingRefreshQueries.isEmpty()) {
                finishSettingsRefresh(true);
            }
        }
    }

    @Override
    public void onInstallApp(final Uri uri, @NonNull final Bundle options) {
        if (!options.getBoolean(Freebuds7Tone.INSTALL_OPTION, false)) {
            super.onInstallApp(uri, options);
            return;
        }
        handler.post(() -> {
            if (toneLoadToken != null || toneTransfer != null || getDevice().isBusy()) {
                return;
            }
            final Object token = new Object();
            toneLoadToken = token;
            new Thread(() -> {
                Freebuds7Tone tone = null;
                try (InputStream input = UriHelper.get(uri, getContext()).openInputStream()) {
                    tone = Freebuds7Tone.fromWave(FileUtils.readAll(input, Freebuds7Tone.MAX_FILE_SIZE));
                } catch (final IOException | IllegalArgumentException | SecurityException e) {
                    LOG.warn("Invalid opening-melody audio file", e);
                }
                final Freebuds7Tone loadedTone = tone;
                handler.post(() -> {
                    if (disposed || toneLoadToken != token) {
                        return;
                    }
                    toneLoadToken = null;
                    if (loadedTone == null) {
                        reportToneResult(false);
                    } else {
                        startToneTransfer(loadedTone);
                    }
                });
            }, "Freebuds7ToneReader").start();
        });
    }

    private void startToneTransfer(final Freebuds7Tone tone) {
        if (!getDevice().isInitialized() || getDevice().isBusy() || toneLoadToken != null
                || toneTransfer != null || !pending.isEmpty()) {
            reportToneResult(false);
            return;
        }
        getDevice().setBusyTask(R.string.huawei_freebuds7_tone_transferring, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        toneTransfer = new HuaweiFreebuds7ToneTransfer(this, tone, success -> {
            toneTransfer = null;
            getDevice().unsetBusyTask();
            getDevice().sendDeviceUpdateIntent(getContext());
            reportToneResult(success);
            query(Freebuds7Setting.CASE_OPEN_SOUND);
        });
        toneTransfer.start();
    }

    private void reportToneResult(final boolean success) {
        final int message = success ? R.string.huawei_freebuds7_tone_complete : R.string.huawei_freebuds7_tone_failed;
        getSupportProvider().onUploadProgress(message, success ? 100 : 0, false);
        GB.toast(getContext(), message, Toast.LENGTH_LONG, success ? GB.INFO : GB.WARN);
    }

    private void cancelToneTransfer() {
        toneLoadToken = null;
        if (toneTransfer != null) {
            toneTransfer.finish(false);
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        handler.removeCallbacksAndMessages(null);
        handler.post(() -> {
            finishSettingsRefresh(false);
            cancelToneTransfer();
            if (multipoint != null) {
                multipoint.dispose();
                multipoint = null;
            }
        });
        if (settingsListener != null) {
            getSupportProvider().removeInProgressRequests(settingsListener);
            settingsListener = null;
        }
        super.dispose();
    }

    private class SettingsListener extends Request {
        SettingsListener() {
            super(HuaweiFreebuds7Support.this.getSupportProvider());
        }

        @Override
        public boolean handleResponse(final HuaweiPacket packet) {
            if (toneTransfer != null && (packet.serviceId == 9
                    || (packet.serviceId == 0x2b && packet.commandId == 0x25))) {
                receivedPacket = packet;
                return true;
            }
            if (Freebuds7Multipoint.matches(packet)) {
                receivedPacket = packet;
                return true;
            }
            for (final Freebuds7Setting setting : Freebuds7Setting.values()) {
                if (setting.matchesResponse(packet)) {
                    receivedPacket = packet;
                    return true;
                }
            }
            return false;
        }

        @Override
        public void handleResponse() {
            // Shared feature command 0xb4 must be decoded by its feature tag, not as adaptive volume.
            final HuaweiPacket packet = receivedPacket;
            handler.post(() -> {
                if (toneTransfer != null) {
                    toneTransfer.receive(packet);
                }
                receiveSettings(packet);
                if (multipoint != null) {
                    multipoint.receive(packet);
                }
            });
        }

        @Override
        public boolean autoRemoveFromResponseHandler() {
            return false;
        }
    }
}
