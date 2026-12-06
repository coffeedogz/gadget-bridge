/*  Copyright (C) 2026 José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.concentus.OpusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.audiorecordings.AudioRecordingsActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.repository.AudioRecordingsRepository;
import nodomain.freeyourgadget.gadgetbridge.entities.AudioRecording;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services.ZeppOsVoiceServiceBridge;
import nodomain.freeyourgadget.gadgetbridge.util.AudioUtils;

/**
 * Passive capture of the Xiaomi "voice" channel (characteristic 1314f006-..., service
 * 1314f000-...) used by the Mi Watch Color (Sport) for Alexa.
 *
 * The watch sends Xiaomi chunked transfers on this characteristic (reassembled by
 * {@link XiaomiCharacteristicV1}, which also takes care of the flow-control acks). Each
 * reassembled payload contains one or more VoiceModel messages:
 *
 * <pre>
 * [00 magic][type:1][len:2 big-endian][data:len]
 * </pre>
 *
 * where type 1 = control (recording start/end marker), type 2 = audio and type 4 = session end.
 *
 * Audio messages carry one or more concatenated bare Opus packets of fixed size
 * ({@value #OPUS_PACKET_SIZE} bytes = 20 ms each, 16 kHz mono, TOC 0xB8): observed message
 * lengths are multiples of the packet size (80, 160, 240, 320, 400 bytes). Opus packets are
 * not self-delimiting within a concatenated stream, so they must be split at fixed boundaries
 * before decoding - decoding the whole message as a single packet only yields the first
 * 20 ms frame (the Opus range decoder self-terminates) and loses the rest of the audio.
 *
 * Audio packets are accumulated per session and, when the session ends (type 1/4 marker
 * or inactivity timeout), decoded to PCM with Concentus and saved as a WAV file under the
 * device export directory, indexed for the "Audio recordings" UI.
 *
 * If a voice service app is configured (device preferences {@code voice_service_package} /
 * {@code voice_service_class}, the same contract the Zepp OS and Fossil HR assistant flows
 * use), each session is additionally forwarded to that app over
 * {@link ZeppOsVoiceServiceBridge}: the raw Opus packets are sent as they arrive, and the
 * app's text reply is shown on the watch as a Gadgetbridge notification.
 *
 * Note: the watch only notifies this channel while an Alexa recording burst is active,
 * so capture is purely passive - Gadgetbridge cannot start a recording remotely.
 */
public class XiaomiVoiceService implements XiaomiChannelHandler {
    private static final Logger LOG = LoggerFactory.getLogger(XiaomiVoiceService.class);

    // VoiceModel message format
    private static final byte VOICE_MODEL_MAGIC = 0x00;
    private static final int VOICE_MODEL_TYPE_CONTROL = 1;
    private static final int VOICE_MODEL_TYPE_AUDIO = 2;
    private static final int VOICE_MODEL_TYPE_END = 4;

    /**
     * Size of each Opus packet inside a voice model audio message. The watch encodes with a
     * fixed packetization: every 20 ms Opus frame (TOC 0xB8) is exactly this many bytes, and
     * audio messages concatenate whole packets without per-packet framing.
     */
    private static final int OPUS_PACKET_SIZE = 80;

    // If no voice model message arrives for this long, assume the recording burst ended
    private static final long SESSION_TIMEOUT_MS = 3000L;

    private final XiaomiSupport xiaomiSupport;
    private final GBDevice gbDevice;
    private final Context context;

    // Session state, guarded by sessionLock
    private final Object sessionLock = new Object();
    private final List<byte[]> currentSession = new ArrayList<>();
    private long sessionStartTimestamp = 0L;
    private boolean sessionOpen = false;

    // The inactivity timeout runs on a dedicated thread: finalizing a session does file
    // and database work and must not block the main looper nor the BLE thread longer
    // than strictly necessary
    private final HandlerThread timeoutThread;
    private final Handler timeoutHandler;
    private final Runnable timeoutTask = this::onSessionTimeout;

    // Forwards the session to an external voice service app, if one is configured
    private final ZeppOsVoiceServiceBridge voiceBridge;

    public XiaomiVoiceService(final XiaomiSupport xiaomiSupport) {
        this.xiaomiSupport = xiaomiSupport;
        this.gbDevice = xiaomiSupport.getDevice();
        this.context = xiaomiSupport.getContext();
        this.timeoutThread = new HandlerThread("XiaomiVoiceService");
        this.timeoutThread.start();
        this.timeoutHandler = new Handler(this.timeoutThread.getLooper());
        this.voiceBridge = new ZeppOsVoiceServiceBridge(context, new ZeppOsVoiceServiceBridge.Callback() {
            @Override
            public void onVoiceServiceReply(final String title, final String subtitle, final String text) {
                sendReplyNotification(title, subtitle, text);
            }

            @Override
            public void onVoiceServiceError(final String message) {
                sendReplyNotification(null, null, message);
            }
        });
    }

