/*  Copyright (C) 2026 Rafal Wisniewski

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.coros;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdateDeviceState;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao;
import nodomain.freeyourgadget.gadgetbridge.entities.CorosActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.CorosActivitySampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.export.GPXExporter;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattCharacteristic;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfo;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfoProfile;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHrvValueSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericTrainingLoadAcuteSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericTrainingLoadChronicSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadAcuteSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadChronicSample;
public class CorosSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(CorosSupport.class);

    private static final UUID SERVICE_CONTROL =                    UUID.fromString("6e400001-b5a3-f393-e0a9-77656c6f6f70");
    private static final UUID CHARACTERISTIC_CONTROL_NOTIFY =      UUID.fromString("6e400003-b5a3-f393-e0a9-77656c6f6f70");
    private static final UUID CHARACTERISTIC_CONTROL_WRITE =       UUID.fromString("6e400002-b5a3-f393-e0a9-77656c6f6f70");
    // The NOMAD streams SyncData (0x7C) over this plain Nordic UART Service,
    // not over the obfuscated one below (which PACE firmwares use).
    private static final UUID SERVICE_BULK =                       UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CHARACTERISTIC_BULK_NOTIFY =         UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CHARACTERISTIC_BULK_WRITE =          UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID SERVICE_NOTIFICATION =               UUID.fromString("6e400001-b5a3-f393-e0a9-77757c7f7f70");
    private static final UUID CHARACTERISTIC_NOTIFICATION_WRITE =  UUID.fromString("6e400002-b5a3-f393-e0a9-77757c7f7f70");
    private static final UUID CHARACTERISTIC_NOTIFICATION_NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-77757c7f7f70");

    private static final int AUTH_FRAME_MAX = 365;

    /** The watch streams bulk frames without any retransmit of its own. */
    private static final long SYNC_WATCHDOG_TIMEOUT_MS = 30_000L;
    private final Handler syncWatchdog = new Handler(Looper.getMainLooper());

    /** Per-file pref key prefix holding the synced dump size: coros_<name>_offset. */
    private static final String PREF_SYNC_OFFSET_PREFIX = "coros_";
    /** v2: the sleep samples became per-minute, so their earlier form was re-imported once. */
    private static final String PREF_DAILY_IMPORTED_TS = "coros_daily_imported_ts_v3";
    /** The daily dump's HRV readings up to this second are already imported. */
    private static final String PREF_HRV_IMPORTED_TS = "coros_hrv_imported_ts";
    /** A per-minute heart rate may be attached to a sample at most this far away. */
    private static final long MAX_DAILY_HR_AGE_SEC = 300;
    /** Sanity bounds for summary values of sports whose summary layout is not
     *  validated yet; beyond them the fields hold something else (a strength
     *  session's distance field is bit-packed exercise data, for example). */
    private static final double MAX_PLAUSIBLE_SPEED_MPS = 12.0;
    private static final double MAX_PLAUSIBLE_KCAL_PER_HOUR = 2000.0;
    /** VO2 max of a human; outside this range the summary field carries
     *  something else (a strength session's layout is not validated). */
    private static final int MIN_PLAUSIBLE_VO2MAX = 10;
    private static final int MAX_PLAUSIBLE_VO2MAX = 95;

    private final CorosPacket.Assembler packetAssembler = new CorosPacket.Assembler();

    private final DeviceInfoProfile<CorosSupport> deviceInfoProfile;
    private boolean awaitingCapabilities;

    private enum AuthStage { NONE, AWAIT_CHALLENGE, AWAIT_BIND_ACK }
    private AuthStage authStage = AuthStage.NONE;
    private PrivateKey authKey;
    private long authUserId;
    private int authKeyId;
    private int authUnit;
    private int authDataCollectSwitch;
    private byte[] authProfile;

    private CorosSyncBlockReceiver syncReceiver;
    /** The SyncData file currently being read (sport records first, then daily data). */
    private int syncFileIndex = CorosSyncBlockReceiver.SPORT_RECORD_FILE;
    private int syncOffset;
    private File syncFile;
    private int syncSavedOffset;
    private boolean syncProbing;
    /** Whether this fetch appended any new bytes to the local dump. */
    private boolean syncAppended;
    /** The sport-record dump and whether this fetch appended to it, for the import. */
    private File sportSyncFile;
    private boolean sportSyncAppended;

    public CorosSupport() {
        super(LOG);
        addSupportedService(SERVICE_CONTROL);
        addSupportedService(SERVICE_BULK);
        addSupportedService(SERVICE_NOTIFICATION);
        addSupportedService(GattService.SERVICE_DEVICE_INFORMATION.uuid);
        addSupportedService(GattService.SERVICE_BATTERY.uuid);
        deviceInfoProfile = new DeviceInfoProfile<>(this);
        deviceInfoProfile.addListener(intent -> {
            final DeviceInfo info = intent.getParcelableExtra(DeviceInfoProfile.EXTRA_DEVICE_INFO);
            if (info != null) {
                for (final GBDeviceEvent event : DeviceInfoProfile.toDeviceEvents(info)) {
                    handleGBDeviceEvent(event);
                }
            }
        });
        addSupportedProfile(deviceInfoProfile);
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        awaitingCapabilities = false;
        packetAssembler.reset();
        authStage = AuthStage.NONE;
        builder.setDeviceState(GBDevice.State.INITIALIZING);
        if (getCharacteristic(CHARACTERISTIC_CONTROL_NOTIFY) == null ||
            getCharacteristic(CHARACTERISTIC_CONTROL_WRITE) == null) {
            LOG.warn("COROS control characteristics are missing");
            return builder;
        }

        builder.requestMtu(365);
        deviceInfoProfile.requestDeviceInfo(builder);
        builder.read(GattCharacteristic.CHARACTERISTIC_BATTERY_LEVEL.uuid);
        builder.notify(CHARACTERISTIC_CONTROL_NOTIFY, true);
        builder.notify(GattCharacteristic.CHARACTERISTIC_BATTERY_LEVEL.uuid, true);
        builder.notify(CHARACTERISTIC_BULK_NOTIFY, true);
        builder.notify(CHARACTERISTIC_NOTIFICATION_NOTIFY, true);
        getCharacteristic(CHARACTERISTIC_CONTROL_WRITE).setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        getCharacteristic(CHARACTERISTIC_BULK_WRITE).setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
        getCharacteristic(CHARACTERISTIC_NOTIFICATION_WRITE).setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);

        awaitingCapabilities = true;
        if (loadAuth()) {
            authProfile = CorosProtocol.bindProfile(authUserId, authDataCollectSwitch,
                authUnit, is24HourClock(), ZoneId.systemDefault());
            writeFrames(builder, "system bind", 0xA5, authProfile);
            authStage = AuthStage.AWAIT_CHALLENGE;
            LOG.info("COROS SystemBind requested, awaiting challenge");
        } else {
            builder.write(CHARACTERISTIC_CONTROL_WRITE, CorosProtocol.QUERY_CAPABILITIES);
        }
        return builder;
    }

    @Override
    public boolean useAutoConnect() {
        return true;
    }

    @Override
    public boolean onCharacteristicRead(final BluetoothGatt gatt,
                                        final BluetoothGattCharacteristic characteristic,
                                        final byte[] value, final int status) {
        if (GattCharacteristic.CHARACTERISTIC_BATTERY_LEVEL.uuid.equals(characteristic.getUuid())) {
            if (status == BluetoothGatt.GATT_SUCCESS && value.length == 1 && (value[0] & 0xff) <= 100) {
                final GBDeviceEventBatteryInfo battery = new GBDeviceEventBatteryInfo();
                battery.level = (short) (value[0] & 0xff);
                handleGBDeviceEvent(battery);
            }
            return true;
        }
        return super.onCharacteristicRead(gatt, characteristic, value, status);
    }

    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt,
                                           final BluetoothGattCharacteristic characteristic,
                                           final byte[] value) {
        final UUID uuid = characteristic.getUuid();
        if (GattCharacteristic.CHARACTERISTIC_BATTERY_LEVEL.uuid.equals(uuid)) {
            return onCharacteristicRead(gatt, characteristic, value, BluetoothGatt.GATT_SUCCESS);
        }
        if (CHARACTERISTIC_BULK_NOTIFY.equals(uuid) || CHARACTERISTIC_NOTIFICATION_NOTIFY.equals(uuid)) {
            handleSyncBulk(value);
            return true;
        }
        if (!CHARACTERISTIC_CONTROL_NOTIFY.equals(uuid)) {
            return super.onCharacteristicChanged(gatt, characteristic, value);
        }

        if (syncReceiver != null && value.length >= 1 && (value[0] & 0xff) == 0x7c) {
            try {
                handleSyncResult(syncReceiver.accept(value, true));
            } catch (final IllegalArgumentException e) {
                LOG.warn("COROS sync failed: {}", e.getMessage());
                finishSync(false);
            }
            return true;
        }

        final CorosPacket packet;
        try {
            packet = packetAssembler.offer(value);
        } catch (final IllegalArgumentException e) {
            if (value.length >= 2 && (value[0] & 0xff) == 0xb0 && value[1] != 0) {
                awaitingCapabilities = false;
            }
            LOG.warn("Rejected COROS control packet: opcode={}, reason={}, data={}",
                value.length == 0 ? "missing" : Integer.toHexString(value[0] & 0xff),
                e.getMessage(), GB.hexdump(value));
            return true;
        }

        if (packet == null) {
            LOG.debug("Buffered COROS control fragment: opcode={}, remaining={}",
                Integer.toHexString(value[0] & 0xff), value[1] & 0xff);
            return true;
        }

        final byte[] payload = packet.getPayload();
        LOG.debug("Received COROS control packet: opcode={}, payload={}",
            Integer.toHexString(packet.getOpcode()), GB.lazyHexdump(payload));
        switch (packet.getOpcode()) {
            case 0xa5:
                handleSystemBind(payload);
                break;
            case 0xb0:
                if (awaitingCapabilities && payload.length >= 4 && payload[0] == 1 && payload[1] == 0) {
                    awaitingCapabilities = false;
                    handleGBDeviceEvent(new GBDeviceEventUpdateDeviceState(GBDevice.State.INITIALIZED));
                    // The official app sets the clock on every connection; so do we.
                    onSetTime();
                }
                break;
            case 0x04:
                if (Arrays.equals(value, CorosProtocol.FIND_PHONE)) {
                    final GBDeviceEventFindPhone event = new GBDeviceEventFindPhone();
                    event.event = GBDeviceEventFindPhone.Event.START;
                    handleGBDeviceEvent(event);
                } else if (Arrays.equals(value, CorosProtocol.FIND_DEVICE_DISMISSED)) {
                    sendCommand("acknowledge find device dismissal", CorosProtocol.FIND_DEVICE_DISMISSED);
                }
                break;
            case 0xb4:
                if (Arrays.equals(value, CorosProtocol.FIND_DEVICE_ACK)) {
                    LOG.debug("COROS acknowledged find device");
                }
                break;
            case 0x8c:
                if (payload.length >= 1 && payload[0] == 1) {
                    LOG.debug("COROS accepted the time and time zone");
                } else {
                    LOG.warn("COROS refused the time: {}", GB.lazyHexdump(payload));
                }
                break;
        }
        return true;
    }

    private void handleSystemBind(final byte[] payload) {
        switch (authStage) {
            case AWAIT_CHALLENGE: {
                final CorosAuth.Challenge challenge;
                try {
                    challenge = CorosAuth.parseChallenge(payload);
                } catch (final IllegalArgumentException e) {
                    LOG.warn("COROS SystemBind challenge malformed: {}", e.getMessage());
                    authStage = AuthStage.NONE;
                    return;
                }
                if (challenge.status != CorosAuth.STATUS_OK || !challenge.keyExists
                    || challenge.authType != 0 || !challenge.needRandom) {
                    LOG.warn("COROS SystemBind refused: status={}, reason={}",
                        challenge.status, challenge.reason);
                    authStage = AuthStage.NONE;
                    return;
                }
                // The watch erases its stored key when a signature fails, so
                // never sign against a different stored key.
                if (challenge.keyId != 0 && challenge.keyId != authKeyId) {
                    LOG.warn("COROS SystemBind keyId mismatch: watch={}), local={})",
                        Integer.toHexString(challenge.keyId), Integer.toHexString(authKeyId));
                    authStage = AuthStage.NONE;
                    return;
                }
                final byte[] signature;
                try {
                    signature = CorosAuth.sign(authKey, challenge.nonce, authUserId);
                } catch (final GeneralSecurityException e) {
                    LOG.warn("COROS SystemBind signing failed: {}", e.getMessage());
                    authStage = AuthStage.NONE;
                    return;
                }
                final byte[] message = CorosAuth.bindMessage(authProfile, signature,
                    authUserId, challenge.nonce);
                final TransactionBuilder builder = createTransactionBuilder("system bind sign");
                writeFrames(builder, "system bind sign", 0xA5, message);
                builder.queue();
                authStage = AuthStage.AWAIT_BIND_ACK;
                LOG.info("COROS SystemBind signed, awaiting ack");
                break;
            }
            case AWAIT_BIND_ACK: {
                // The final reply uses the challenge layout; success is status 1.
                // Reason codes: 1 expired, 3 other account, 4 signature rejected,
                // 9 nonce mismatch, 11 key update.
                final CorosAuth.Challenge response;
                try {
                    response = CorosAuth.parseChallenge(payload);
                } catch (final IllegalArgumentException e) {
                    LOG.warn("COROS SystemBind ack malformed: {} (payload={})",
                        e.getMessage(), GB.lazyHexdump(payload));
                    authStage = AuthStage.NONE;
                    return;
                }
                final boolean accepted = response.status == 1;
                if (accepted) {
                    LOG.info("COROS SystemBind accepted");
                } else {
                    LOG.warn("COROS SystemBind refused: status={}, reason={}",
                        response.status, response.reason);
                }
                authStage = AuthStage.NONE;
                if (accepted) {
                    final TransactionBuilder builder = createTransactionBuilder("query capabilities");
                    builder.write(CHARACTERISTIC_CONTROL_WRITE, CorosProtocol.QUERY_CAPABILITIES);
                    builder.queue();
                }
                break;
            }
            default:
                LOG.debug("COROS SystemBind message in stage {}", authStage);
                break;
        }
    }

    /** The pairing-time blob: base64 of {"userId":"...","key":"<PKCS#8 DER base64>","unit":0,"dcs":0}. */
    private boolean loadAuth() {
        final String blob = getDevicePrefs().getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, "");
        if (blob.isEmpty()) {
            return false;
        }
        try {
            final byte[] decoded = Base64.getDecoder().decode(blob.trim());
            final org.json.JSONObject json = new org.json.JSONObject(
                new String(decoded, StandardCharsets.UTF_8));
            authUserId = Long.parseLong(json.getString("userId"));
            authUnit = json.optInt("unit", 0);
            authDataCollectSwitch = json.optInt("dcs", 0);
            authKey = CorosAuth.loadPrivateKey(json.getString("key"));
            authKeyId = CorosAuth.computeKeyId(authKey);
            LOG.debug("COROS auth loaded, keyId={}", Integer.toHexString(authKeyId));
            return true;
        } catch (final IllegalArgumentException e) {
            LOG.warn("COROS auth blob is not valid base64/JSON: {}", e.getMessage());
        } catch (final JSONException e) {
            LOG.warn("COROS auth blob malformed: {}", e.getMessage());
        } catch (final GeneralSecurityException e) {
            LOG.warn("COROS auth key could not be loaded: {}", e.getMessage());
        }
        authKey = null;
        authStage = AuthStage.NONE;
        return false;
    }

    private static boolean is24HourClock() {
        return DateFormat.is24HourFormat(GBApplication.getContext());
    }

    /** Queue a fragmented outgoing control message: [opcode][remaining--][chunk]. */
    private void writeFrames(final TransactionBuilder builder, final String task,
                             final int opcode, final byte[] payload) {
        final List<byte[]> frames = CorosProtocol.frames(opcode, payload, AUTH_FRAME_MAX);
        if (frames.isEmpty()) {
            LOG.warn("COROS {} produced no frames", task);
            return;
        }
        for (final byte[] frame : frames) {
            builder.write(CHARACTERISTIC_CONTROL_WRITE, frame);
        }
        LOG.debug("COROS {}: {} frames, {} bytes payload", task, frames.size(), payload.length);
    }

    // ---------------------------------------------------------------- activity data

    /**
     * Reads the watch's history read-only, block by block, appending to local
     * dumps: the sport-record file (SyncData file 14) first, then the daily-data
     * file (file 5). Never acknowledges with 0x7D, which would move
     * the watch's own sync pointer. A resume starts with a probe block at offset 0,
     * because a request at the previous end is answered with an empty header even
     * while a finished workout is still invisible there, but a request at offset 0
     * reports the file's live size (CorosLink's watchActivityService.ts reads the
     * same way).
     */
    @Override
    public void onFetchRecordedData(final int dataTypes) {
        if (!isConnected()) {
            return;
        }
        sportSyncFile = null;
        sportSyncAppended = false;
        gbDevice.setBusyTask(R.string.busy_task_fetch_activity_data, getContext());
        startFileFetch(CorosSyncBlockReceiver.SPORT_RECORD_FILE);
    }

    /** The dump's name and offset pref key of a SyncData file. */
    private static String syncNameOf(final int fileIndex) {
        return fileIndex == CorosSyncBlockReceiver.SPORT_RECORD_FILE
            ? "sport_record" : "daily_record";
    }

    /** Begins reading the file from the saved offset (a probe at offset 0 when resuming). */
    private void startFileFetch(final int fileIndex) {
        syncFileIndex = fileIndex;
        final String name = syncNameOf(fileIndex);
        final File dir = getContext().getExternalFilesDir(null);
        syncFile = dir == null ? null : new File(dir,
            "coros_" + name + "_" + gbDevice.getAddress().replace(":", "") + ".bin");
        long saved = 0;
        if (syncFile != null && syncFile.exists()) {
            saved = GBApplication.getDeviceSpecificSharedPrefs(gbDevice.getAddress())
                .getLong(PREF_SYNC_OFFSET_PREFIX + name + "_offset", 0);
            if (saved <= 0 || saved > syncFile.length()) {
                saved = 0;
            }
        }
        if (saved > 0) {
            syncOffset = (int) saved;
            // Drop blocks a failed fetch may have appended past the offset.
            try (RandomAccessFile raf = new RandomAccessFile(syncFile, "rw")) {
                raf.setLength(saved);
            } catch (final IOException e) {
                LOG.warn("COROS could not trim the {} dump to the saved offset: {}", name, e.getMessage());
                syncOffset = 0;
                if (!syncFile.delete()) {
                    LOG.warn("COROS could not clear the {} dump {}", name, syncFile);
                }
            }
            LOG.info("COROS resuming {} sync at offset {}", name, syncOffset);
        } else {
            syncOffset = 0;
            if (syncFile != null && syncFile.exists() && !syncFile.delete()) {
                LOG.warn("COROS could not clear the previous {} dump {}", name, syncFile);
            }
        }
        syncSavedOffset = syncOffset;
        syncProbing = syncOffset > 0;
        syncAppended = false;
        startSyncBlock();
        LOG.info("COROS sync started, file index {}, saved offset {}, probing {}",
            syncFileIndex, syncSavedOffset, syncProbing);
    }

    private void startSyncBlock() {
        syncWatchdog.removeCallbacksAndMessages(null);
        syncWatchdog.postDelayed(() -> {
            LOG.warn("COROS sync watchdog fired: no bulk frames for {} ms", SYNC_WATCHDOG_TIMEOUT_MS);
            finishSync(false);
        }, SYNC_WATCHDOG_TIMEOUT_MS);
        syncReceiver = new CorosSyncBlockReceiver(syncFileIndex,
            syncProbing ? 0 : syncOffset, 0, ZoneId.systemDefault());
        final TransactionBuilder builder = createTransactionBuilder("sync data request");
        for (final byte[] frame : syncReceiver.requestFrames()) {
            builder.write(CHARACTERISTIC_CONTROL_WRITE, frame);
        }
        builder.queue();
    }

    private void handleSyncBulk(final byte[] value) {
        if (syncReceiver == null) {
            LOG.debug("COROS bulk data without an active sync: {}", GB.lazyHexdump(value));
            return;
        }
        syncWatchdog.removeCallbacksAndMessages(null);
        try {
            final CorosSyncBlockReceiver.Result result = syncReceiver.accept(value, false);
            LOG.debug("COROS sync bulk frame: seq={}, len={}, result frames={} done={}",
                value.length > 1 ? (value[1] & 0xff) : -1, value.length,
                result.hasFrames() ? result.frames.size() : 0, result.isDone());
            handleSyncResult(result);
        } catch (final IllegalArgumentException e) {
            LOG.warn("COROS sync failed: {}", e.getMessage());
            finishSync(false);
        }
    }

    private void handleSyncResult(final CorosSyncBlockReceiver.Result result) {
        if (result.hasFrames()) {
            final TransactionBuilder builder = createTransactionBuilder("sync window request");
            for (final byte[] frame : result.frames) {
                builder.write(result.bulk ? CHARACTERISTIC_BULK_WRITE : CHARACTERISTIC_CONTROL_WRITE, frame);
            }
            builder.queue();
            return;
        }
        if (!result.isDone()) {
            return;
        }
        // completed block payload: [remaining u32 LE][block bytes]
        final byte[] payload = result.payload;
        final long remaining = (payload[0] & 0xffL)
            | ((payload[1] & 0xffL) << 8)
            | ((payload[2] & 0xffL) << 16)
            | ((payload[3] & 0xffL) << 24);
        final byte[] block = Arrays.copyOfRange(payload, 4, payload.length);
        if (syncProbing) {
            // The probe block at offset 0 learned the file's live size and is
            // already part of the local dump.
            syncProbing = false;
            LOG.info("COROS sync probe: total {}, saved offset {}", remaining, syncSavedOffset);
            if (remaining == syncSavedOffset) {
                finishSync(true);
                return;
            }
            if (remaining < syncSavedOffset || !localDumpStartsWith(block)) {
                // The watch's file shrank or was rewritten: read all of it.
                LOG.info("COROS sync dump mismatch (saved {}, total {}), re-reading from the start",
                    syncSavedOffset, remaining);
                syncOffset = 0;
                syncSavedOffset = 0;
                if (syncFile != null && syncFile.exists() && !syncFile.delete()) {
                    LOG.warn("COROS could not clear the sync dump {}", syncFile);
                    finishSync(false);
                    return;
                }
                startSyncBlock();
                return;
            }
            // The file grew: continue from the saved offset, mid-file.
            syncOffset = syncSavedOffset;
            startSyncBlock();
            return;
        }
        syncOffset += block.length;
        syncAppended = true;
        LOG.info("COROS sync block complete, {} bytes, remaining {}, CRC ok",
            block.length, remaining);
        try {
            appendSyncBlock(block);
        } catch (final IOException e) {
            LOG.warn("COROS sync dump could not be written: {}", e.getMessage());
            finishSync(false);
            return;
        }
        if (remaining > 0) {
            startSyncBlock();
        } else {
            finishSync(true);
        }
    }

    private void appendSyncBlock(final byte[] block) throws IOException {
        if (syncFile == null) {
            throw new IOException("no external files directory");
        }
        try (FileOutputStream out = new FileOutputStream(syncFile, true)) {
            out.write(block);
        }
    }

    /** Whether the local dump's first bytes equal the probe block; a mismatch
     *  means the watch's file was rewritten and must be read in full. */
    private boolean localDumpStartsWith(final byte[] block) {
        if (syncFile == null || !syncFile.exists() || syncFile.length() < block.length) {
            return false;
        }
        try (RandomAccessFile raf = new RandomAccessFile(syncFile, "r")) {
            final byte[] local = new byte[block.length];
            raf.readFully(local);
            return Arrays.equals(local, block);
        } catch (final IOException e) {
            return false;
        }
    }

    private void finishSync(final boolean success) {
        syncWatchdog.removeCallbacksAndMessages(null);
        syncReceiver = null;
        if (success && syncFile != null && syncFile.exists()) {
            GBApplication.getDeviceSpecificSharedPrefs(gbDevice.getAddress()).edit()
                .putLong(PREF_SYNC_OFFSET_PREFIX + syncNameOf(syncFileIndex) + "_offset",
                    syncFile.length()).apply();
        }
        if (success && syncFileIndex == CorosSyncBlockReceiver.SPORT_RECORD_FILE) {
            // The sport records are complete; read the daily-data file next.
            sportSyncFile = syncFile;
            sportSyncAppended = syncAppended;
            startFileFetch(CorosSyncBlockReceiver.DAILY_DATA_FILE);
            return;
        }
        if (success) {
            importSportRecords();
            importDailyRecords(syncFile);
        }
        // unsetBusyTask() alone does not reach the UI; the spinner waits for
        // the ACTION_DEVICE_CHANGED broadcast (as in HuamiFetcher).
        if (gbDevice.isBusy()) {
            gbDevice.unsetBusyTask();
            gbDevice.sendDeviceUpdateIntent(getContext());
        }
        LOG.info("COROS sync finished: {}, {} bytes in {}",
            success, syncFile == null ? 0 : syncFile.length(), syncFile);
        if (success) {
            GB.signalActivityDataFinish(gbDevice);
            if (syncFile != null) {
                GB.log("COROS daily record saved to " + syncFile
                    + ", sport record in " + (sportSyncFile == null ? "?" : sportSyncFile), GB.INFO, null);
            }
        }
    }

    // ---------------------------------------------------------------- import into the database

    /**
     * Decodes the local dump and imports every session that was not imported
     * before. The durable record of imported sessions (CorosImportFilter) is
     * what makes deleting a workout in Gadgetbridge stick: the watch's
     * append-only file still contains the session's bytes and the parser
     * still sees it on every fetch, but a session imported once is never
     * imported again — whether its summary still exists in the database or
     * was deleted by the user.
     *
     * The training-load samples (the watch's Load Impact and Base Fitness)
     * are re-collected from every parsed session on every fetch — the upsert
     * by timestamp makes that idempotent — while the summaries are skipped
     * when the fetch appended nothing and the database already holds them.
     */
    private void importSportRecords() {
        final File dumpFile = sportSyncFile;
        if (dumpFile == null || !dumpFile.exists()) {
            LOG.info("COROS import: no sport record dump to import");
            return;
        }
        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            final Device device = DBHelper.getDevice(gbDevice, session);
            final User user = DBHelper.getUser(session);
            final byte[] raw;
            try {
                raw = readAll(dumpFile);
            } catch (final IOException e) {
                LOG.warn("COROS import: failed to read {}: {}", dumpFile, e.getMessage());
                return;
            }
            final CorosSportRecordParser.ParseResult result;
            try {
                result = new CorosSportRecordParser().parse(raw);
            } catch (final IllegalArgumentException e) {
                LOG.warn("COROS import: dump is not a sport-record file: {}", e.getMessage());
                return;
            }
            if (result.sessions.isEmpty()) {
                LOG.info("COROS import: no sessions ({} rejected, {} incomplete)",
                    result.rejected, result.incomplete);
                return;
            }

            final Set<Long> parsedStartTs = new HashSet<>();
            // The watch reports its Load Impact (acute load) and Base Fitness (chronic
            // load) with every workout's training record. Collected from every parsed
            // session — a fetch that adds no new workout still re-reads the whole
            // file — and persisted before the no-op shortcut below, so the samples
            // survive a fetch with nothing else to import. The upsert by timestamp
            // keeps repeated fetches idempotent.
            final List<GenericTrainingLoadAcuteSample> acuteLoads = new ArrayList<>();
            final List<GenericTrainingLoadChronicSample> chronicLoads = new ArrayList<>();
            for (final CorosSportRecordParser.Session parsed : result.sessions) {
                if (parsed.training != null) {
                    if (parsed.training.loadImpact > 0) {
                        acuteLoads.add(acuteLoadSampleOf(parsed.endTs, parsed.training.loadImpact));
                    }
                    // 0 until the watch has a Base Fitness.
                    if (parsed.training.baseFitness > 0) {
                        chronicLoads.add(chronicLoadSampleOf(parsed.endTs, parsed.training.baseFitness));
                    }
                }
            }
            if (!acuteLoads.isEmpty()) {
                new GenericTrainingLoadAcuteSampleProvider(gbDevice, session)
                    .persistSamples(acuteLoads, getContext());
            }
            if (!chronicLoads.isEmpty()) {
                new GenericTrainingLoadChronicSampleProvider(gbDevice, session)
                    .persistSamples(chronicLoads, getContext());
            }
            if (!sportSyncAppended && deviceHasSummaries(session, device, user)) {
                LOG.info("COROS import: no new data, skipping the import ({} training-load samples)",
                    acuteLoads.size() + chronicLoads.size());
                return;
            }

            final SharedPreferences devicePrefs = GBApplication.getDeviceSpecificSharedPrefs(gbDevice.getAddress());
            final CorosImportFilter filter = CorosImportFilter.fromPrefs(devicePrefs);
            int created = 0;
            int updated = 0;
            int skipped = 0;
            for (final CorosSportRecordParser.Session parsed : result.sessions) {
                parsedStartTs.add(parsed.startTs);
                if (filter.isImported(parsed.startTs)) {
                    // Imported once before: never touched again, so a summary
                    // the user deleted in Gadgetbridge stays deleted.
                    skipped++;
                    continue;
                }
                final ActivityKind kind = activityKindOf(parsed.deviceSportType);
                final BaseActivitySummary existing = findSummary(session, device, user, parsed);
                final BaseActivitySummary summary = existing != null ? existing : newSummary(session, device, user);
                final boolean existed = existing != null;
                summary.setStartTime(new Date(parsed.startTs * 1000L));
                summary.setEndTime(new Date(parsed.endTs * 1000L));
                summary.setActivityKind(kind.getCode());
                // The watch's own lap details and running dynamics, stored the
                // way Xiaomi keeps its raw summary: the activity track provider
                // re-adds both on export (the GPX cannot carry them).
                String rawSummary = parsed.laps.isEmpty()
                    ? null : CorosActivityTrackProvider.lapsToString(parsed.laps);
                for (final CorosSportRecordParser.Lap lap : parsed.laps) {
                    LOG.debug("COROS import: lap {} end {} timer {} s dist {} m kcal {} hr {}/{} / {} asc {} desc {} cad {} temp {}",
                        lap.index, lap.endTs, lap.timerSec, lap.distanceM, lap.calories,
                        lap.avgHr, lap.maxHr, lap.minHr, lap.ascentM, lap.descentM,
                        lap.stepCadence, lap.temperature);
                }
                final String dynamics = CorosActivityTrackProvider.dynamicsToString(parsed.series);
                if (dynamics != null) {
                    rawSummary = rawSummary == null ? dynamics : rawSummary + "\n" + dynamics;
                }
                if (rawSummary != null) {
                    summary.setRawSummaryData(rawSummary.getBytes(StandardCharsets.UTF_8));
                }
                final ActivitySummaryData data = summaryDataOf(parsed);
                if (writeGpxTrack(parsed, summary, device, user)) {
                    // The workouts list's GPS icon reads this flag from the JSON.
                    data.setHasGps(true);
                }
                summary.setSummaryData(data.toJson());
                if (kind == ActivityKind.UNKNOWN) {
                    LOG.info("COROS import: unmapped device sport type {} for session {}",
                        parsed.deviceSportType, parsed.watchActivityId);
                }
                session.getBaseActivitySummaryDao().insertOrReplace(summary);
                if (existed) {
                    updated++;
                } else {
                    created++;
                }
                // Samples are imported once per workout: when the summary is
                // new, or when an earlier import predates the sample support
                // (then this backfills them).
                if (!existed || !hasSamples(session, device.getId(), parsed)) {
                    importSamples(session, device, user, parsed);
                }
                filter.recordImported(parsed.startTs);
            }
            // Entries of sessions the watch's file no longer contains are
            // dropped, so the record never grows without bound.
            filter.retainAll(parsedStartTs);
            filter.persist(devicePrefs);
            LOG.info("COROS import: {} sessions ({} new, {} updated, {} already imported; {} rejected, {} incomplete)",
                result.sessions.size(), created, updated, skipped, result.rejected, result.incomplete);
        } catch (final Exception e) {
            LOG.error("COROS import: failed", e);
        }
    }

    /** Whether the device has any workout summary in the database. */
    private boolean deviceHasSummaries(final DaoSession session, final Device device, final User user) {
        return session.getBaseActivitySummaryDao().queryBuilder()
            .where(BaseActivitySummaryDao.Properties.DeviceId.eq(device.getId()),
                BaseActivitySummaryDao.Properties.UserId.eq(user.getId()))
            .buildCount().count() > 0;
    }

    /** Whether the activity already has samples in the database. */
    private boolean hasSamples(final DaoSession session, final long deviceId,
                               final CorosSportRecordParser.Session parsed) {
        return session.getCorosActivitySampleDao().queryBuilder()
            .where(CorosActivitySampleDao.Properties.DeviceId.eq(deviceId),
                CorosActivitySampleDao.Properties.Timestamp.between((int) parsed.startTs, (int) parsed.endTs))
            .buildCount().count() > 0;
    }

    /**
     * Writes the activity's GPS series as a GPX file and points the summary
     * at it; the exports and the workout details read the track from there.
     * Returns false when the activity has no GPS points.
     */
    private boolean writeGpxTrack(final CorosSportRecordParser.Session parsed,
                                  final BaseActivitySummary summary,
                                  final Device device, final User user) {
        final ActivityTrack track = CorosGpxGenerator.trackOf(parsed);
        if (track == null) {
            return false;
        }
        try {
            final File dir = gbDevice.getDeviceCoordinator().getWritableExportDirectory(gbDevice, true);
            if (dir == null) {
                LOG.warn("COROS import: no export directory for the GPX track");
                return false;
            }
            final File gpxFile = new File(dir, "coros_" + parsed.startTs + "_" + parsed.deviceSportType + ".gpx");
            track.setDevice(device);
            track.setUser(user);
            new GPXExporter().performExport(track, gpxFile, null);
            summary.setGpxTrack(gpxFile.getAbsolutePath());
            return true;
        } catch (final Exception e) {
            LOG.warn("COROS import: GPX export failed for {}: {}",
                parsed.watchActivityId, e.getMessage());
            return false;
        }
    }

    /**
     * Stores the activity's series as one sample per active second, so the
     * workout charts and the dashboard render them. A completed workout's
     * series never change, so samples are imported only once; a previous
     * import, if any, is removed first.
     */
    private void importSamples(final DaoSession session, final Device device, final User user,
                               final CorosSportRecordParser.Session parsed) {
        final CorosActivitySampleDao dao = session.getCorosActivitySampleDao();
        final long deviceId = device.getId();
        final long userId = user.getId();
        dao.queryBuilder()
            .where(CorosActivitySampleDao.Properties.DeviceId.eq(deviceId),
                CorosActivitySampleDao.Properties.Timestamp.between((int) parsed.startTs, (int) parsed.endTs))
            .buildDelete().executeDeleteWithoutDetachingEntities();

        final ActivityKind kind = activityKindOf(parsed.deviceSportType);
        final boolean swim = kind == ActivityKind.POOL_SWIM || kind == ActivityKind.SWIMMING_OPENWATER;
        final TreeMap<Long, Integer> heartRate = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_HEART_RATE);
        final TreeMap<Long, Integer> distance = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_DISTANCE);
        final TreeMap<Long, Integer> speed = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_SPEED);
        final TreeMap<Long, Integer> cadence = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_STEP_CADENCE);
        final TreeMap<Long, Integer> power = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_POWER);
        final TreeMap<Long, Integer> altitude = seriesValuesOf(parsed, CorosSeriesDecoder.CHANNEL_ALTITUDE);
        final int altitudeOffset = parsed.altitudeOffsetM != null ? parsed.altitudeOffsetM : 0;

        final List<CorosActivitySample> samples = new ArrayList<>();
        for (final long[] window : parsed.activeWindows) {
            for (long ts = window[0]; ts <= window[1]; ts++) {
                final CorosActivitySample sample = new CorosActivitySample();
                sample.setTimestamp((int) ts);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setRawKind(kind.getCode());
                sample.setRawIntensity(255);
                sample.setHeartRate(valueAt(heartRate, ts, 5));
                sample.setDistanceM(valueAt(distance, ts, 10));
                sample.setSpeedX360(valueAt(speed, ts, 10));
                // Steps per minute, both legs, for everything but a swim
                // (whose channel is strokes per minute, kept as recorded).
                sample.setCadenceRpm(swim ? valueAt(cadence, ts, 10) : valueAt(cadence, ts, 10) / 2);
                sample.setPowerW(valueAt(power, ts, 10));
                sample.setAltitudeM(valueAt(altitude, ts, 20) + altitudeOffset);
                samples.add(sample);
            }
        }
        if (!samples.isEmpty()) {
            dao.insertInTx(samples);
        }
        LOG.debug("COROS import: {} samples for {}", samples.size(), parsed.watchActivityId);
    }

    /** The watch's Load Impact at the workout's end — its acute training load, the
     *  value the fitness screen prints — as the generic acute-load sample the
     *  dashboard's training-load widget trends. Millisecond timestamp. */
    static GenericTrainingLoadAcuteSample acuteLoadSampleOf(final long endTsSec, final int loadImpact) {
        final GenericTrainingLoadAcuteSample sample = new GenericTrainingLoadAcuteSample();
        sample.setTimestamp(endTsSec * 1000L);
        sample.setValue(loadImpact);
        return sample;
    }

    /** The watch's Base Fitness at the workout's end — its chronic training load —
     *  as the generic chronic-load sample. Millisecond timestamp. */
    static GenericTrainingLoadChronicSample chronicLoadSampleOf(final long endTsSec, final int baseFitness) {
        final GenericTrainingLoadChronicSample sample = new GenericTrainingLoadChronicSample();
        sample.setTimestamp(endTsSec * 1000L);
        sample.setValue(baseFitness);
        return sample;
    }

    /** One nightly HRV reading (RMSSD) as the generic HRV sample the HRV widget trends. Millisecond timestamp. */
    static GenericHrvValueSample hrvSampleOf(final long tsSec, final int rmssdMs) {
        final GenericHrvValueSample sample = new GenericHrvValueSample();
        sample.setTimestamp(tsSec * 1000L);
        sample.setValue(rmssdMs);
        return sample;
    }

    // ---------------------------------------------------------------- daily data import

    /**
     * Imports the daily-history dump's activity slots and sleep stages as
     * activity samples: every five-minute slot becomes one ACTIVITY sample,
     * every sleep stage a run of per-minute samples of the stage's kind —
     * the sleep session provider builds the nights from them. Slots inside
     * a night are skipped; only records newer than the last imported second
     * come in.
     */
    private void importDailyRecords(final File dumpFile) {
        if (dumpFile == null || !dumpFile.exists()) {
            LOG.info("COROS import: no daily record dump to import");
            return;
        }
        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            final Device device = DBHelper.getDevice(gbDevice, session);
            final User user = DBHelper.getUser(session);
            final byte[] raw;
            try {
                raw = readAll(dumpFile);
            } catch (final IOException e) {
                LOG.warn("COROS import: failed to read {}: {}", dumpFile, e.getMessage());
                return;
            }
            final CorosDailyRecordParser.DailyFile daily;
            try {
                daily = CorosDailyRecordParser.parse(raw);
            } catch (final IllegalArgumentException e) {
                LOG.warn("COROS import: dump is not a daily-history file: {}", e.getMessage());
                return;
            }
            final SharedPreferences devicePrefs = GBApplication.getDeviceSpecificSharedPrefs(gbDevice.getAddress());
            final long importedThrough = devicePrefs.getLong(PREF_DAILY_IMPORTED_TS, 0);
            final List<CorosActivitySample> samples =
                dailySamplesOf(daily, device.getId(), user.getId(), importedThrough);
            if (!samples.isEmpty()) {
                session.getCorosActivitySampleDao().insertOrReplaceInTx(samples);
            }
            // The watch's nightly HRV readings (RMSSD, one every ~10 minutes)
            // become the generic HRV samples the HRV widget trends; their own
            // marker dedups them (the upsert by timestamp is idempotent).
            final long hrvImportedThrough = devicePrefs.getLong(PREF_HRV_IMPORTED_TS, 0);
            final List<GenericHrvValueSample> hrvSamples = new ArrayList<>();
            for (final CorosDailyRecordParser.Hrv hrv : daily.hrvReadings) {
                if (hrv.ts() > hrvImportedThrough && hrv.rmssdMs() > 0) {
                    hrvSamples.add(hrvSampleOf(hrv.ts(), hrv.rmssdMs()));
                }
            }
            if (!hrvSamples.isEmpty()) {
                new GenericHrvValueSampleProvider(gbDevice, session)
                    .persistSamples(hrvSamples, getContext());
            }
            long hrvNewest = hrvImportedThrough;
            for (final CorosDailyRecordParser.Hrv hrv : daily.hrvReadings) {
                hrvNewest = Math.max(hrvNewest, hrv.ts());
            }
            if (hrvNewest > hrvImportedThrough) {
                devicePrefs.edit().putLong(PREF_HRV_IMPORTED_TS, hrvNewest).apply();
            }
            final long newest = newestDailyTs(daily);
            if (newest > importedThrough) {
                devicePrefs.edit().putLong(PREF_DAILY_IMPORTED_TS, newest).apply();
            }
            LOG.info("COROS import: {} daily samples, {} hrv ({} slots, {} sleeps, {} heart rates, {} ignored); through {}",
                samples.size(), hrvSamples.size(), daily.activitySlots.size(), daily.sleeps.size(),
                daily.heartRates.size(), daily.ignoredRecords, newest);
        } catch (final Exception e) {
            LOG.error("COROS import: daily failed", e);
        }
    }

    /** The samples of the daily dump newer than {@code importedThrough}, in time order. */
    static List<CorosActivitySample> dailySamplesOf(final CorosDailyRecordParser.DailyFile daily,
                                                    final long deviceId, final long userId,
                                                    final long importedThrough) {
        final TreeMap<Long, Integer> heartRates = new TreeMap<>();
        for (final CorosDailyRecordParser.HeartRate heartRate : daily.heartRates) {
            heartRates.put(heartRate.ts(), heartRate.bpm());
        }
        final List<CorosActivitySample> samples = new ArrayList<>();
        for (final CorosDailyRecordParser.Sleep sleep : daily.sleeps) {
            final List<CorosDailyRecordParser.SleepStage> stages = sleep.getStages();
            // The record ends with a zero-length stage; only the last stage
            // spanning a minute gets trimmed.
            int lastWithSamples = -1;
            for (int index = 0; index < stages.size(); index++) {
                final long end = index + 1 < stages.size()
                    ? stages.get(index + 1).ts() : sleep.getEndTs();
                if (end - stages.get(index).ts() >= 60) {
                    lastWithSamples = index;
                }
            }
            for (int index = 0; index < stages.size(); index++) {
                final CorosDailyRecordParser.SleepStage stage = stages.get(index);
                final long stageEnd = index + 1 < stages.size()
                    ? stages.get(index + 1).ts() : sleep.getEndTs();
                if (stageEnd - stage.ts() < 60) {
                    continue;
                }
                // One sample per minute; the runs are placed so the sleep
                // session segmenter measures every stage exactly.
                final long from = index == 0 ? stage.ts() : stage.ts() + 60;
                final long to = index == lastWithSamples ? stageEnd - 60 : stageEnd;
                final int rawKind = activityKindOf(stage.kind()).getCode();
                for (long ts = from; ts <= to; ts += 60) {
                    if (ts <= importedThrough) {
                        continue;
                    }
                    samples.add(dailySample(ts, deviceId, userId, rawKind, 0, 0, 0,
                        heartRateAt(heartRates, ts)));
                }
            }
        }
        for (final CorosDailyRecordParser.ActivitySlot slot : daily.activitySlots) {
            if (slot.endTs() <= importedThrough) {
                continue;
            }
            if (insideSleep(daily.sleeps, slot)) {
                continue;
            }
            final long length = Math.max(slot.endTs() - slot.startTs(), 1);
            samples.add(dailySample(slot.startTs(), deviceId, userId,
                ActivityKind.ACTIVITY.getCode(),
                Math.round(slot.activeSeconds() * 255f / length),
                slot.steps(), slot.calories(), heartRateAt(heartRates, slot.startTs())));
        }
        samples.sort((a, b) -> Integer.compare(a.getTimestamp(), b.getTimestamp()));
        return samples;
    }

    /** The newest second the daily dump holds a record for. */
    static long newestDailyTs(final CorosDailyRecordParser.DailyFile daily) {
        long newest = 0;
        for (final CorosDailyRecordParser.HeartRate heartRate : daily.heartRates) {
            newest = Math.max(newest, heartRate.ts());
        }
        for (final CorosDailyRecordParser.ActivitySlot slot : daily.activitySlots) {
            newest = Math.max(newest, slot.endTs());
        }
        for (final CorosDailyRecordParser.Sleep sleep : daily.sleeps) {
            newest = Math.max(newest, sleep.getEndTs());
        }
        return newest;
    }

    private static CorosActivitySample dailySample(final long ts, final long deviceId, final long userId,
                                                   final int rawKind, final int rawIntensity, final int steps,
                                                   final int activeCalories, final Integer heartRate) {
        final CorosActivitySample sample = new CorosActivitySample();
        sample.setTimestamp((int) ts);
        sample.setDeviceId(deviceId);
        sample.setUserId(userId);
        sample.setRawKind(rawKind);
        sample.setRawIntensity(rawIntensity);
        sample.setSteps(steps);
        sample.setActiveCalories(activeCalories);
        sample.setDistanceM(0);
        sample.setSpeedX360(0);
        sample.setCadenceRpm(0);
        sample.setPowerW(0);
        sample.setAltitudeM(0);
        sample.setHeartRate(heartRate == null ? 0 : heartRate);
        return sample;
    }

    /** The watch's sleep stage to a Gadgetbridge sleep kind. */
    private static ActivityKind activityKindOf(final CorosDailyRecordParser.SleepStageKind kind) {
        return switch (kind) {
            case AWAKE -> ActivityKind.AWAKE_SLEEP;
            case LIGHT -> ActivityKind.LIGHT_SLEEP;
            case DEEP -> ActivityKind.DEEP_SLEEP;
            case REM -> ActivityKind.REM_SLEEP;
        };
    }

    /** Whether the slot lies inside one of the watch's nights. */
    private static boolean insideSleep(final List<CorosDailyRecordParser.Sleep> sleeps,
                                       final CorosDailyRecordParser.ActivitySlot slot) {
        for (final CorosDailyRecordParser.Sleep sleep : sleeps) {
            if (slot.startTs() < sleep.getEndTs() && slot.endTs() > sleep.getStartTs()) {
                return true;
            }
        }
        return false;
    }

    /** The heart rate nearest to {@code ts}, or null when no minute reading is close enough. */
    @Nullable
    private static Integer heartRateAt(final TreeMap<Long, Integer> values, final long ts) {
        final Long floor = values.floorKey(ts);
        final Long ceiling = values.ceilingKey(ts);
        final Long nearest =
            floor != null && (ceiling == null || ts - floor <= ceiling - ts) ? floor : ceiling;
        if (nearest == null || Math.abs(nearest - ts) > MAX_DAILY_HR_AGE_SEC) {
            return null;
        }
        return values.get(nearest);
    }

    /** The channel's samples as second -> value; later segments win. */
    private static TreeMap<Long, Integer> seriesValuesOf(final CorosSportRecordParser.Session session,
                                                         final int channel) {
        final TreeMap<Long, Integer> values = new TreeMap<>();
        for (final CorosSeriesDecoder.Segment segment : session.series) {
            if (segment.channel() != channel || segment.group() != 0) {
                continue;
            }
            for (int i = 0; i < segment.values().length; i++) {
                values.put(segment.startTs() + (long) i * Math.max(segment.intervalSec(), 1), segment.values()[i]);
            }
        }
        return values;
    }

    /** The value at ts, or 0 when the channel has nothing within maxAgeSec. */
    private static int valueAt(final TreeMap<Long, Integer> values, final long ts, final long maxAgeSec) {
        final Long floor = values.floorKey(ts);
        final Long ceiling = values.ceilingKey(ts);
        final Long nearest = floor != null && (ceiling == null || ts - floor <= ceiling - ts) ? floor : ceiling;
        if (nearest == null || Math.abs(nearest - ts) > maxAgeSec) {
            return 0;
        }
        return values.get(nearest);
    }

    /** The summary of this exact session, or null when there is none. */
    private BaseActivitySummary findSummary(final DaoSession session, final Device device,
                                            final User user,
                                            final CorosSportRecordParser.Session parsed) {
        final List<BaseActivitySummary> summaries = session.getBaseActivitySummaryDao().queryBuilder()
            .where(BaseActivitySummaryDao.Properties.StartTime.eq(new Date(parsed.startTs * 1000L)))
            .where(BaseActivitySummaryDao.Properties.DeviceId.eq(device.getId()))
            .where(BaseActivitySummaryDao.Properties.UserId.eq(user.getId()))
            .build().list();
        if (summaries.isEmpty()) {
            return null;
        }
        if (summaries.size() > 1) {
            LOG.warn("COROS import: multiple summaries for startTs {}", parsed.startTs);
        }
        return summaries.get(0);
    }

    /** A new summary bound to this device and user. */
    private static BaseActivitySummary newSummary(final DaoSession session, final Device device, final User user) {
        final BaseActivitySummary summary = new BaseActivitySummary();
        summary.setDevice(device);
        summary.setUser(user);
        return summary;
    }

    /**
     * The start record's device sport type to a Gadgetbridge kind, as the
     * firmware numbers them (the table CorosLink documents): 0 run, 1 indoor
     * run, 2 open water, 3 pool swim, 4 bike, 5 trail run, 6 indoor bike,
     * 7 mountain climb, 8 hike, 9 gym cardio, 10 gps cardio, 11 snowboard,
     * 12 ski, 13 xc ski, 14 track run, 16 strength, 17 rowing, 18 indoor
     * rowing, 19 whitewater, 20 flatwater, 21 windsurfing, 22 speedsurfing,
     * 23 ski touring, 24 climb, 26 walk, 27 indoor climb, 28 jump rope,
     * 29 custom, 30-33 mountain/gravel/e-bikes, 34-35 kayak/sup, 36
     * bouldering, 38 climb stairs. Everything else stays UNKNOWN.
     */
    private static ActivityKind activityKindOf(final int deviceSportType) {
        return switch (deviceSportType) {
            case 0, 5, 14 -> ActivityKind.RUNNING;
            case 1 -> ActivityKind.TREADMILL;
            case 2 -> ActivityKind.SWIMMING_OPENWATER;
            case 3 -> ActivityKind.POOL_SWIM;
            case 4, 30, 31 -> ActivityKind.CYCLING;
            case 6 -> ActivityKind.INDOOR_CYCLING;
            case 32, 33 -> ActivityKind.E_BIKE;
            case 7 -> ActivityKind.MOUNTAINEERING;
            case 8 -> ActivityKind.HIKING;
            case 9 -> ActivityKind.CARDIO;
            case 10 -> ActivityKind.EXERCISE;
            case 11 -> ActivityKind.SNOWBOARDING;
            case 12 -> ActivityKind.SKIING;
            case 13 -> ActivityKind.XC_CLASSIC_SKI;
            case 16 -> ActivityKind.STRENGTH_TRAINING;
            case 17 -> ActivityKind.ROWING;
            case 18 -> ActivityKind.ROWING_MACHINE;
            case 19, 20, 21, 22, 34, 35 -> ActivityKind.PADDLING;
            case 23 -> ActivityKind.SKIING;
            case 24 -> ActivityKind.CLIMBING;
            case 26 -> ActivityKind.WALKING;
            case 27 -> ActivityKind.CLIMB_INDOOR;
            case 28 -> ActivityKind.JUMP_ROPING;
            case 36 -> ActivityKind.BOULDERING;
            case 38 -> ActivityKind.STAIR_STEPPER;
            default -> ActivityKind.UNKNOWN;
        };
    }

    /** The average of the channel's positive samples, or null when the
     *  series holds none. The dynamics channels sample every 2 s; the zeros
     *  of the pause edges are left out of the average, the way the official
     *  export's session averages do. */
    private static Double averagePositiveOf(final CorosSportRecordParser.Session parsed,
                                            final int channel, final int group) {
        long sum = 0;
        long count = 0;
        for (final CorosSeriesDecoder.Segment segment : parsed.series) {
            if (segment.channel() != channel || segment.group() != group) {
                continue;
            }
            for (final int value : segment.values()) {
                if (value > 0) {
                    sum += value;
                    count++;
                }
            }
        }
        return count == 0 ? null : (double) sum / count;
    }

    /** The summary values, as the workouts screen renders them. Fields the
     *  file does not carry stay null and are simply not added. Distance and
     *  calories are only rendered when they are physiologically possible:
     *  the summary layouts validated so far cover runs, swims and strength
     *  trainings; other sports fill the same fields with something else. */
    static ActivitySummaryData summaryDataOf(final CorosSportRecordParser.Session parsed) {
        final ActivitySummaryData data = new ActivitySummaryData();
        final double hours = parsed.timerSec / 3600.0;
        final boolean distancePlausible = parsed.distanceM > 0
            && parsed.distanceM / Math.max(parsed.timerSec, 1.0) <= MAX_PLAUSIBLE_SPEED_MPS;
        final boolean caloriesPlausible = parsed.calories > 0 && parsed.calories <= 10000
            && (hours <= 0 || parsed.calories / hours <= MAX_PLAUSIBLE_KCAL_PER_HOUR);
        if (parsed.distanceM > 0 && !distancePlausible || parsed.calories > 0 && !caloriesPlausible) {
            LOG.info("COROS import: implausible summary for {} (sport {}): dist {} m, kcal {}, timer {} s",
                parsed.watchActivityId, parsed.deviceSportType, parsed.distanceM, parsed.calories, parsed.timerSec);
        }
        if (distancePlausible) {
            data.add(ActivitySummaryEntries.DISTANCE_METERS, parsed.distanceM, ActivitySummaryEntries.UNIT_METERS);
        }
        if (caloriesPlausible) {
            data.add(ActivitySummaryEntries.CALORIES_BURNT, parsed.calories, ActivitySummaryEntries.UNIT_KCAL);
        }
        if (parsed.timerSec > 0) {
            data.add(ActivitySummaryEntries.ACTIVE_SECONDS, parsed.timerSec, ActivitySummaryEntries.UNIT_SECONDS);
        }
        if (parsed.avgHr != null) {
            data.add(ActivitySummaryEntries.HR_AVG, parsed.avgHr, ActivitySummaryEntries.UNIT_BPM);
        }
        if (parsed.maxHr != null) {
            data.add(ActivitySummaryEntries.HR_MAX, parsed.maxHr, ActivitySummaryEntries.UNIT_BPM);
        }
        if (parsed.minHr != null) {
            data.add(ActivitySummaryEntries.HR_MIN, parsed.minHr, ActivitySummaryEntries.UNIT_BPM);
        }
        if (parsed.avgPower != null) {
            data.add(ActivitySummaryEntries.AVG_POWER, parsed.avgPower, ActivitySummaryEntries.UNIT_WATT);
        }
        if (parsed.ascentM != null) {
            data.add(ActivitySummaryEntries.ELEVATION_GAIN, parsed.ascentM, ActivitySummaryEntries.UNIT_METERS);
        }
        if (parsed.descentM != null) {
            data.add(ActivitySummaryEntries.ELEVATION_LOSS, parsed.descentM, ActivitySummaryEntries.UNIT_METERS);
        }
        if (parsed.avgTemperature != null) {
            data.add(ActivitySummaryEntries.TEMPERATURE_AVG, parsed.avgTemperature, ActivitySummaryEntries.UNIT_CELSIUS);
        }
        if (distancePlausible && parsed.timerSec > 0) {
            data.add(ActivitySummaryEntries.SPEED_AVG, parsed.distanceM / parsed.timerSec,
                ActivitySummaryEntries.UNIT_METERS_PER_SECOND);
            if (ActivityKind.isPaceActivity(activityKindOf(parsed.deviceSportType))) {
                data.add(ActivitySummaryEntries.PACE_AVG_SECONDS_KM,
                    parsed.timerSec * 1000.0 / parsed.distanceM,
                    ActivitySummaryEntries.UNIT_SECONDS_PER_KM);
            }
        }
        if (!parsed.laps.isEmpty()) {
            data.add("corosLaps", parsed.laps.size(), ActivitySummaryEntries.UNIT_LAPS);
        }
        // Running dynamics averages, so the FIT export's session message
        // carries avg_stance_time, avg_vertical_oscillation,
        // avg_vertical_ratio and avg_step_length (as the official one does).
        final Double avgStanceTime = averagePositiveOf(parsed,
            CorosSeriesDecoder.CHANNEL_DYNAMICS, 1);
        if (avgStanceTime != null) {
            data.add(ActivitySummaryEntries.AVG_GROUND_CONTACT_TIME, avgStanceTime,
                ActivitySummaryEntries.UNIT_MILLISECONDS);
        }
        final Double avgOscillation = averagePositiveOf(parsed,
            CorosSeriesDecoder.CHANNEL_DYNAMICS, 3);
        if (avgOscillation != null) {
            data.add(ActivitySummaryEntries.AVG_VERTICAL_OSCILLATION, avgOscillation,
                ActivitySummaryEntries.UNIT_MM);
        }
        final Double avgRatio = averagePositiveOf(parsed,
            CorosSeriesDecoder.CHANNEL_DYNAMICS, 4);
        if (avgRatio != null) {
            data.add(ActivitySummaryEntries.AVG_VERTICAL_RATIO, avgRatio / 10,
                ActivitySummaryEntries.UNIT_PERCENTAGE);
        }
        final Double avgStepLength = averagePositiveOf(parsed,
            CorosSeriesDecoder.CHANNEL_STEP_LENGTH, 0);
        if (avgStepLength != null) {
            data.add(ActivitySummaryEntries.STEP_LENGTH_AVG, avgStepLength * 10,
                ActivitySummaryEntries.UNIT_MM);
        }
        final CorosSportRecordParser.Training training = parsed.training;
        if (training != null) {
            if (training.trainingLoad > 0) {
                data.add(ActivitySummaryEntries.TRAINING_LOAD, training.trainingLoad, ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.aerobicEffect > 0) {
                data.add(ActivitySummaryEntries.TRAINING_EFFECT_AEROBIC, training.aerobicEffect / 10.0,
                    ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.anaerobicEffect > 0) {
                data.add(ActivitySummaryEntries.TRAINING_EFFECT_ANAEROBIC, training.anaerobicEffect / 10.0,
                    ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.recoverySec > 0) {
                data.add("corosRecoverySeconds", training.recoverySec, ActivitySummaryEntries.UNIT_SECONDS);
            }
            if (training.sevenDayLoad > 0) {
                data.add("corosSevenDayLoad", training.sevenDayLoad, ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.baseFitness > 0) {
                data.add("corosBaseFitness", training.baseFitness, ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.loadImpact > 0) {
                data.add("corosLoadImpact", training.loadImpact, ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.baseFitness > 0 && training.fatigue != 0) {
                data.add("corosFatigue", training.fatigue, ActivitySummaryEntries.UNIT_NONE);
            }
            if (training.vo2max != null && training.vo2max >= MIN_PLAUSIBLE_VO2MAX
                && training.vo2max <= MAX_PLAUSIBLE_VO2MAX) {
                data.add(ActivitySummaryEntries.MAXIMUM_OXYGEN_UPTAKE, training.vo2max,
                    ActivitySummaryEntries.UNIT_ML_KG_MIN);
            }
        }
        return data;
    }

    private static byte[] readAll(final File file) throws IOException {
        final long length = file.length();
        if (length < 0 || length > 64L * 1024 * 1024) {
            throw new IOException("implausible dump size: " + length);
        }
        final byte[] out = new byte[(int) length];
        try (FileInputStream in = new FileInputStream(file)) {
            int read = 0;
            while (read < out.length) {
                final int n = in.read(out, read, out.length - read);
                if (n < 0) {
                    throw new IOException("dump truncated at " + read + " of " + out.length);
                }
                read += n;
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- other commands

    @Override
    public void onSetTime() {
        if (!gbDevice.isInitialized()) {
            return;
        }
        final long now = System.currentTimeMillis();
        final int offsetMinutes = ZoneId.systemDefault()
            .getRules().getOffset(Instant.now()).getTotalSeconds() / 60;
        final ByteBuffer payload = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt((int) (now / 1000 - CorosProtocol.MOBILE_EPOCH));
        payload.put((byte) (offsetMinutes / 30));
        payload.put((byte) (offsetMinutes / 15));
        payload.put((byte) (is24HourClock() ? 0 : 1));
        payload.putShort((short) (now % 1000));
        final TransactionBuilder builder = createTransactionBuilder("set time");
        writeFrames(builder, "set time", 0x8C, payload.array());
        builder.queue();
    }

    @Override
    public void onFindDevice(final boolean start) {
        if (start) {
            sendCommand("find device", CorosProtocol.findDevice());
        }
    }

    @Override
    public void onNotification(final NotificationSpec notification) {
        if (!isConnected() || getCharacteristic(CHARACTERISTIC_NOTIFICATION_WRITE) == null) {
            return;
        }
        final byte[] command = CorosProtocol.notification(
            notification.getSourceAppId(),
            notification.getSender() != null ? notification.getSender() : notification.getTitle(),
            notification.getBody(),
            getMTU() - 3);
        if (command == null) {
            LOG.warn("COROS notification exceeds the negotiated ATT payload or contains unsupported fields");
            return;
        }
        final TransactionBuilder builder = createTransactionBuilder("send notification");
        builder.write(CHARACTERISTIC_NOTIFICATION_WRITE, command);
        builder.queue();
    }

    @Override
    public void onFactoryReset() {
        sendCommand("factory reset", CorosProtocol.factoryReset());
    }

    @Override
    public void onSendConfiguration(final String config) {
        switch (config) {
            case DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO:
            case DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO_START:
            case DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO_END:
                final boolean enabled = DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_SCHEDULED.equals(
                    getDevicePrefs().getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO,
                        DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_OFF));
                final LocalTime start = getDevicePrefs().getLocalTime(
                    DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO_START, "22:00");
                final LocalTime end = getDevicePrefs().getLocalTime(
                    DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_NOAUTO_END, "06:00");
                sendCommand("set do not disturb", CorosProtocol.doNotDisturb(enabled,
                    start.getHour(), start.getMinute(), end.getHour(), end.getMinute()));
                break;
            default:
                super.onSendConfiguration(config);
        }
    }

    private void sendCommand(final String task, final byte[] command) {
        if (!isConnected()) {
            return;
        }
        final TransactionBuilder builder = createTransactionBuilder(task);
        builder.write(CHARACTERISTIC_CONTROL_WRITE, command);
        builder.queue();
    }
}
