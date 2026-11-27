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

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.protobuf.InvalidProtocolBufferException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Deque;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.weather.Weather;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarMediaProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarNotificationProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarPftpProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarPreferencesProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarSettingsProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarUserProto;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.pftp.PftpConstants;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.pftp.PftpFraming;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

/**
 * Support for the Polar Ignite 3 over Polar's PFTP protocol (BLE service 0xFEEE).
 *
 * <p>PFTP is a request/response file system protocol: the watch keeps its data, settings and
 * computed results as protobuf files, which the host reads and writes. Requests and queries
 * go out on {@link PftpConstants#UUID_CHARACTERISTIC_MTU} and are answered there, strictly one
 * at a time; notifications are fire-and-forget on the separate H2D/D2H characteristics.
 *
 * <p>Supported: time, firmware version, battery, push notifications with actions and canned
 * replies, incoming calls, music info and control, watch settings and body data. A sync
 * started on the watch is finished, and on the Grit X2 Pro GPX routes can be imported, see
 * {@link PolarRoutes}.
 */
public class PolarPftpDeviceSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(PolarPftpDeviceSupport.class);

    /** The watch has four free action buttons, which canned replies share with the notification's own actions */
    public static final int CANNED_REPLY_SLOTS = PolarNotifications.ACTION_SLOT_COUNT;
    public static final int ALARM_SLOTS = PolarAlarms.MAX_ALARMS;

    private static final String PATH_DEVICE_SETTINGS = "/U/0/S/UDEVSET.BPB";
    private static final String PATH_GENERAL_PREFERENCES = "/U/0/S/PREFS.BPB";
    private static final String PATH_PHYSICAL_DATA = "/U/0/S/PHYSDATA.BPB";

    private static final int REQUESTED_MTU = 517;
    private static final long RESPONSE_TIMEOUT_MILLIS = 30_000;
    private static final long KEEP_ALIVE_MILLIS = 8_000;
    /**
     * A Grit X2 Pro may answer "system busy" (202) to everything for several seconds, then serve
     * again: retry, waiting 1.5, 3, 6, 12 then 24 s.
     */
    private static final int BUSY_MAX_ATTEMPTS = 6;
    private static final long BUSY_RETRY_MILLIS = 1_500;

    static final int ERROR_TIMEOUT = 304;
    static final int ERROR_UNIDENTIFIED_DEVICE = 200;

    private interface ResponseCallback {
        /** @param message the answer, or null if the watch did not answer in time */
        void onResponse(@Nullable PftpFraming.Message message);
    }

    interface PftpResponseCallback {
        void onResponse(byte[] data);

        /** @param errorCode the PFTP error of the watch's status frame, or {@link #ERROR_TIMEOUT} */
        void onError(int errorCode);
    }

    interface PftpProgressListener {
        void onProgress(int packetsWritten, int packetsTotal);
    }

    private static final class Operation {
        final String name;
        final UUID characteristic;
        final byte[] message;
        /** null for notifications, which the watch does not answer */
        @Nullable
        final ResponseCallback callback;

        @Nullable
        PftpProgressListener progressListener;
        int attempts = 1;

        Operation(final String name, final UUID characteristic, final byte[] message,
                  @Nullable final ResponseCallback callback) {
            this.name = name;
            this.characteristic = characteristic;
            this.message = message;
            this.callback = callback;
        }
    }

    private final Deque<Operation> operations = new ArrayDeque<>();
    @Nullable
    private Operation currentOperation;
    private boolean ready;
    private long busyUntil;
    private boolean syncModeActive;

    private boolean stopSyncPending;
    private final PolarRoutes routes = new PolarRoutes(this);
    private boolean syncing;
    private final PftpFraming.Reassembler mtuReassembler = new PftpFraming.Reassembler();
    private final PftpFraming.Reassembler d2hReassembler = new PftpFraming.Reassembler();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable responseTimeout = this::onResponseTimeout;
    private final Runnable keepAlive = this::sendKeepAlive;
    private final PolarNotifications notifications = new PolarNotifications();
    @Nullable
    private MusicSpec musicInfo;
    @Nullable
    private MusicStateSpec musicState;
    /** Last known content of the settings files, edited and written back on preference changes */
    @Nullable
    private PolarSettingsProto.PbUserDeviceSettings deviceSettings;
    @Nullable
    private PolarPreferencesProto.PbGeneralPreferences generalPreferences;
    @Nullable
    private PolarUserProto.PbUserPhysData physicalData;
    /** Whether the alarms are behind the REST service instead of in the settings file */
    private boolean restAlarms;
    /** The alarms the watch reported last, null until it did */
    @Nullable
    private List<PolarAlarms.WatchAlarm> watchAlarms;

    public PolarPftpDeviceSupport() {
        super(LOG);
        addSupportedService(PftpConstants.UUID_SERVICE_PFTP);
    }

    @Override
    public boolean useAutoConnect() {
        return true;
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        // A support instance may outlive a connection, never carry operations into the next one
        synchronized (this) {
            handler.removeCallbacks(responseTimeout);
            handler.removeCallbacks(keepAlive);
            operations.clear();
            currentOperation = null;
            ready = false;
            busyUntil = 0;
            syncModeActive = false;
            stopSyncPending = false;
            syncing = false;
            mtuReassembler.reset();
            d2hReassembler.reset();
        }
        routes.onConnectionReset();
        notifications.clear();
        synchronized (this) {
            deviceSettings = null;
            generalPreferences = null;
            physicalData = null;
            restAlarms = false;
            watchAlarms = null;
        }

        builder.setDeviceState(GBDevice.State.INITIALIZING);
        builder.requestMtu(REQUESTED_MTU);

        final BluetoothGattCharacteristic mtuCharacteristic = getCharacteristic(PftpConstants.UUID_CHARACTERISTIC_MTU);
        if (mtuCharacteristic != null) {
            // Frames are acknowledged one by one; this keeps large transfers from overrunning the watch
            mtuCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        }
        builder.notify(mtuCharacteristic, true);
        builder.notify(PftpConstants.UUID_CHARACTERISTIC_D2H, true);
        builder.setDeviceState(GBDevice.State.INITIALIZED);
        builder.run(this::onReady);
        return builder;
    }

    private void onReady() {
        synchronized (this) {
            ready = true;
        }
        setTime();
        getFile("/DEVICE.BPB", this::handleDeviceInfo);
        query(PftpConstants.QUERY_GET_BATTERY_STATUS, null, this::handleBatteryStatusResult);
        sendNotification(PftpConstants.H2D_INITIALIZE_SESSION, null);
        handler.postDelayed(keepAlive, KEEP_ALIVE_MILLIS);
        getFile(PATH_DEVICE_SETTINGS, this::handleDeviceSettings);
        getFile(PATH_GENERAL_PREFERENCES, this::handleGeneralPreferences);
        getFile(PATH_PHYSICAL_DATA, this::handlePhysicalData);
        onSendWeather();
        syncHealthData();
    }

    /**
     * Read the health data the way Polar Flow syncs: in sync mode, finished by reading
     * {@code /SYNCERR.TXT}, so that a sync started on the watch also ends there.
     *
     * <p>The files are only read, the watch keeps them.
     */
    private void syncHealthData() {
        synchronized (this) {
            if (syncing) {
                return;
            }
            syncing = true;
        }
        startSyncMode();
        new PolarHealthSync(getDevice(),
                (path, callback) -> getFile(path, message ->
                        callback.accept(path, message == null || message.isStatus() ? null : message.payload)),
                () -> getFile("/SYNCERR.TXT", message -> {
                    synchronized (this) {
                        syncing = false;
                    }
                    stopSyncMode();
                    GB.signalActivityDataFinish(getDevice());
                })).start();
    }

    @Override
    public void onFetchRecordedData(final int dataTypes) {
        syncHealthData();
    }

    private void sendKeepAlive() {
        if (writeNotification(PftpConstants.H2D_KEEP_ALIVE, null)) {
            handler.postDelayed(keepAlive, KEEP_ALIVE_MILLIS);
        }
    }

    /** Written at once, between the frames of a transfer if one runs: the watch answers none of these. */
    private boolean writeNotification(final int notificationId, @Nullable final byte[] params) {
        synchronized (this) {
            if (!ready) {
                return false;
            }
        }
        final BluetoothGattCharacteristic characteristic = getCharacteristic(PftpConstants.UUID_CHARACTERISTIC_H2D);
        final TransactionBuilder builder = createTransactionBuilder("pftp notification " + notificationId);
        for (final byte[] frame : PftpFraming.frames(PftpFraming.notification(notificationId, params), getMTU() - 3)) {
            builder.write(characteristic, frame);
        }
        builder.queue();
        return true;
    }

    /** Phone notifications and media do not wait for a transfer to end, unless the link is not ready yet. */
    private void sendNow(final int notificationId, final byte[] params) {
        if (!writeNotification(notificationId, params)) {
            sendNotification(notificationId, params);
        }
    }

    /**
     * Enter sync mode, which is what makes the watch serve file operations.
     *
     * <p>Idempotent: entering it twice is a step Polar Flow is never seen to take.
     * REQUEST_SYNCHRONIZATION comes first, then the notification, which is Polar's own order.
     */
    void startSyncMode() {
        synchronized (this) {
            stopSyncPending = false;
            if (syncModeActive) {
                return;
            }
            syncModeActive = true;
        }
        LOG.info("Entering sync mode: START_SYNC");
        query(PftpConstants.QUERY_REQUEST_SYNCHRONIZATION, null, statusLogger("REQUEST_SYNCHRONIZATION"));
        sendNotification(PftpConstants.H2D_START_SYNC, null);
    }

    /**
     * Leave sync mode, which is what stops the watch showing a sync in progress.
     *
     * <p>Not while other requests are still queued or awaiting their answer: STOP_SYNC then goes
     * out once they are done (see {@link #sendNextOperation}), unless someone enters sync mode
     * first. That is what merges several quick requests into one sync on the watch.
     */
    void stopSyncMode() {
        synchronized (this) {
            if (!syncModeActive) {
                return;
            }
            if (currentOperation != null || !operations.isEmpty()) {
                LOG.debug("Not leaving sync mode yet: {} request(s) still queued",
                        operations.size() + (currentOperation != null ? 1 : 0));
                stopSyncPending = true;
                return;
            }
            stopSyncPending = false;
            syncModeActive = false;
        }
        sendStopSync();
    }

    private void sendStopSync() {
        LOG.info("Leaving sync mode: STOP_SYNC(completed=true)");
        sendNotification(PftpConstants.H2D_STOP_SYNC, PolarPftpProto.PbPFtpStopSyncParams.newBuilder()
                .setCompleted(true)
                .build()
                .toByteArray());
    }

    @Override
    public void dispose() {
        synchronized (this) {
            handler.removeCallbacks(responseTimeout);
            handler.removeCallbacks(keepAlive);
            operations.clear();
            currentOperation = null;
            ready = false;
            syncModeActive = false;
            stopSyncPending = false;
            syncing = false;
        }
        routes.onConnectionReset();
        super.dispose();
    }

    @Override
    public void onSendWeather() {
        putFile(PolarWeather.PATH, PolarWeather.forecast(Weather.getWeatherSpec(), ZoneId.systemDefault()).toByteArray());
    }

    @Override
    public void onSetAlarms(final ArrayList<? extends Alarm> alarms) {
        final List<String> commands;
        synchronized (this) {
            if (restAlarms) {
                if (watchAlarms == null) {
                    LOG.warn("The watch did not report its alarms yet, not setting them");
                    return;
                }
                commands = PolarAlarms.commands(watchAlarms, alarms);
            } else {
                commands = null;
            }
        }
        if (commands != null) {
            // The watch answers with an alarms_changed event, which brings the new alarm ids
            for (final String command : commands) {
                putFile(command, new byte[0]);
            }
            return;
        }
        final PolarSettingsProto.PbUserDeviceSettings updated;
        synchronized (this) {
            if (deviceSettings == null) {
                LOG.warn("Device settings not read yet, not setting the alarm");
                return;
            }
            updated = PolarSettings.applyAlarm(deviceSettings, alarms.isEmpty() ? null : alarms.get(0));
            deviceSettings = updated;
        }
        putFile(PATH_DEVICE_SETTINGS, updated.toByteArray());
    }

    @Override
    public void onSetTime() {
        setTime();
    }

    @Override
    public void onInstallApp(final Uri uri, @NonNull final Bundle options) {
        routes.onInstallApp(uri, options);
    }

    private void setTime() {
        final GregorianCalendar now = new GregorianCalendar();
        final int offsetMinutes = TimeZone.getDefault().getOffset(now.getTimeInMillis()) / 60_000;

        final PolarPftpProto.PbPFtpSetLocalTimeParams local = PolarPftpProto.PbPFtpSetLocalTimeParams.newBuilder()
                .setDate(pbDate(now))
                .setTime(pbTime(now))
                .setTzOffset(offsetMinutes)
                .build();
        query(PftpConstants.QUERY_SET_LOCAL_TIME, local.toByteArray(), statusLogger("set local time"));

        final GregorianCalendar utc = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(now.getTimeInMillis());
        final PolarPftpProto.PbPFtpSetSystemTimeParams system = PolarPftpProto.PbPFtpSetSystemTimeParams.newBuilder()
                .setDate(pbDate(utc))
                .setTime(pbTime(utc))
                .setTrusted(true)
                .build();
        query(PftpConstants.QUERY_SET_SYSTEM_TIME, system.toByteArray(), statusLogger("set system time"));
    }

    private static PolarTypesProto.PbDate pbDate(final Calendar calendar) {
        return PolarTypesProto.PbDate.newBuilder()
                .setYear(calendar.get(Calendar.YEAR))
                .setMonth(calendar.get(Calendar.MONTH) + 1)
                .setDay(calendar.get(Calendar.DAY_OF_MONTH))
                .build();
    }

    private static PolarTypesProto.PbTime pbTime(final Calendar calendar) {
        return PolarTypesProto.PbTime.newBuilder()
                .setHour(calendar.get(Calendar.HOUR_OF_DAY))
                .setMinute(calendar.get(Calendar.MINUTE))
                .setSeconds(calendar.get(Calendar.SECOND))
                .setMillis(calendar.get(Calendar.MILLISECOND))
                .build();
    }

    private void handleDeviceInfo(@Nullable final PftpFraming.Message message) {
        final byte[] payload = payloadOrLog("/DEVICE.BPB", message);
        if (payload == null) {
            return;
        }
        final PolarPftpProto.PbDeviceInfo info;
        try {
            info = PolarPftpProto.PbDeviceInfo.parseFrom(payload);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse /DEVICE.BPB", e);
            return;
        }
        final GBDeviceEventVersionInfo versionInfo = new GBDeviceEventVersionInfo();
        versionInfo.fwVersion = version(info.getDeviceVersion());
        versionInfo.hwVersion = info.getHardwareCode();
        evaluateGBDeviceEvent(versionInfo);

        if (info.getCapabilitiesList().contains(PolarAlarms.CAPABILITY)) {
            synchronized (this) {
                restAlarms = true;
            }
            putFile(PolarAlarms.subscribe(), new byte[0]);
        }
    }

    private static String version(final PolarTypesProto.PbVersion version) {
        return String.format(Locale.ROOT, "%d.%d.%d", version.getMajor(), version.getMinor(), version.getPatch());
    }

    private void handleBatteryStatusResult(@Nullable final PftpFraming.Message message) {
        final byte[] payload = payloadOrLog("battery status", message);
        if (payload != null) {
            handleBatteryStatus(payload);
        }
    }

    private void handleBatteryStatus(final byte[] payload) {
        final PolarPftpProto.PbPFtpBatteryStatusResult status;
        try {
            status = PolarPftpProto.PbPFtpBatteryStatusResult.parseFrom(payload);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse battery status", e);
            return;
        }
        final GBDeviceEventBatteryInfo batteryInfo = new GBDeviceEventBatteryInfo();
        batteryInfo.level = status.getBatteryStatus();
        batteryInfo.state = status.getCharging() ? BatteryState.BATTERY_CHARGING : BatteryState.BATTERY_NORMAL;
        evaluateGBDeviceEvent(batteryInfo);
    }

    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt,
                                           final BluetoothGattCharacteristic characteristic,
                                           final byte[] value) {
        if (super.onCharacteristicChanged(gatt, characteristic, value)) {
            return true;
        }
        final UUID uuid = characteristic.getUuid();
        if (PftpConstants.UUID_CHARACTERISTIC_MTU.equals(uuid)) {
            onMtuFrame(value);
            return true;
        } else if (PftpConstants.UUID_CHARACTERISTIC_D2H.equals(uuid)) {
            onD2hFrame(value);
            return true;
        }
        return false;
    }

    private void onMtuFrame(final byte[] frame) {
        final boolean idle = mtuReassembler.isIdle();
        final PftpFraming.Message message;
        try {
            message = mtuReassembler.add(frame);
        } catch (final IllegalStateException e) {
            if (idle) {
                // The rest of an answer that already timed out, it must not fail the next request
                LOG.warn("Dropping stray PFTP frame: {}", e.getMessage());
                return;
            }
            LOG.warn("Dropping broken PFTP response: {}", e.getMessage());
            completeCurrentOperation(null);
            return;
        }
        if (message != null) {
            completeCurrentOperation(message);
            return;
        }
        // Large files take long; only give up when the watch stops sending
        synchronized (this) {
            if (currentOperation != null) {
                handler.removeCallbacks(responseTimeout);
                handler.postDelayed(responseTimeout, RESPONSE_TIMEOUT_MILLIS);
            }
        }
    }

    private void onD2hFrame(final byte[] frame) {
        final PftpFraming.Message message;
        try {
            message = d2hReassembler.add(frame);
        } catch (final IllegalStateException e) {
            LOG.warn("Dropping broken PFTP notification: {}", e.getMessage());
            return;
        }
        if (message == null || message.payload == null || message.payload.length == 0) {
            return;
        }
        final int id = message.payload[0] & 0xFF;
        final byte[] params = new byte[message.payload.length - 1];
        System.arraycopy(message.payload, 1, params, 0, params.length);
        handleDeviceNotification(id, params);
    }

    private void handleDeviceNotification(final int id, final byte[] params) {
        switch (id) {
            case PftpConstants.D2H_BATTERY_STATUS:
                handleBatteryStatus(params);
                return;
            case PftpConstants.D2H_PNS_NOTIFICATION_RESPONSE:
                handleNotificationResponse(params);
                return;
            case PftpConstants.D2H_MEDIA_CONTROL_REQUEST:
                handleMediaControlRequest(params);
                return;
            case PftpConstants.D2H_MEDIA_CONTROL_COMMAND:
                handleMediaControlCommand(params);
                return;
            case PftpConstants.D2H_SYNC_REQUIRED:
                LOG.info("Watch requests a sync: {}", GB.hexdump(params));
                if (settingsChangedOnWatch(params)) {
                    getFile(PATH_DEVICE_SETTINGS, this::handleDeviceSettings);
                    getFile(PATH_GENERAL_PREFERENCES, this::handleGeneralPreferences);
                }
                syncHealthData();
                return;
            case PftpConstants.D2H_REST_API_EVENT:
                handleRestApiEvent(params);
                return;
            default:
                LOG.debug("Unhandled PFTP notification {}: {}", id, GB.hexdump(params));
        }
    }

    /** Sync trigger {source: FEATURE, feature_name: "USERSSET"}: settings changed on the watch */
    private static boolean settingsChangedOnWatch(final byte[] params) {
        try {
            for (final PolarPftpProto.PbPFtpSyncTrigger trigger : PolarPftpProto.PbPFtpSyncRequiredParams.parseFrom(params).getSyncTriggersList()) {
                if ("USERSSET".equals(trigger.getFeatureName())) {
                    return true;
                }
            }
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Unreadable sync request: {}", GB.hexdump(params));
        }
        return false;
    }

    private void handleRestApiEvent(final byte[] params) {
        final String json;
        try {
            final PolarPftpProto.PbPftpDHRestApiEvent event = PolarPftpProto.PbPftpDHRestApiEvent.parseFrom(params);
            if (event.getEventCount() == 0) {
                return;
            }
            final byte[] data = event.getEvent(0).toByteArray();
            if (event.getUncompressed()) {
                json = new String(data, StandardCharsets.UTF_8);
            } else {
                try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
                    final ByteArrayOutputStream out = new ByteArrayOutputStream();
                    final byte[] buffer = new byte[4096];
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        out.write(buffer, 0, n);
                    }
                    json = out.toString("UTF-8");
                }
            }
        } catch (final IOException e) {
            LOG.warn("Failed to read REST API event", e);
            return;
        }
        LOG.debug("REST API event: {}", json);
        try {
            final List<PolarAlarms.WatchAlarm> alarms = PolarAlarms.parseEvent(json);
            if (alarms != null) {
                synchronized (this) {
                    watchAlarms = alarms;
                }
                final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> changed =
                        PolarAlarms.mirror(alarms, DBHelper.getAlarmsWithDefaults(getDevice()));
                for (final nodomain.freeyourgadget.gadgetbridge.entities.Alarm alarm : changed) {
                    DBHelper.store(alarm);
                }
                if (!changed.isEmpty()) {
                    LocalBroadcastManager.getInstance(getContext()).sendBroadcast(new Intent(DeviceService.ACTION_SAVE_ALARMS));
                }
            }
        } catch (final RuntimeException e) {
            LOG.warn("Failed to parse REST API event {}", json, e);
        }
    }

    // ---- settings ----

    @Override
    public void onSendConfiguration(final String config) {
        if (routes.onSendConfiguration(config)) {
            return;
        }
        if (PolarSettings.DEVICE_SETTINGS_KEYS.contains(config)) {
            writeDeviceSettings();
        } else if (PolarSettings.GENERAL_PREFERENCES_KEYS.contains(config)) {
            writeGeneralPreferences();
        } else if (config.startsWith("activity_user_")) {
            writePhysicalData();
        } else {
            super.onSendConfiguration(config);
        }
    }

    private void handleDeviceSettings(@Nullable final PftpFraming.Message message) {
        final byte[] payload = payloadOrLog(PATH_DEVICE_SETTINGS, message);
        if (payload == null) {
            return;
        }
        final PolarSettingsProto.PbUserDeviceSettings settings;
        try {
            settings = PolarSettingsProto.PbUserDeviceSettings.parseFrom(payload);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse {}", PATH_DEVICE_SETTINGS, e);
            return;
        }
        synchronized (this) {
            deviceSettings = settings;
        }
        // The watch settings may have been changed on the watch, show them as they are
        final SharedPreferences devicePrefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        final boolean firstConnection = !devicePrefs.contains(PolarSettings.PREF_WATCH_NOTIFICATIONS);
        final SharedPreferences.Editor editor = devicePrefs.edit();
        PolarSettings.importDeviceSettings(settings, editor);
        if (firstConnection) {
            // A watch set up by Polar Flow may have phone notifications off
            editor.putBoolean(PolarSettings.PREF_WATCH_NOTIFICATIONS, true);
            editor.putBoolean(PolarSettings.PREF_WATCH_NOTIFICATIONS_NOT_TRAINING, true);
            editor.putBoolean(PolarSettings.PREF_WATCH_NOTIFICATION_PREVIEW, true);
        }
        editor.apply();
        // ...but keep the daylight saving time switch up to date
        writeDeviceSettings();
    }

    private void handleGeneralPreferences(@Nullable final PftpFraming.Message message) {
        final byte[] payload = payloadOrLog(PATH_GENERAL_PREFERENCES, message);
        if (payload == null) {
            return;
        }
        try {
            final PolarPreferencesProto.PbGeneralPreferences preferences = PolarPreferencesProto.PbGeneralPreferences.parseFrom(payload);
            synchronized (this) {
                generalPreferences = preferences;
            }
            final SharedPreferences.Editor editor = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit();
            PolarSettings.importGeneralPreferences(preferences, editor);
            editor.apply();
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse {}", PATH_GENERAL_PREFERENCES, e);
            return;
        }
        writeGeneralPreferences();
    }

    private void handlePhysicalData(@Nullable final PftpFraming.Message message) {
        final byte[] payload = payloadOrLog(PATH_PHYSICAL_DATA, message);
        if (payload == null) {
            return;
        }
        try {
            final PolarUserProto.PbUserPhysData data = PolarUserProto.PbUserPhysData.parseFrom(payload);
            synchronized (this) {
                physicalData = data;
            }
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse {}", PATH_PHYSICAL_DATA, e);
            return;
        }
        writePhysicalData();
    }

    private void writeDeviceSettings() {
        final PolarSettingsProto.PbUserDeviceSettings updated;
        synchronized (this) {
            if (deviceSettings == null) {
                LOG.warn("Device settings not read yet, not writing them");
                return;
            }
            updated = PolarSettings.applyDeviceSettings(deviceSettings, getDevicePrefs());
            if (updated == null) {
                return;
            }
            deviceSettings = updated;
        }
        putFile(PATH_DEVICE_SETTINGS, updated.toByteArray());
    }

    private void writeGeneralPreferences() {
        final PolarPreferencesProto.PbGeneralPreferences updated;
        synchronized (this) {
            if (generalPreferences == null) {
                LOG.warn("General preferences not read yet, not writing them");
                return;
            }
            updated = PolarSettings.applyGeneralPreferences(generalPreferences, getDevicePrefs(),
                    GBApplication.getPrefs().getDistanceUnit());
            if (updated == null) {
                return;
            }
            generalPreferences = updated;
        }
        putFile(PATH_GENERAL_PREFERENCES, updated.toByteArray());
    }

    private void writePhysicalData() {
        final PolarUserProto.PbUserPhysData updated;
        synchronized (this) {
            if (physicalData == null) {
                LOG.warn("Physical data not read yet, not writing it");
                return;
            }
            updated = PolarSettings.applyUserProfile(physicalData, new ActivityUser(), GBApplication.getPrefs());
            if (updated == null) {
                return;
            }
            physicalData = updated;
        }
        putFile(PATH_PHYSICAL_DATA, updated.toByteArray());
    }

    // ---- notifications and calls ----

    @Override
    public void onNotification(final NotificationSpec notificationSpec) {
        final PolarNotificationProto.PbPftpPnsHDNotification notification = notifications.create(
                notificationSpec, cannedReplies(), getContext().getString(R.string.delete));
        sendNow(PftpConstants.H2D_PNS_HD_NOTIFICATION, notification.toByteArray());
    }

    @Override
    public void onDeleteNotification(final int id) {
        removeNotification(id, false);
    }

    @Override
    public void onSetCallState(final CallSpec callSpec) {
        if (callSpec.getCommand() == CallSpec.CALL_INCOMING) {
            final PolarNotificationProto.PbPftpPnsHDNotification notification = notifications.incomingCall(callSpec,
                    getContext().getString(R.string.call_accept),
                    getContext().getString(R.string.call_rejection_method_reject));
            sendNow(PftpConstants.H2D_PNS_HD_NOTIFICATION, notification.toByteArray());
        } else {
            removeNotification(PolarNotifications.CALL_NOTIFICATION_ID, false);
        }
    }

    private void removeNotification(final int id, final boolean evenIfUnknown) {
        final PolarNotificationProto.PbPftpPnsHDNotification removal = notifications.remove(id, evenIfUnknown);
        if (removal != null) {
            sendNow(PftpConstants.H2D_PNS_HD_NOTIFICATION, removal.toByteArray());
        }
    }

    private List<String> cannedReplies() {
        final List<String> replies = new ArrayList<>();
        for (int i = 1; i <= CANNED_REPLY_SLOTS; i++) {
            final String reply = getDevicePrefs().getString("canned_reply_" + i, null);
            if (!StringUtils.isNullOrEmpty(reply)) {
                replies.add(reply);
            }
        }
        return replies;
    }

    private void handleNotificationResponse(final byte[] params) {
        final PolarNotificationProto.PbPftpPnsDHNotificationResponse response;
        try {
            response = PolarNotificationProto.PbPftpPnsDHNotificationResponse.parseFrom(params);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse notification response", e);
            return;
        }
        LOG.debug("Notification response: {}", response);
        final GBDeviceEvent event = notifications.onResponse(response);
        if (event != null) {
            evaluateGBDeviceEvent(event);
        }
        // Like Polar Flow, take the notification off the watch once a button was pressed on it
        removeNotification(response.getNotificationId(), true);
    }

    // ---- music ----

    @Override
    public void onSetMusicInfo(final MusicSpec musicSpec) {
        synchronized (this) {
            musicInfo = musicSpec;
        }
        sendMediaData();
    }

    @Override
    public void onSetMusicState(final MusicStateSpec stateSpec) {
        final boolean playingChanged;
        synchronized (this) {
            playingChanged = musicState == null || musicState.getState() != stateSpec.getState();
            musicState = stateSpec;
        }
        // The available commands (play or pause) depend on the state
        if (playingChanged) {
            sendMediaData();
        }
        sendPlaybackState();
    }

    @Override
    public void onSetPhoneVolume(final float volume) {
        sendPlaybackState();
    }

    private boolean isPlaying() {
        return musicState != null && musicState.getState() == MusicStateSpec.STATE_PLAYING;
    }

    private void sendMediaData() {
        final PolarMediaProto.PbPFtpHDMediaData.Builder data = PolarMediaProto.PbPFtpHDMediaData.newBuilder();
        synchronized (this) {
            if (musicInfo != null) {
                // The watch draws its play button from this list: offer only the action pressing it does
                data.addCommands(isPlaying() ? PolarMediaProto.MediaControlCommand.PAUSE : PolarMediaProto.MediaControlCommand.PLAY)
                        .addCommands(PolarMediaProto.MediaControlCommand.NEXT)
                        .addCommands(PolarMediaProto.MediaControlCommand.PREVIOUS)
                        .addCommands(PolarMediaProto.MediaControlCommand.VOLUME_UP)
                        .addCommands(PolarMediaProto.MediaControlCommand.VOLUME_DOWN);
                // An absent field keeps the previous track's text on the watch
                data.setArtistName(musicInfo.getArtist() != null ? musicInfo.getArtist() : "");
                data.setTrackName(musicInfo.getTrack() != null ? musicInfo.getTrack() : "");
                if (musicInfo.getDuration() > 0) {
                    data.setTrackDuration(musicInfo.getDuration());
                }
            }
        }
        sendNow(PftpConstants.H2D_MEDIA_DATA, data.build().toByteArray());
    }

    private void sendPlaybackState() {
        final PolarMediaProto.PbPFtpHDMediaControlPlaybackState.Builder state = PolarMediaProto.PbPFtpHDMediaControlPlaybackState.newBuilder()
                .setVolumeLevel(volumePercent());
        synchronized (this) {
            if (musicState == null) {
                state.setPlaybackState(PolarMediaProto.PlaybackState.STATE_NONE);
            } else {
                switch (musicState.getState()) {
                    case MusicStateSpec.STATE_PLAYING:
                        state.setPlaybackState(PolarMediaProto.PlaybackState.STATE_PLAYING);
                        break;
                    case MusicStateSpec.STATE_PAUSED:
                        state.setPlaybackState(PolarMediaProto.PlaybackState.STATE_PAUSED);
                        break;
                    case MusicStateSpec.STATE_STOPPED:
                        state.setPlaybackState(PolarMediaProto.PlaybackState.STATE_STOPPED);
                        break;
                    default:
                        state.setPlaybackState(PolarMediaProto.PlaybackState.STATE_NONE);
                }
                state.setPlaybackRate(isPlaying() ? 1f : 0f);
                if (musicState.getPosition() >= 0) {
                    state.setElapsedTime(musicState.getPosition());
                }
            }
        }
        sendNow(PftpConstants.H2D_MEDIA_PLAYBACK_STATE, state.build().toByteArray());
    }

    private int volumePercent() {
        final AudioManager audioManager = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        final int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        return max > 0 ? Math.round(100f * audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / max) : 0;
    }

    private void handleMediaControlRequest(final byte[] params) {
        final PolarMediaProto.PbPftpDHMediaControlRequest request;
        try {
            request = PolarMediaProto.PbPftpDHMediaControlRequest.parseFrom(params);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse media control request", e);
            return;
        }
        switch (request.getRequest()) {
            case GET_MEDIA_DATA:
                sendMediaData();
                break;
            case GET_PLAYBACK_STATE:
                sendPlaybackState();
                break;
        }
    }

    private void handleMediaControlCommand(final byte[] params) {
        final PolarMediaProto.PbPftpDHMediaControlCommand command;
        try {
            command = PolarMediaProto.PbPftpDHMediaControlCommand.parseFrom(params);
        } catch (final InvalidProtocolBufferException e) {
            LOG.warn("Failed to parse media control command", e);
            return;
        }
        final GBDeviceEventMusicControl musicControl = new GBDeviceEventMusicControl();
        switch (command.getCommand()) {
            case PLAY:
                musicControl.event = GBDeviceEventMusicControl.Event.PLAY;
                break;
            case PAUSE:
                musicControl.event = GBDeviceEventMusicControl.Event.PAUSE;
                break;
            case TOGGLER_PLAY_PAUSE:
                musicControl.event = GBDeviceEventMusicControl.Event.PLAYPAUSE;
                break;
            case NEXT:
                musicControl.event = GBDeviceEventMusicControl.Event.NEXT;
                break;
            case PREVIOUS:
                musicControl.event = GBDeviceEventMusicControl.Event.PREVIOUS;
                break;
            case FAST_FORWARD:
                musicControl.event = GBDeviceEventMusicControl.Event.FORWARD;
                break;
            case FAST_BACKWARD:
                musicControl.event = GBDeviceEventMusicControl.Event.REWIND;
                break;
            case VOLUME_UP:
                musicControl.event = GBDeviceEventMusicControl.Event.VOLUMEUP;
                break;
            case VOLUME_DOWN:
                musicControl.event = GBDeviceEventMusicControl.Event.VOLUMEDOWN;
                break;
            default:
                LOG.warn("Unknown media control command {}", command.getCommand());
                return;
        }
        evaluateGBDeviceEvent(musicControl);
    }

    // ---- operation queue ----

    private void sendNotification(final int notificationId, final byte[] params) {
        enqueue(new Operation("notification " + notificationId, PftpConstants.UUID_CHARACTERISTIC_H2D,
                PftpFraming.notification(notificationId, params), null));
    }

    private void getFile(final String path, final ResponseCallback callback) {
        enqueue(new Operation("GET " + path, PftpConstants.UUID_CHARACTERISTIC_MTU,
                PftpFraming.request(PolarPftpProto.PbPFtpOperation.Command.GET, path, null), callback));
    }

    void pftpGet(final String path, final PftpResponseCallback callback) {
        getFile(path, pftpAnswer("GET " + path, callback));
    }

    void pftpPut(final String path, final byte[] data, final PftpResponseCallback callback,
                 @Nullable final PftpProgressListener progressListener) {
        final Operation operation = new Operation("PUT " + path, PftpConstants.UUID_CHARACTERISTIC_MTU,
                PftpFraming.request(PolarPftpProto.PbPFtpOperation.Command.PUT, path, data),
                pftpAnswer("PUT " + path, callback));
        operation.progressListener = progressListener;
        enqueue(operation);
    }

    private static ResponseCallback pftpAnswer(final String name, final PftpResponseCallback callback) {
        return message -> {
            if (message == null) {
                LOG.warn("PFTP {}: no answer", name);
                callback.onError(ERROR_TIMEOUT);
            } else if (message.isStatus() && message.error != PftpConstants.ERROR_OPERATION_SUCCEEDED) {
                callback.onError(message.error);
            } else {
                callback.onResponse(message.payload != null ? message.payload : new byte[0]);
            }
        };
    }

    static String errorName(final int errorCode) {
        switch (errorCode) {
            case PftpConstants.ERROR_OPERATION_SUCCEEDED: return "OK";
            case PftpConstants.ERROR_NO_SUCH_FILE_OR_DIRECTORY: return "NO_SUCH_FILE_OR_DIRECTORY(103)";
            case PftpConstants.ERROR_DIRECTORY_EXISTS: return "DIRECTORY_EXISTS(104)";
            case ERROR_UNIDENTIFIED_DEVICE: return "UNIDENTIFIED_DEVICE_ERROR(200)";
            case PftpConstants.ERROR_SYSTEM_BUSY: return "SYSTEM_BUSY(202) — no live sync session?";
            case ERROR_TIMEOUT: return "TIMEOUT(304, ours)";
            default: return "error " + errorCode;
        }
    }

    private void putFile(final String path, final byte[] data) {
        enqueue(new Operation("PUT " + path, PftpConstants.UUID_CHARACTERISTIC_MTU,
                PftpFraming.request(PolarPftpProto.PbPFtpOperation.Command.PUT, path, data), statusLogger("PUT " + path)));
    }

    private void query(final int queryId, @Nullable final byte[] params, final ResponseCallback callback) {
        enqueue(new Operation("query " + queryId, PftpConstants.UUID_CHARACTERISTIC_MTU,
                PftpFraming.query(queryId, params), callback));
    }

    private ResponseCallback statusLogger(final String name) {
        return message -> {
            if (message == null) {
                LOG.warn("{}: no answer", name);
            } else if (message.isStatus() && message.error != PftpConstants.ERROR_OPERATION_SUCCEEDED) {
                LOG.warn("{} failed with PFTP error {}", name, message.error);
            }
        };
    }

    @Nullable
    private static byte[] payloadOrLog(final String name, @Nullable final PftpFraming.Message message) {
        if (message == null) {
            LOG.warn("{}: no answer", name);
            return null;
        }
        if (message.isStatus()) {
            LOG.warn("{}: PFTP error {}", name, message.error);
            return null;
        }
        return message.payload;
    }

    private void enqueue(final Operation operation) {
        synchronized (this) {
            operations.add(operation);
        }
        sendNextOperation();
    }

    private void sendNextOperation() {
        final Operation operation;
        synchronized (this) {
            if (!ready || currentOperation != null || SystemClock.uptimeMillis() < busyUntil) {
                return;
            }
            if (operations.isEmpty()) {
                if (stopSyncPending && syncModeActive) {
                    stopSyncPending = false;
                    syncModeActive = false;
                    operation = null;
                } else {
                    return;
                }
            } else {
                operation = operations.poll();
            }
            if (operation != null && operation.callback != null) {
                currentOperation = operation;
                mtuReassembler.reset();
                handler.postDelayed(responseTimeout, RESPONSE_TIMEOUT_MILLIS);
            }
        }
        if (operation == null) {
            sendStopSync();
            return;
        }

        final List<byte[]> frames = PftpFraming.frames(operation.message, getMTU() - 3);
        LOG.debug("Sending PFTP {} in {} frame(s)", operation.name, frames.size());
        final BluetoothGattCharacteristic characteristic = getCharacteristic(operation.characteristic);
        final TransactionBuilder builder = createTransactionBuilder("pftp " + operation.name);
        for (int i = 0; i < frames.size(); i++) {
            builder.write(characteristic, frames.get(i));
            final PftpProgressListener progressListener = operation.progressListener;
            if (progressListener != null && i < frames.size() - 1) {
                final int written = i + 1;
                final int total = frames.size();
                builder.run(() -> progressListener.onProgress(written, total));
            }
        }
        builder.queue();

        if (operation.callback == null) {
            sendNextOperation();
        }
    }

    private void completeCurrentOperation(@Nullable final PftpFraming.Message message) {
        final Operation operation;
        synchronized (this) {
            operation = currentOperation;
            if (operation == null) {
                LOG.warn("PFTP response without a pending request");
                return;
            }
            currentOperation = null;
            handler.removeCallbacks(responseTimeout);
            if (message != null && message.isStatus() && message.error == PftpConstants.ERROR_SYSTEM_BUSY
                    && operation.attempts < BUSY_MAX_ATTEMPTS) {
                final long wait = BUSY_RETRY_MILLIS << (operation.attempts - 1);
                LOG.info("PFTP {}: watch busy, retrying in {} ms", operation.name, wait);
                operation.attempts++;
                operations.addFirst(operation);
                busyUntil = SystemClock.uptimeMillis() + wait;
                handler.postDelayed(this::sendNextOperation, wait);
                return;
            }
        }
        try {
            operation.callback.onResponse(message);
        } catch (final Exception e) {
            LOG.error("Failed to handle PFTP response to {}", operation.name, e);
        }
        sendNextOperation();
    }

    private void onResponseTimeout() {
        final String name;
        synchronized (this) {
            name = currentOperation != null ? currentOperation.name : null;
        }
        LOG.warn("PFTP {} timed out", name);
        mtuReassembler.reset();
        completeCurrentOperation(null);
    }
}