    @Override
    public void handle(final byte[] payload) {
        parseVoiceModel(payload);

        // (re)schedule the inactivity timeout while a session is open
        synchronized (sessionLock) {
            timeoutHandler.removeCallbacks(timeoutTask);
            if (sessionOpen) {
                timeoutHandler.postDelayed(timeoutTask, SESSION_TIMEOUT_MS);
            }
        }
    }

    /** Parse a sequence of VoiceModel messages, updating the current session state. */
    private void parseVoiceModel(final byte[] payload) {
        for (final VoiceMessage message : parseVoiceModelMessages(payload)) {
            switch (message.type) {
                case VOICE_MODEL_TYPE_CONTROL:
                    // Recording marker: close the previous session (if any) and open a new one
                    endSession();
                    startSession();
                    break;
                case VOICE_MODEL_TYPE_AUDIO:
                    if (!isSessionOpen()) {
                        // Safety net: audio without a preceding control marker
                        startSession();
                    }
                    for (final byte[] packet : splitOpusPackets(message.data)) {
                        appendPacket(packet);
                    }
                    break;
                case VOICE_MODEL_TYPE_END:
                    endSession();
                    break;
                default:
                    LOG.debug("Unknown voice model message type {}, ignoring {} bytes", message.type, message.data.length);
            }
        }
    }

    /** A single VoiceModel message extracted from a reassembled chunk payload. */
    static final class VoiceMessage {
        final int type;
        final byte[] data;

        VoiceMessage(final int type, final byte[] data) {
            this.type = type;
            this.data = data;
        }
    }

    /**
     * Splits an audio message payload into the fixed-size Opus packets it concatenates. Any
     * trailing bytes that do not form a complete packet are dropped (with a warning): this
     * should never happen with well-formed messages, whose length is a multiple of
     * {@value #OPUS_PACKET_SIZE}.
     */
    static List<byte[]> splitOpusPackets(final byte[] audioData) {
        final List<byte[]> packets = new ArrayList<>();

        if (audioData.length % OPUS_PACKET_SIZE != 0) {
            LOG.warn("Audio message length {} is not a multiple of the Opus packet size {}, "
                            + "dropping {} trailing byte(s)",
                    audioData.length, OPUS_PACKET_SIZE, audioData.length % OPUS_PACKET_SIZE);
        }

        for (int offset = 0; offset + OPUS_PACKET_SIZE <= audioData.length; offset += OPUS_PACKET_SIZE) {
            packets.add(Arrays.copyOfRange(audioData, offset, offset + OPUS_PACKET_SIZE));
        }

        return packets;
    }

    /**
     * Parses a sequence of VoiceModel messages from one reassembled chunk payload, stopping at
     * the first malformed or truncated message.
     */
    static List<VoiceMessage> parseVoiceModelMessages(final byte[] payload) {
        final List<VoiceMessage> messages = new ArrayList<>();

        int offset = 0;
        while (offset + 4 <= payload.length) {
            if (payload[offset] != VOICE_MODEL_MAGIC) {
                LOG.warn("Invalid voice model magic {} at offset {}, dropping the rest of the payload",
                        payload[offset], offset);
                return messages;
            }

            final int type = payload[offset + 1];
            final int length = ((payload[offset + 2] & 0xFF) << 8) | (payload[offset + 3] & 0xFF);
            if (offset + 4 + length > payload.length) {
                LOG.warn("Truncated voice model message (type {}, expected {} bytes, {} available)",
                        type, length, payload.length - offset - 4);
                return messages;
            }

            messages.add(new VoiceMessage(type, Arrays.copyOfRange(payload, offset + 4, offset + 4 + length)));
            offset += 4 + length;
        }

        return messages;
    }

    private boolean isSessionOpen() {
        synchronized (sessionLock) {
            return sessionOpen;
        }
    }

    private void startSession() {
        synchronized (sessionLock) {
            if (sessionOpen) {
                LOG.debug("Voice session already open, ignoring start marker");
                return;
            }
            sessionOpen = true;
            sessionStartTimestamp = System.currentTimeMillis();
            currentSession.clear();
            LOG.info("Voice session started");
        }

        // Bind the external voice service (if configured) for this session. The bridge
        // buffers frames until the service connects, so audio arriving immediately is kept.
        final SharedPreferences deviceSpecificPrefs = GBApplication.getDeviceSpecificSharedPrefs(gbDevice.getAddress());
        final String servicePackage = deviceSpecificPrefs.getString(DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_PACKAGE, "");
        final String serviceClass = deviceSpecificPrefs.getString(DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_CLASS, "");
        if (ZeppOsVoiceServiceBridge.isConfigured(servicePackage, serviceClass)) {
            if (!voiceBridge.start(servicePackage, serviceClass)) {
                LOG.warn("Could not bind voice service {}/{}", servicePackage, serviceClass);
            }
        }
    }

    private void appendPacket(final byte[] packet) {
        synchronized (sessionLock) {
            currentSession.add(packet);
        }
        // Forward to the voice service as it arrives (no-op when no service session is active)
        voiceBridge.sendVoiceFrame(packet);
    }

    /** Close the current session, decoding and saving it if it contains audio. */
    private void endSession() {
        final List<byte[]> packets;
        final long timestamp;

        synchronized (sessionLock) {
            if (!sessionOpen && currentSession.isEmpty()) {
                return;
            }
            sessionOpen = false;
            timeoutHandler.removeCallbacks(timeoutTask);
            packets = new ArrayList<>(currentSession);
            currentSession.clear();
            timestamp = sessionStartTimestamp;
        }

        // Tell the voice service the recording ended and wait for its reply (shown as a
        // notification). Done even for an empty session: the service may still want to answer.
        if (voiceBridge.isActive()) {
            voiceBridge.end();
        }

        if (packets.isEmpty()) {
            // Empty session (e.g. a trailing end marker): nothing to save
            return;
        }

        saveSession(packets, timestamp);
    }

    /** Show the voice service's text reply on the watch as a Gadgetbridge notification. */
    private void sendReplyNotification(final String title, final String subtitle, final String text) {
        final NotificationSpec spec = new NotificationSpec();
        spec.setTitle(title == null || title.isEmpty()
                ? context.getString(R.string.voice_service)
                : title);

        final String body;
        if (subtitle == null || subtitle.isEmpty()) {
            body = text == null ? "" : text;
        } else {
            body = text == null || text.isEmpty() ? subtitle : subtitle + "\n" + text;
        }
        spec.setBody(body);
        spec.setSourceName(context.getString(R.string.app_name));

        xiaomiSupport.onNotification(spec);
    }

    private void onSessionTimeout() {
        LOG.debug("Voice session inactivity timeout, finalizing");
        endSession();
    }

    /** Decode the session Opus packets and save them as a WAV file + database entry. */
    private void saveSession(final List<byte[]> packets, final long timestamp) {
        LOG.info("Finalizing voice session: {} Opus packets", packets.size());

        try {
            final byte[] pcm = AudioUtils.decodeOpusPackets(packets);
            if (pcm.length == 0) {
                LOG.warn("Voice session decoded to 0 samples, not saving");
                return;
            }

            final File exportDir = new File(
                    gbDevice.getDeviceCoordinator().getWritableExportDirectory(gbDevice, true),
                    "alexa");
            if (!exportDir.isDirectory() && !exportDir.mkdirs()) {
                throw new IOException("Cannot create " + exportDir);
            }

            final SimpleDateFormat fileStampFormat = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
            final String stamp = fileStampFormat.format(new Date(timestamp));
            File target = new File(exportDir, "alexa_" + stamp + ".wav");
            // Avoid collisions if two sessions end within the same second
            for (int counter = 1; counter <= 100 && target.exists(); counter++) {
                target = new File(exportDir, "alexa_" + stamp + "_" + counter + ".wav");
            }

            try (FileOutputStream out = new FileOutputStream(target)) {
                AudioUtils.writeWavHeader(pcm.length, out);
                out.write(pcm);
            }

            final AudioRecording recording = new AudioRecording();
            recording.setRecordingId(UUID.randomUUID().toString());
            recording.setTimestamp(timestamp);
            recording.setLabel("Alexa " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(timestamp)));
            recording.setPath(target.getAbsolutePath());
            recording.setDuration((int) ((pcm.length / 2L) * 1000L / AudioUtils.VOICE_SAMPLE_RATE));
            AudioRecordingsRepository.insertOrReplace(gbDevice, recording);

            LOG.info("Saved voice recording {} ({} packets, {} ms)", target, packets.size(),
                    recording.getDuration());

            LocalBroadcastManager.getInstance(context).sendBroadcast(
                    new Intent(AudioRecordingsActivity.ACTION_FETCH_FINISH));
        } catch (final OpusException e) {
            LOG.error("Failed to decode voice session", e);
        } catch (final IOException e) {
            LOG.error("Failed to save voice session", e);
        }
    }

    /** Discard any pending session state (called on (re)initialization). */
    public void reset() {
        voiceBridge.stop();
        synchronized (sessionLock) {
            sessionOpen = false;
            sessionStartTimestamp = 0L;
            currentSession.clear();
            timeoutHandler.removeCallbacks(timeoutTask);
        }
    }

    /** Let a pending timeout finalize the current session, then shut the thread down. */
    public void dispose() {
        voiceBridge.stop();
        timeoutThread.quitSafely();
    }
}