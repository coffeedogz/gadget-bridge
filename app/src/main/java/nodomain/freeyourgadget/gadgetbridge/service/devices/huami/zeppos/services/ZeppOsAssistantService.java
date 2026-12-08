/*  Copyright (C) 2023-2024 Andreas Shimokawa, José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.services;

import static nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_LANGUAGE;
import static nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_PACKAGE;
import static nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_CLASS;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.telephony.SmsManager;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.annotation.Nullable;

import org.concentus.OpusDecoder;
import org.concentus.OpusException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import com.naman14.androidlame.AndroidLame;
import com.naman14.androidlame.LameBuilder;
import dev.ffmpegkit.whisper.WhisperResult;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsUtils;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.huami.zeppos.ZeppOsCoordinator;
import nodomain.freeyourgadget.gadgetbridge.model.CalendarEventSpec;
import nodomain.freeyourgadget.gadgetbridge.model.WeatherSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsConsole;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsSupport;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.AbstractZeppOsService;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huami.zeppos.ZeppOsTransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

public class ZeppOsAssistantService extends AbstractZeppOsService implements ZeppOsVoiceServiceBridge.Callback {
    private static final Logger LOG = LoggerFactory.getLogger(ZeppOsAssistantService.class);

    public static final short ENDPOINT_ALEXA = 0x0011;
    public static final short ENDPOINT_ZEPP_FLOW = 0x004a;

    private static final byte CMD_START = 0x01;
    private static final byte CMD_END = 0x02;
    private static final byte CMD_START_ACK = 0x03;
    private static final byte CMD_VOICE_DATA = 0x05;
    private static final byte CMD_TRIGGERED = 0x06;
    private static final byte CMD_TRANSCRIPT = 0x07;
    private static final byte CMD_REPLY_COMPLEX = 0x08;
    private static final byte CMD_REPLY_SIMPLE = 0x09;
    private static final byte CMD_REPLY_VOICE = 0x0a;
    private static final byte CMD_REPLY_VOICE_MORE = 0x0b;
    // Flow command envelope used by the official app. The length is a uint32
    // little-endian and includes the trailing NUL. This matters for URIs over
    // 255 bytes (calendar, weather, app/onceContext).
    private static final byte CMD_TIMER = 0x16;
    private static final byte CMD_FLOW_TASK = 0x18;
    private static final byte CMD_FLOW_RESPONSE = 0x17;
    private static final byte CMD_FLOW_READY = 0x0e;
    private static final byte CMD_ERROR = 0x0f;
    private static final byte CMD_SESSION_CONTROL = 0x0c;
    private static final byte CMD_SESSION_CONTROL_ACK = 0x0d;
    private static final byte CMD_LANGUAGES_REQUEST = 0x10;
    private static final byte CMD_LANGUAGES_RESPONSE = 0x11;
    private static final byte CMD_SET_LANGUAGE = 0x12;
    private static final byte CMD_SET_LANGUAGE_ACK = 0x13;
    private static final byte CMD_CAPABILITIES_REQUEST = 0x20;
    private static final byte CMD_CAPABILITIES_RESPONSE = 0x21;

    private static final byte COMPLEX_REPLY_WEATHER = 0x01;
    private static final byte COMPLEX_REPLY_REMINDER = 0x02;
    private static final byte COMPLEX_REPLY_RICH_TEXT = 0x06;

    private static final byte ERROR_NO_INTERNET = 0x03;
    private static final byte ERROR_UNAUTHORIZED = 0x06;

    private static final int CHANNELS = 1;
    private static final int MAX_FRAME_SIZE = 6 * 960;

    public static final String PREF_VERSION = "zepp_os_assistant_version";

    private int mVersion = -1;

    private final Handler handler = new Handler();
    private final short endpoint;

    private OpusDecoder opusDecoder;
    private AudioTrack audioTrack;
    private ZeppOsVoiceServiceBridge voiceServiceBridge;

    /**
     * The watch records for ~15s and then waits without sending {@link #CMD_END}, so end the recording
     * a bit earlier ourselves.
     */
    private static final long RECORDING_LIMIT_MS = 14_000;
    private long recordingLimitMs = RECORDING_LIMIT_MS;
    private boolean recordingLimitScheduled;
    private boolean voiceFrameLogged;
    private final Runnable recordingLimit = () -> {
        LOG.info("Recording limit of {}ms reached", recordingLimitMs);
        logFlow("recording limit reached (" + recordingLimitMs + " ms); sending 0x06");
        sendCmdTriggered(); // the watch stops listening and waits for the reply
        if (isVoiceServiceActive()) {
            voiceServiceBridge.end();
        }
    };

    private static final boolean DUMP_RAW_VOICE = false;

    // Programmable Flow response lab state.
    private boolean flowLabReplySent;
    // Pending SMS task: the watch confirmed on its UI and sent Task_Response ReadySend.
    private String pendingSmsNumber;
    private String pendingSmsName;
    private String pendingSmsContent;
    private String pendingNotificationAssistantReply;
    private final Runnable flowLabTrigger = () -> {
        logFlow("sending automatic stop-recording trigger (0x06)");
        final Prefs prefs = getDevicePrefs();
        final short endpoint = parseEndpoint(prefs, "zepp_os_flow_lab_trigger_endpoint", "4a");
        final boolean encrypted = prefs.getBoolean("zepp_os_flow_lab_encrypted", true);
        logFlow("trigger endpoint=0x" + String.format("%02x", endpoint) + " encrypted=" + encrypted);
        getSupport().writeToChunked2021("flow lab trigger", endpoint, new byte[]{CMD_TRIGGERED}, encrypted);
    };
    private static final boolean DUMP_DECODED_PCM = false;
    private static final boolean DUMP_RAW_PAYLOADS = true;
    private static final boolean CAPTURE_ONLY = true;
    private static final boolean DUMP_OPUS_FRAMES = false;
    private FileOutputStream pcmOutputStream;
    private FileOutputStream rawPayloadOutputStream;
    private FileOutputStream opusFrameOutputStream;
    private FileOutputStream rawIndexOutputStream;
    private int rawRecordIndex;
    private long rawCaptureStartMs;
    private OutputStream rawVoiceOutputStream;

    final ByteBuffer voiceBuffer = ByteBuffer.allocate(4096).order(ByteOrder.BIG_ENDIAN);

    // Phone-side VAD on the 0x05 Opus stream. The watch keeps streaming while it
    // shows "Listening"; the phone must send 0x06 when speech gives way to silence.
    private static final int VAD_RMS_THRESHOLD = 300;
    private static final long VAD_SILENCE_MS = 900;
    private static final long VAD_NO_VOICE_MS = 5000;
    private OpusDecoder vadDecoder;
    private final ByteBuffer vadBuffer = ByteBuffer.allocate(16384).order(ByteOrder.BIG_ENDIAN);
    private final byte[] vadPcm = new byte[MAX_FRAME_SIZE * CHANNELS * 2];
    private boolean vadVoiceDetected;
    private boolean vadStopSent;
    private long vadLastVoiceMs;
    private long vadSessionStartMs;
    private int vadFrameCount;

    // Configurable VAD / audio test settings.
    private static final String PREF_VAD_THRESHOLD = "zepp_os_assistant_vad_threshold";
    private static final String PREF_VAD_SILENCE_MS = "zepp_os_assistant_vad_silence_ms";
    private static final String PREF_VAD_PREROLL_MS = "zepp_os_assistant_vad_preroll_ms";
    private static final String PREF_VAD_POSTROLL_MS = "zepp_os_assistant_vad_postroll_ms";
    private static final String PREF_VAD_NO_VOICE_MS = "zepp_os_assistant_vad_no_voice_ms";
    private static final String PREF_START_ACK_DELAY = "zepp_os_assistant_start_ack_delay";
    private static final String PREF_AUDIO_FILTER = "zepp_os_assistant_audio_filter";
    private static final String PREF_AUDIO_HIGHPASS = "zepp_os_assistant_audio_highpass_hz";
    private static final String PREF_AUDIO_LOWPASS = "zepp_os_assistant_audio_lowpass_hz";
    private static final String PREF_AUDIO_NORMALIZE = "zepp_os_assistant_audio_normalize";
    private static final String PREF_AUDIO_PREEMPHASIS = "zepp_os_assistant_audio_preemphasis";
    private static final String PREF_AUDIO_TARGET_RMS_DB = "zepp_os_assistant_audio_target_rms_db";
    private static final String PREF_AUDIO_LIMITER_DB = "zepp_os_assistant_audio_limiter_db";
    private static final String PREF_AUDIO_NOISE_GATE = "zepp_os_assistant_audio_noise_gate";
    private static final String PREF_AUDIO_NOISE_GATE_DB = "zepp_os_assistant_audio_noise_gate_db";
    private static final String PREF_STT_MIN_SPEECH_MS = "zepp_os_assistant_stt_min_speech_ms";
    private static final String PREF_STT_CONFIDENCE = "zepp_os_assistant_stt_confidence";
    private static final String PREF_STT_CONFIDENCE_ALL = "zepp_os_assistant_stt_confidence_all";
    private static final String PREF_STT_CONFIDENCE_THRESHOLD = "zepp_os_assistant_stt_confidence_threshold";
    private static final String PREF_SAVE_CAPTURE = "zepp_os_assistant_save_capture";
    private static final String PREF_WHISPER_BEAM = "zepp_os_assistant_whisper_beam";
    private static final String PREF_WHISPER_PROMPT = "zepp_os_assistant_whisper_prompt";
    private static final String PREF_WHISPER_MIN_MS = "zepp_os_assistant_whisper_min_ms";
    private static final String PREF_LLM_ENABLED = "zepp_os_assistant_llm_enabled";
    private static final String PREF_LLM_PROVIDER = "zepp_os_assistant_llm_provider";
    private static final String PREF_LLM_ENDPOINT = "zepp_os_assistant_llm_endpoint";
    private static final String PREF_LLM_API_KEY = "zepp_os_assistant_llm_api_key";
    private static final String PREF_LLM_MODEL = "zepp_os_assistant_llm_model";
    private static final String PREF_LLM_MAX_TOKENS = "zepp_os_assistant_llm_max_tokens";
    private static final String PREF_LLM_SKILLS = "zepp_os_assistant_llm_skills";
    private static final String PREF_LLM_SYSTEM_PROMPT = "zepp_os_assistant_llm_system_prompt";
    private static final String PREF_HOLD_AFTER_SPEECH_MS = "zepp_os_assistant_hold_after_speech_ms";
    private static final String PREF_WHISPER_LANGUAGE = "zepp_os_assistant_whisper_language";
    private static final String PREF_LISTENING_BEEP = "zepp_os_assistant_listening_beep";
    private static final String DEFAULT_WHISPER_PROMPT = "Transcripción de voz en español. Puede ser una pregunta que empieza con cuál, cuánto, qué o cómo, o una acción como abre, pon o recuérdame. Números siempre con letras: siete, cinco, ciento ochenta y ocho, veintisiete, seis. Nunca escribas 7, 5, 188, 27 ni 6.";
    private static final String PREF_VAD_DEBUG = "zepp_os_assistant_vad_debug";
    private static final String PREF_STT_PLAYBACK = "zepp_os_assistant_stt_playback";
    private static final String PREF_PLAYBACK_SOURCE = "zepp_os_assistant_playback_source";
    private static final String PREF_MP3_SAMPLE_RATE = "zepp_os_assistant_mp3_sample_rate";
    private int vadThreshold = 250;
    private long vadSilenceMs = 650;
    private long vadPreRollMs = 300;
    private long vadPostRollMs = 200;
    private long vadNoVoiceMs = 5000;
    private long startAckDelayMs = 400;
    private boolean vadDebug;
    private boolean audioFilterEnabled = true;
    private int audioHighpassHz = 85;
    private int audioLowpassHz = 7600;
    private boolean audioNormalize = true;
    private boolean audioPreemphasis;
    private int audioTargetRmsDb = -20;
    private int audioLimiterDb = -1;
    private boolean audioNoiseGate;
    private int audioNoiseGateDb = -45;
    private int sttMinSpeechMs = 400;
    private boolean sttConfidenceEnabled;
    private boolean sttConfidenceAll = true;
    private float sttConfidenceThreshold = 0.85f;
    private boolean saveCaptureEnabled;
    private int whisperBeamSize = 5;
    private String whisperInitialPrompt = DEFAULT_WHISPER_PROMPT;
    private String whisperLanguage = "es";
    private int whisperMinMs = 1500;
    private boolean llmEnabled;
    private String llmProvider = "opencode";
    private String llmEndpoint = LlmClient.DEFAULT_ENDPOINT;
    private String llmApiKey = "";
    private String llmModel = LlmClient.DEFAULT_MODEL;
    private int llmMaxTokens = 1200;
    private boolean llmUseSkills = true;
    private String llmSystemPrompt = "";
    private volatile String pendingSkillUri;
    private long holdAfterSpeechMs;
    private boolean listeningBeep;
    private boolean holdActive;
    private ToneGenerator toneGenerator;
    private final Runnable holdTimeout = () -> {
        if (holdActive) {
            holdActive = false;
            logFlow("hold: timeout, sending 0x06");
            beep();
            sendCmdTriggered();
            maybeSendSttReply();
        }
    };
    private boolean sttPlaybackEnabled;
    private String playbackSource = "processed";
    private int vadVoiceStartBytes = -1;
    private int vadLastVoiceBytes = -1;

    // Local, offline STT (Vosk). The watch audio is already decoded to 16 kHz PCM
    // for the VAD; the same PCM is fed to Vosk while the user speaks.
    private static final String PREF_STT_MODEL = "zepp_os_assistant_stt_model";
    private static final String PREF_STT_ECHO = "zepp_os_flow_lab_stt_echo";
    private static final String STT_MODEL_VOSK_ES = "vosk_es_small";
    private static final String STT_MODEL_OFF = "off";
    private static final String VOSK_ES_ASSET = "vosk-model-small-es-0.42.zip";
    private static final String VOSK_ES_DIR = "vosk-es";
    private ExecutorService sttExecutor;
    private volatile Model sttModel;
    private volatile boolean sttModelLoading;
    private volatile boolean sttModelReady;
    private volatile Recognizer sttRecognizer;
    private boolean sttStartPending;
    private boolean sttSessionActive;
    private boolean sttFinalized;
    private boolean sttReplySent;
    private boolean sttFlowReady;
    private String sttFinalText;
    private String sttPlainText;
    private String sttPartialText;
    private long sttSessionStartMs;
    private long sttFirstFrameMs;
    private long sttFirstPartialMs;
    private long sttFinalMs;
    private long sttFlowReadyMs;
    private long sttResponseMs;
    private int sttPcmBytes;
    private int sttFrameCount;

    // Whisper.cpp engine (prebuilt AAR) and on-demand model download.
    private static final String STT_MODEL_WHISPER_TINY = "whisper_tiny";
    private static final String STT_MODEL_WHISPER_BASE = "whisper_base";
    private static final String STT_MODEL_WHISPER_MEDIUM = "whisper_medium";
    private static final String PREF_STT_PRELOAD = "zepp_os_assistant_stt_preload";
    private static final String PREF_STT_DOWNLOAD = "zepp_os_assistant_stt_download";
    private static final String WHISPER_DIR = "whisper";
    private static final String WHISPER_TINY_FILE = "ggml-tiny.bin";
    private static final String WHISPER_TINY_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.bin";
    private static final long WHISPER_TINY_SIZE = 77691713L;
    private static final String WHISPER_TINY_SHA256 =
            "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21";
    private static final String WHISPER_BASE_FILE = "ggml-base.bin";
    private static final String WHISPER_BASE_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin";
    private static final long WHISPER_BASE_SIZE = 147951465L;
    private static final String WHISPER_BASE_SHA256 =
            "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe";
    private static final String WHISPER_MEDIUM_FILE = "ggml-medium.bin";
    private static final String WHISPER_MEDIUM_URL =
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-medium.bin";
    private static final long WHISPER_MEDIUM_SIZE = 1533763059L;
    private static final String WHISPER_MEDIUM_SHA256 =
            "6c14d5adee5f86394037b4e4e8b59f1673b6cee10e3cf0b11bbdbee79c156208";
    private WhisperEngine whisperEngine;
    private String whisperModelPath;
    private boolean whisperModelReady;
    private boolean whisperModelLoading;
    private ByteArrayOutputStream sttPcmBuffer;

    private static final class WhisperModelSpec {
        final String fileName;
        final String url;
        final long size;
        final String sha256;

        WhisperModelSpec(final String fileName, final String url, final long size, final String sha256) {
            this.fileName = fileName;
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    public ZeppOsAssistantService(final ZeppOsSupport support, final short endpoint) {
        super(support, true);
        this.endpoint = endpoint;
    }

    @Override
    public short getEndpoint() {
        return endpoint;
    }

    @Override
    public void handlePayload(final byte[] payload) {
        if (payload.length == 0) {
            return;
        }
        if (payload[0] != CMD_VOICE_DATA) {
            ZeppOsConsole.INSTANCE.append(String.format("Flow RX type=0x%02x %s", payload[0], GB.hexdump(payload)));
        }
        switch (payload[0]) {
            case CMD_START:
                handleStart(payload);
                break;
            case CMD_END:
                handleEnd(payload);
                break;
            case CMD_VOICE_DATA:
                handleVoiceData(payload);
                break;
            case CMD_FLOW_READY:
                handleFlowReady(payload);
                break;
            case CMD_FLOW_RESPONSE:
                handleFlowResponse(payload);
                break;
            case CMD_TIMER:
            case CMD_FLOW_TASK:
                handleIncomingFlowCommand(payload);
                break;
            case CMD_LANGUAGES_RESPONSE:
                handleLanguagesResponse(payload);
                break;
            case CMD_SET_LANGUAGE_ACK:
                LOG.info("Assistant set language ack, status = {}", payload[1]);
                break;
            case CMD_CAPABILITIES_RESPONSE:
                handleCapabilitiesResponse(payload);
                break;
            case CMD_SESSION_CONTROL:
                handleSessionControl(payload);
                break;
            default:
                LOG.warn("Unexpected assistant byte {} payload={}", String.format("0x%02x", payload[0]), GB.hexdump(payload));
                logFlow("unexpected RX type=0x" + String.format("%02x", payload[0]) + " payload=" + GB.hexdump(payload));
        }
    }

    @Override
    public void dispose() {
        handler.removeCallbacksAndMessages(null);
        stopVoiceService();
        opusDecoder = null;
        if (audioTrack != null) {
            audioTrack.release();
            audioTrack = null;
        }
        if (rawVoiceOutputStream != null) {
            try {
                rawVoiceOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close raw voice output stream", e);
            }
            rawVoiceOutputStream = null;
        }
        closePcmOutputStream();
        voiceBuffer.clear();
        vadBuffer.clear();
        vadDecoder = null;
        if (sttRecognizer != null) {
            try {
                sttRecognizer.close();
            } catch (final Exception e) {
                LOG.warn("Failed to close STT recognizer", e);
            }
            sttRecognizer = null;
        }
        if (sttModel != null) {
            try {
                sttModel.close();
            } catch (final Exception e) {
                LOG.warn("Failed to close STT model", e);
            }
            sttModel = null;
        }
        sttModelReady = false;
        sttModelLoading = false;
        if (whisperEngine != null) {
            try {
                whisperEngine.release();
            } catch (final Exception e) {
                LOG.warn("Failed to release Whisper engine", e);
            }
            whisperEngine = null;
        }
        whisperModelReady = false;
        whisperModelLoading = false;
        if (sttExecutor != null) {
            sttExecutor.shutdownNow();
            sttExecutor = null;
        }
    }

    private void closePcmOutputStream() {
        if (pcmOutputStream != null) {
            try {
                pcmOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close PCM output stream", e);
            }
            pcmOutputStream = null;
        }
        if (rawPayloadOutputStream != null) {
            try {
                rawPayloadOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close raw payload stream", e);
            }
            rawPayloadOutputStream = null;
        }
        if (opusFrameOutputStream != null) {
            try {
                opusFrameOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close Opus frame stream", e);
            }
            opusFrameOutputStream = null;
        }
        if (rawIndexOutputStream != null) {
            try {
                rawIndexOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close raw index stream", e);
            }
            rawIndexOutputStream = null;
        }
    }

    @Override
    public boolean onSendConfiguration(final String config, final Prefs prefs) {
        switch (config) {
            case "zepp_os_flow_lab_enabled":
                final boolean labEnabled = prefs.getBoolean("zepp_os_flow_lab_enabled", false);
                logFlow("programmable response service " + (labEnabled ? "started" : "stopped"));
                GB.toast("Flow response service " + (labEnabled ? "started" : "stopped"),
                        Toast.LENGTH_SHORT, GB.INFO);
                return true;
            case "zepp_os_flow_lab_btn_clear_logs":
                ZeppOsConsole.INSTANCE.clear();
                return true;
            case PREF_STT_MODEL:
            case PREF_STT_PRELOAD:
                logFlow("STT: reloading model after preference change");
                reloadSttModel();
                return true;
            case PREF_STT_DOWNLOAD:
                logFlow("STT: manual download/reload requested");
                loadSttModelIfNeeded();
                return true;
            case DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_LANGUAGE:
                final String language = prefs.getString(DeviceSettingsPreferenceConst.PREF_VOICE_SERVICE_LANGUAGE, null);
                LOG.info("Setting assistant language to {}", language);
                setLanguage(language);
                return true;
            case "zepp_os_assistant_btn_trigger":
                GB.toast("Assistant cmd trigger", Toast.LENGTH_SHORT, GB.INFO);
                sendCmdTriggered();
                return true;
            case "zepp_os_assistant_btn_send_simple":
                GB.toast("Assistant simple reply", Toast.LENGTH_SHORT, GB.INFO);
                final String simpleText = prefs.getString("zepp_os_assistant_reply_text", null);
                sendReply(simpleText);
                return true;
            case "zepp_os_assistant_btn_send_complex":
                GB.toast("Assistant complex reply", Toast.LENGTH_SHORT, GB.INFO);
                final String title = prefs.getString("zepp_os_assistant_reply_title", null);
                final String subtitle = prefs.getString("zepp_os_assistant_reply_subtitle", null);
                final String text = prefs.getString("zepp_os_assistant_reply_text", null);
                sendReply(title, subtitle, text);
                return true;
            case "zepp_os_flow_tester_btn_send":
                GB.toast("Sending Flow command", Toast.LENGTH_SHORT, GB.INFO);
                sendFlowTesterCommand(prefs, false);
                return true;
            case "zepp_os_flow_tester_btn_send_with_transcript":
                GB.toast("Sending transcript + Flow command", Toast.LENGTH_SHORT, GB.INFO);
                sendFlowTesterCommand(prefs, true);
                return true;
            case "zepp_os_flow_tester_btn_stopwatch_open":
                sendFlowTesterPreset(prefs, "flex://stopwatch/open");
                return true;
            case "zepp_os_flow_tester_btn_stopwatch_start":
                sendFlowTesterPreset(prefs, "flex://stopwatch/start");
                return true;
            case "zepp_os_flow_tester_btn_stopwatch_pause":
                sendFlowTesterPreset(prefs, "flex://stopwatch/control?type=pause");
                return true;
            case "zepp_os_flow_tester_btn_timer_15":
                sendFlowTesterPreset(prefs, "flex://timer/start?seconds=15");
                return true;
            case "zepp_os_flow_tester_btn_dnd_on":
                sendFlowTesterPreset(prefs, "flex://system/set?mode=dnd&value=on");
                return true;
            case "zepp_os_flow_tester_btn_find_phone":
                sendFlowTesterPreset(prefs, "flex://find_phone/open");
                return true;
            case "zepp_os_flow_tester_btn_alarm_open":
                sendFlowTesterPreset(prefs, "flex://alarm/open");
                return true;
            case "zepp_os_assistant_llm_test":
                testLlmConnection();
                return true;
        }

        return false;
    }

    @Override
    public void initialize(final ZeppOsTransactionBuilder builder) {
        handler.removeCallbacksAndMessages(null);
        stopVoiceService();
        opusDecoder = null;
        if (audioTrack != null) {
            audioTrack.release();
            audioTrack = null;
        }
        if (rawVoiceOutputStream != null) {
            try {
                rawVoiceOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close raw voice output stream", e);
            }
            rawVoiceOutputStream = null;
        }
        closePcmOutputStream();
        voiceBuffer.clear();
        vadBuffer.clear();
        vadDecoder = null;

        if (sttExecutor == null || sttExecutor.isShutdown()) {
            sttExecutor = Executors.newSingleThreadExecutor();
        }
        loadSttModelIfNeeded();
        if (endpoint == ENDPOINT_ZEPP_FLOW && getDevicePrefs().getBoolean(PREF_STT_PLAYBACK, false)) {
            sttExecutor.execute(this::runMp3SelfTest);
        }
        if (endpoint == ENDPOINT_ZEPP_FLOW && getDevicePrefs().getBoolean(PREF_STT_CONFIDENCE, false)) {
            final File confidenceTest = new File(getContext().getCacheDir(), "confidence-test.wav");
            if (confidenceTest.exists()) {
                sttExecutor.execute(() -> runConfidenceSelfTest(confidenceTest));
            }
        }

        if (getCoordinator().experimentalSettingEnabled(getSupport().getDevice(), "zepp_os_experimental_assistant")) {
            requestCapabilities(builder);
        }
    }

    public void requestCapabilities(final ZeppOsTransactionBuilder builder) {
        write(builder, CMD_CAPABILITIES_REQUEST);
    }

    public void requestLanguages() {
        write("assistant request languages", CMD_LANGUAGES_REQUEST);
    }

    private boolean flowLabEnabled() {
        return getDevicePrefs().getBoolean("zepp_os_flow_lab_enabled", false);
    }

    private void logFlow(final String message) {
        LOG.info("Flow lab: {}", message);
        ZeppOsConsole.INSTANCE.append("Flow: " + message);
    }

    private int parseIntPref(final Prefs prefs, final String key, final int defaultValue) {
        try {
            return Integer.parseInt(prefs.getString(key, String.valueOf(defaultValue)).trim());
        } catch (final Exception e) {
            return defaultValue;
        }
    }

    private long parseLongPref(final Prefs prefs, final String key, final long defaultValue) {
        try {
            return Long.parseLong(prefs.getString(key, String.valueOf(defaultValue)).trim());
        } catch (final Exception e) {
            return defaultValue;
        }
    }

    private float parseFloatPref(final Prefs prefs, final String key, final float defaultValue) {
        try {
            return Float.parseFloat(prefs.getString(key, String.valueOf(defaultValue)).trim());
        } catch (final Exception e) {
            return defaultValue;
        }
    }

    private short parseEndpoint(final Prefs prefs, final String key, final String defaultValue) {
        final String raw = prefs.getString(key, defaultValue);
        try {
            return (short) Integer.parseInt(raw.replace("0x", "").trim(), 16);
        } catch (final NumberFormatException e) {
            LOG.warn("Invalid endpoint '{}' for {}", raw, key);
            return getEndpoint();
        }
    }

    private void testLlmConnection() {
        final Prefs prefs = getDevicePrefs();
        final String endpoint = "custom".equals(prefs.getString(PREF_LLM_PROVIDER, "opencode"))
                ? prefs.getString(PREF_LLM_ENDPOINT, LlmClient.DEFAULT_ENDPOINT)
                : LlmClient.DEFAULT_ENDPOINT;
        final String key = prefs.getString(PREF_LLM_API_KEY, "");
        final String model = prefs.getString(PREF_LLM_MODEL, LlmClient.DEFAULT_MODEL);
        final int maxTokens = parseIntPref(prefs, PREF_LLM_MAX_TOKENS, 1200);
        logFlow("LLM test: endpoint=" + endpoint + " model=" + model);
        new Thread(() -> {
            try {
                final JSONObject result = LlmClient.ask(endpoint, key, model, maxTokens,
                        "hola", "(hola:1.00)", prefs.getString(PREF_LLM_SYSTEM_PROMPT, ""));
                logFlow("LLM test result: " + (result == null ? "null" : truncate(result.toString())));
                handler.post(() -> GB.toast("LLM OK", Toast.LENGTH_SHORT, GB.INFO));
            } catch (final Exception e) {
                LOG.warn("LLM test failed", e);
                logFlow("LLM test failed: " + e);
                handler.post(() -> GB.toast("LLM failed: " + e.getMessage(), Toast.LENGTH_LONG, GB.ERROR));
            }
        }, "flow-llm-test").start();
    }

    private void handleFlowReady(final byte[] payload) {
        final int status = payload.length > 1 ? payload[1] & 0xff : -1;
        LOG.info("Assistant flow ready: {}", status);
        logFlow("watch is ready for a reply, status=" + status);

        // The watch already stopped listening (VAD silence or explicit stop). Cancel the
        // GB 0x06 fallback and the lab trigger so they cannot fire during the reply.
        handler.removeCallbacks(recordingLimit);
        recordingLimitScheduled = false;
        handler.removeCallbacks(flowLabTrigger);

        // Status 0 is the forced-stop ready; status 3 is the VAD/ASR ready seen when the
        // watch stops on silence without a 0x06. Both mean "send the reply now".
        final boolean ready = status == 0 || status == 3;
        if (status == 3) {
            logFlow("VAD/ASR ready (status 3); sending reply without 0x06");
        }

        // Local STT echo mode: the reply is only the offline transcription.
        if (ready && pendingNotificationAssistantReply == null
                && sttEchoEnabled() && sttModelSelected()) {
            flowLabReplySent = true;
            sttFlowReady = true;
            sttFlowReadyMs = System.currentTimeMillis();
            logFlow("STT: flow ready; finalizing local transcription");
            finalizeStt();
            return;
        }

        if (ready && pendingNotificationAssistantReply != null) {
            final String assistantReply = pendingNotificationAssistantReply;
            pendingNotificationAssistantReply = null;
            LOG.info("Sending notification assistant reply: {}", assistantReply);
            logFlow("notification assistant reply: " + assistantReply);
            sendReply(assistantReply);
        }

        if (!ready || !flowLabEnabled() || flowLabReplySent) {
            if (ready && !flowLabEnabled()) {
                logFlow("ready event ignored: programmable service is stopped");
            }
            return;
        }

        flowLabReplySent = true;
        final Prefs prefs = getDevicePrefs();
        final short endpoint = parseEndpoint(prefs, "zepp_os_flow_lab_endpoint", "52");
        final boolean encrypted = prefs.getBoolean("zepp_os_flow_lab_encrypted", true);
        final String response = prefs.getString("zepp_os_flow_lab_response", "");
        final String command = prefs.getString("zepp_os_flow_lab_command", "");
        final boolean transcript = prefs.getBoolean("zepp_os_flow_lab_send_transcript", true);
        final boolean simple = prefs.getBoolean("zepp_os_flow_lab_send_simple", false);
        final boolean complex = prefs.getBoolean("zepp_os_flow_lab_send_complex", false);
        final boolean audio = prefs.getBoolean("zepp_os_flow_lab_send_audio", false);

        logFlow("reply endpoint=0x" + String.format("%02x", endpoint)
                + " encrypted=" + encrypted
                + " transcript=" + transcript
                + " simple=" + simple
                + " complex=" + complex
                + " audio=" + audio
                + " command=" + command);

        if (transcript && response != null && !response.isEmpty()) {
            sendTranscript(response, endpoint, encrypted);
        }
        if (simple && response != null && !response.isEmpty()) {
            sendSimpleReply(response, endpoint, encrypted);
        }
        if (complex) {
            handler.postDelayed(() -> sendComplexReply("Probando", "",
                    "Probando respuesta de GadgetBridge", endpoint, encrypted), 250);
        }
        if (audio) {
            handler.postDelayed(() -> sendTestAudio(endpoint, encrypted), 900);
        }
        if (command != null && !command.trim().isEmpty()) {
            handler.postDelayed(() -> sendFlowCommand(command.trim(), endpoint, encrypted, null), 120);
        }
    }

    private void handleFlowResponse(final byte[] payload) {
        if (payload.length < 5) {
            logFlow("short response: " + GB.hexdump(payload));
            return;
        }
        final int length = (payload[1] & 0xff)
                | ((payload[2] & 0xff) << 8)
                | ((payload[3] & 0xff) << 16)
                | ((payload[4] & 0xff) << 24);
        final int end = Math.min(5 + length, payload.length);
        String text = new String(payload, 5, Math.max(0, end - 5), StandardCharsets.UTF_8);
        text = text.replace("\u0000", "");
        LOG.info("Assistant flow response length={} text={}", length, text);
        logFlow("response length=" + length + " text=" + text);
        handleTaskResponse(text);
    }

    private void rememberSmsTask(final String uri) {
        if (uri == null || !uri.startsWith("json://") || !uri.contains("\"SendSMS\"")) {
            return;
        }
        try {
            final JSONObject root = new JSONObject(uri.substring("json://".length()));
            final JSONObject payload = root.optJSONObject("payload");
            if (payload == null) {
                return;
            }
            final JSONArray contacts = payload.optJSONArray("contacts");
            if (contacts != null && contacts.length() > 0) {
                final JSONObject contact = contacts.optJSONObject(0);
                if (contact != null) {
                    pendingSmsNumber = contact.optString("number", null);
                    pendingSmsName = contact.optString("name", null);
                }
            }
            pendingSmsContent = payload.optString("content", null);
            LOG.info("Flow SMS task stored: number={} name={} content={}", pendingSmsNumber, pendingSmsName, pendingSmsContent);
            logFlow("SMS task stored: number=" + pendingSmsNumber + " content=" + pendingSmsContent);
        } catch (final JSONException e) {
            LOG.warn("Could not parse Flow SMS task", e);
        }
    }

    private void handleTaskResponse(final String text) {
        final String prefix = "flex://app/context?Task_Response=";
        if (text == null || !text.startsWith(prefix)) {
            return;
        }
        try {
            final String decoded = URLDecoder.decode(text.substring(prefix.length()), "UTF-8");
            final JSONObject response = new JSONObject(decoded);
            final String namespace = response.optString("namespace");
            final String name = response.optString("name");
            final String status = response.optString("status");
            LOG.info("Flow Task_Response namespace={} name={} status={}", namespace, name, status);
            logFlow("Task_Response " + namespace + "/" + name + " status=" + status);
            if ("ZeppMessenger".equals(namespace) && "SendSMS".equals(name) && "ReadySend".equals(status)) {
                // ReadySend means the watch UI is ready; the real send is only
                // executed when the watch sends the final SendSMS command after
                // the user confirms, or when it sends an explicit task payload.
                LOG.info("Flow SMS is ready on the watch; waiting for the confirmed send command");
                logFlow("SMS ReadySend received; waiting for explicit SendSMS command");
            }
        } catch (final Exception e) {
            LOG.warn("Could not parse Flow Task_Response", e);
        }
    }

    private void handleIncomingFlowCommand(final byte[] payload) {
        if (payload.length < 5) {
            logFlow("short incoming flow command: " + GB.hexdump(payload));
            return;
        }
        if (payload[0] == CMD_FLOW_TASK) {
            // 0x18 carries a JSON directive: type + 3-byte header + JSON + NUL.
            // The 3 bytes after the type are not a reliable length; the JSON
            // always starts at offset 4 and ends at the trailing NUL.
            final int start = 4;
            int end = payload.length;
            while (end > start && payload[end - 1] == 0) {
                end--;
            }
            if (end <= start) {
                LOG.warn("Incoming flow task without JSON: {}", GB.hexdump(payload));
                logFlow("incoming flow task without JSON: " + GB.hexdump(payload));
                return;
            }
            final String json = new String(payload, start, end - start, StandardCharsets.UTF_8);
            LOG.info("Incoming Flow JSON task: {}", json);
            logFlow("RX JSON task: " + json);
            handleIncomingJsonTask(json);
            return;
        }

        // 0x16 fallback: type + uint32 LE length + URI + NUL.
        if (payload.length < 6) {
            logFlow("short incoming flow command: " + GB.hexdump(payload));
            return;
        }
        final int length = (payload[1] & 0xff)
                | ((payload[2] & 0xff) << 8)
                | ((payload[3] & 0xff) << 16)
                | ((payload[4] & 0xff) << 24);
        if (length <= 0 || length > payload.length - 5 + 1) {
            LOG.warn("Incoming flow command with unexpected length {}: {}", length, GB.hexdump(payload));
            logFlow("incoming flow command length=" + length + " raw=" + GB.hexdump(payload));
            return;
        }
        final int end = Math.min(5 + length, payload.length);
        String uri = new String(payload, 5, Math.max(0, end - 5), StandardCharsets.UTF_8);
        uri = uri.replace("\u0000", "");
        LOG.info("Incoming Flow command: {}", uri);
        logFlow("RX command: " + uri);
        handleIncomingSms(uri);
    }

    private void handleIncomingJsonTask(final String json) {
        try {
            final JSONObject root = new JSONObject(json);
            final JSONObject header = root.optJSONObject("header");
            if (header == null) {
                return;
            }
            final String namespace = header.optString("namespace");
            final String name = header.optString("name");
            LOG.info("Flow JSON task header: {}/{}", namespace, name);
            logFlow("JSON task header: " + namespace + "/" + name);

            if ("Notification".equals(namespace) && "Assistant".equals(name)) {
                final JSONObject payload = root.optJSONObject("payload");
                String appName = "";
                String text = "";
                int messageCount = 0;
                if (payload != null) {
                    final JSONObject data = payload.optJSONObject("notification_data");
                    if (data != null) {
                        appName = data.optString("app_name", "");
                        final JSONArray messages = data.optJSONArray("message");
                        if (messages != null) {
                            messageCount = messages.length();
                        }
                        if (messages != null && messages.length() > 0) {
                            final JSONObject message = messages.optJSONObject(0);
                            if (message != null) {
                                text = message.optString("title", "");
                                final JSONArray content = message.optJSONArray("content");
                                if (content != null && content.length() > 0) {
                                    final JSONObject first = content.optJSONObject(0);
                                    if (first != null) {
                                        text = first.optString("text", text);
                                    }
                                }
                            }
                        }
                    }
                }
                final String summary = "Tienes " + messageCount + " mensaje"
                        + (messageCount == 1 ? "" : "s") + " de "
                        + (appName.isEmpty() ? "la app" : appName);
                LOG.info("Notification assistant request: app={} text={} count={}; sending summary command", appName, text, messageCount);
                logFlow("Notification assistant request: app=" + appName + " text=" + text + "; summary=" + summary);
                try {
                    final JSONObject response = new JSONObject();
                    final JSONObject responseHeader = new JSONObject();
                    responseHeader.put("namespace", "Notification");
                    responseHeader.put("name", "Assistant");
                    final JSONObject responsePayload = new JSONObject();
                    responsePayload.put("summary", summary);
                    response.put("header", responseHeader);
                    response.put("payload", responsePayload);
                    final String command = "json://" + response;
                    handler.postDelayed(() -> sendFlowCommand(command, getEndpoint(), isEncrypted(), null), 500);
                } catch (final JSONException e) {
                    LOG.warn("Could not build notification assistant response", e);
                }
                return;
            }

            if (!"ZeppMessenger".equals(namespace) || !"SendSMS".equals(name)) {
                return;
            }
            final JSONObject body = root.optJSONObject("payload");
            if (body == null) {
                return;
            }
            final String number = body.optString("number", null);
            final String content = body.optString("content", null);
            final String contactName = body.optString("name", null);
            if (number == null || number.isEmpty() || content == null) {
                LOG.warn("Incoming SendSMS JSON without number/content: {}", json);
                logFlow("incoming SendSMS JSON missing number/content");
                return;
            }
            sendSms(number, contactName, content);
        } catch (final JSONException e) {
            LOG.warn("Could not parse incoming Flow JSON task", e);
            logFlow("could not parse incoming JSON task: " + e);
        }
    }

    private void handleIncomingSms(final String uri) {
        final String prefix = "flex://ZeppMessenger/SendSMS?";
        if (uri == null || !uri.startsWith(prefix)) {
            return;
        }
        final String query = uri.substring(prefix.length());
        String number = null;
        String content = null;
        String name = null;
        try {
            for (final String part : query.split("&")) {
                final int eq = part.indexOf('=');
                if (eq < 0) {
                    continue;
                }
                final String key = part.substring(0, eq);
                final String value = URLDecoder.decode(part.substring(eq + 1), "UTF-8");
                switch (key) {
                    case "number":
                        number = value;
                        break;
                    case "content":
                        content = value;
                        break;
                    case "name":
                        name = value;
                        break;
                    default:
                        break;
                }
            }
        } catch (final Exception e) {
            LOG.warn("Could not parse incoming SendSMS URI", e);
            return;
        }
        if (number == null || number.isEmpty() || content == null) {
            LOG.warn("Incoming SendSMS without number/content: {}", uri);
            logFlow("incoming SendSMS missing number/content: " + uri);
            return;
        }
        sendSms(number, name, content);
    }

    private void sendSms(final String number, final String name, final String content) {
        if (getContext().checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            LOG.warn("Flow SMS send requested but SEND_SMS permission is not granted");
            logFlow("SMS send requested but SEND_SMS permission missing");
            return;
        }
        LOG.info("Flow SMS: sending to {} (name={}) content={}", number, name, content);
        logFlow("sending SMS to " + number + ": " + content);
        try {
            SmsManager.getDefault().sendTextMessage(number, null, content, null, null);
            logFlow("SMS handed to SmsManager for " + number);
        } catch (final Exception e) {
            LOG.error("Flow SMS send failed", e);
            logFlow("SMS send failed: " + e);
        }
    }

    private void sendSimpleReply(final String text, final short endpoint, final boolean encrypted) {
        final byte[] textBytes = StringUtils.ensureNotNull(text).getBytes(StandardCharsets.UTF_8);
        final ByteBuffer buf = ByteBuffer.allocate(textBytes.length + 2)
                .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_REPLY_SIMPLE);
        buf.put(textBytes);
        buf.put((byte) 0);
        LOG.info("Sending simple Flow reply: {}", text);
        getSupport().writeToChunked2021("send simple flow reply", endpoint, buf.array(), encrypted);
        logFlow("sent simple reply: " + text);
    }

    private void sendComplexReply(final String title, final String subtitle, final String text,
                                  final short endpoint, final boolean encrypted) {
        final byte[] titleBytes = StringUtils.ensureNotNull(title).getBytes(StandardCharsets.UTF_8);
        final byte[] subtitleBytes = StringUtils.ensureNotNull(subtitle).getBytes(StandardCharsets.UTF_8);
        final byte[] textBytes = StringUtils.ensureNotNull(text).getBytes(StandardCharsets.UTF_8);
        final int messageLength = titleBytes.length + subtitleBytes.length + textBytes.length + 3;
        // Formato confirmado: 08 06 00 + len32 + title\0subtitle\0text\0.
        // No lleva trailer de 10 bytes; ese trailer solo existe en los chunks de audio 0x0a.
        final ByteBuffer buf = ByteBuffer.allocate(1 + 2 + 4 + messageLength)
                .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_REPLY_COMPLEX);
        buf.putShort(COMPLEX_REPLY_RICH_TEXT);
        buf.putInt(messageLength);
        buf.put(titleBytes);
        buf.put((byte) 0);
        buf.put(subtitleBytes);
        buf.put((byte) 0);
        buf.put(textBytes);
        buf.put((byte) 0);
        LOG.info("Sending complex reply endpoint=0x{} encrypted={} title={} text={}",
                String.format("%02x", endpoint), encrypted, title, text);
        logFlow("TX complex reply endpoint=0x" + String.format("%02x", endpoint)
                + " encrypted=" + encrypted + " title=" + title + " text=" + text);
        getSupport().writeToChunked2021("send complex reply", endpoint, buf.array(), encrypted);
    }

    private void sendTestAudio(final short endpoint, final boolean encrypted) {
        try (InputStream is = getContext().getAssets().open("test_flow.mp3")) {
            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            final byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            final byte[] mp3 = baos.toByteArray();
            final int paddedLength = ((mp3.length + 8191) / 8192) * 8192;
            final byte[] padded = Arrays.copyOf(mp3, paddedLength);
            LOG.info("Sending test MP3 audio endpoint=0x{} encrypted={} bytes={} chunks={}",
                    String.format("%02x", endpoint), encrypted, mp3.length, paddedLength / 8192);
            logFlow("TX test MP3 endpoint=0x" + String.format("%02x", endpoint)
                    + " encrypted=" + encrypted + " bytes=" + mp3.length + " chunks=" + (paddedLength / 8192));
            for (int offset = 0; offset < paddedLength; offset += 8192) {
                // Payload Flow puro: 0a + flag + len32 + MP3. writeToChunked2021
                // añade después la secuencia, CRC32 y padding de cifrado.
                final ByteBuffer chunk = ByteBuffer.allocate(6 + 8192)
                        .order(ByteOrder.LITTLE_ENDIAN);
                chunk.put((byte) 0x0a);
                chunk.put((byte) 0x00);
                chunk.putInt(8192);
                chunk.put(padded, offset, 8192);
                getSupport().writeToChunked2021("send audio chunk", endpoint, chunk.array(), encrypted);
            }
            final byte[] finalPadding = new byte[1504];
            Arrays.fill(finalPadding, (byte) 0x55);
            final ByteBuffer end = ByteBuffer.allocate(6 + 1504)
                    .order(ByteOrder.LITTLE_ENDIAN);
            end.put((byte) 0x0a);
            end.put((byte) 0x01);
            end.putInt(1504);
            end.put(finalPadding);
            getSupport().writeToChunked2021("send audio end", endpoint, end.array(), encrypted);
            logFlow("TX test MP3 end marker");
        } catch (final IOException e) {
            LOG.error("Could not send test MP3", e);
            logFlow("test MP3 failed: " + e);
        }
    }

    public void sendTranscript(final String text) {
        sendTranscript(text, getEndpoint(), isEncrypted());
    }

    private void sendTranscript(final String text, final short endpoint, final boolean encrypted) {
        final byte[] textBytes = StringUtils.ensureNotNull(text).getBytes(StandardCharsets.UTF_8);
        final ByteBuffer buf = ByteBuffer.allocate(textBytes.length + 3)
                .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_TRANSCRIPT);
        buf.put((byte) 0x01);
        buf.put(textBytes);
        buf.put((byte) 0);
        LOG.info("Sending assistant transcript: {}", text);
        logFlow("TX transcript endpoint=0x" + String.format("%02x", endpoint) + ": " + text);
        getSupport().writeToChunked2021("send assistant transcript", endpoint, buf.array(), encrypted);
    }

    private boolean isAutoExecuteSkill(final String skill) {
        if (skill == null) {
            return false;
        }
        switch (skill.trim()) {
            case "timer_start":
            case "timer_cancel":
            case "stopwatch_open":
            case "stopwatch_start":
            case "stopwatch_pause":
            case "stopwatch_resume":
            case "stopwatch_stop":
            case "stopwatch_reset":
            case "find_phone":
            case "dnd_on":
            case "dnd_off":
            case "flashlight_on":
            case "flashlight_off":
            case "music_play":
            case "music_pause":
            case "music_next":
            case "music_previous":
            case "calendar_open":
            case "activity_open":
            case "hr_open":
                return true;
            default:
                return false;
        }
    }

    private String buildSkillUri(final String skill, final JSONObject args) {
        if (skill == null) {
            return null;
        }
        switch (skill.trim()) {
            case "timer_start": {
                final int seconds = args == null ? 0 : args.optInt("seconds", 0);
                if (seconds <= 0 || seconds > 86400) return null;
                return "flex://timer/start?seconds=" + seconds;
            }
            case "timer_cancel":
                return "flex://timer/control?type=cancel";
            case "stopwatch_open":
                return "flex://stopwatch/open";
            case "stopwatch_start":
                return "flex://stopwatch/start";
            case "stopwatch_pause":
                return "flex://stopwatch/control?type=pause";
            case "stopwatch_resume":
                return "flex://stopwatch/control?type=resume";
            case "stopwatch_stop":
                return "flex://stopwatch/control?type=stop";
            case "stopwatch_reset":
                return "flex://stopwatch/control?type=reset";
            case "find_phone":
                return "flex://find_phone/open";
            case "dnd_on":
                return "flex://system/set?mode=dnd&value=on";
            case "dnd_off":
                return "flex://system/set?mode=dnd&value=off";
            case "flashlight_on":
                return "flex://system/open?target=flashlight";
            case "flashlight_off":
                return "flex://system/close?target=flashlight";
            case "music_play":
                return "flex://music/control?type=play&target=local";
            case "music_pause":
                return "flex://music/control?type=pause&target=local";
            case "music_next":
                return "flex://music/control?type=next&target=local";
            case "music_previous":
                return "flex://music/control?type=previous&target=local";
            case "alarm_set": {
                final String time = args == null ? "" : args.optString("time", "").trim();
                if (!time.matches("([01]\\d|2[0-3]):[0-5]\\d")) return null;
                try {
                    return "flex://Alerts/SetAlert?type=ALARM&scheduledTime="
                            + URLEncoder.encode(time, "UTF-8") + "&repeat=single";
                } catch (final Exception e) {
                    return null;
                }
            }
            case "calendar_open":
                return "flex://calendar/open?target=schedule_list";
            case "activity_open":
                return "flex://activity_data/open";
            case "hr_open":
                return "flex://hr/open";
            default:
                return null;
        }
    }

    /**
     * Send a raw Flow command. This is intentionally independent of the
     * assistant session state so that it can be used as a protocol tester.
     */
    public void sendFlowCommand(final String uri, final short endpoint, final boolean encrypted,
                                @Nullable final String transcript) {
        if (transcript != null && !transcript.isEmpty()) {
            sendTranscript(transcript, endpoint, encrypted);
        }

        final byte[] uriBytes = StringUtils.ensureNotNull(uri).getBytes(StandardCharsets.UTF_8);
        final ByteBuffer buf = ByteBuffer.allocate(uriBytes.length + 6)
                .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_TIMER);
        buf.putInt(uriBytes.length + 1); // uint32 LE, includes trailing NUL
        buf.put(uriBytes);
        buf.put((byte) 0);
        LOG.info("Sending raw Flow command to endpoint 0x{}: {}", String.format("%02x", endpoint), uri);
        logFlow("TX command endpoint=0x" + String.format("%02x", endpoint) + ": " + uri);
        rememberSmsTask(uri);
        getSupport().writeToChunked2021("send raw flow command", endpoint, buf.array(), encrypted);

        // The watch-side Flow find-phone app may require a companion-app
        // notification that Gadgetbridge does not implement yet. Ring the
        // phone locally as a safe fallback while the protocol is being tested.
        if ("flex://find_phone/open".equals(uri)) {
            LOG.info("Starting local find-phone fallback");
            logFlow("starting local phone ring fallback");
            final GBDeviceEventFindPhone findPhoneEvent = new GBDeviceEventFindPhone();
            findPhoneEvent.event = GBDeviceEventFindPhone.Event.START;
            evaluateGBDeviceEvent(findPhoneEvent);
        }

        // The watch-side Flow calendar delete handler only consumes errorCode;
        // the actual delete must be sent through the calendar service endpoint.
        if (uri.startsWith("flex://Calendar/DeleteEvent?")) {
            final Matcher matcher = Pattern.compile("\"id\"\\s*:\\s*\"?(\\d+)\"?").matcher(uri);
            if (matcher.find()) {
                try {
                    final long id = Long.parseLong(matcher.group(1));
                    final AbstractZeppOsService calendarService = getSupport().getService((short) 0x0007);
                    if (calendarService instanceof ZeppOsCalendarService) {
                        LOG.info("Sending calendar delete fallback for event {}", id);
                        logFlow("calendar delete fallback for event " + id);
                        ((ZeppOsCalendarService) calendarService).deleteEvent(CalendarEventSpec.TYPE_UNKNOWN, id);
                    }
                } catch (final NumberFormatException e) {
                    LOG.warn("Could not parse calendar event id from {}", uri);
                }
            }
        }
    }

    private short getFlowTesterEndpoint(final Prefs prefs) {
        final String raw = prefs.getString("zepp_os_flow_tester_endpoint", "52");
        try {
            return (short) Integer.parseInt(raw.replace("0x", "").trim(), 16);
        } catch (final NumberFormatException e) {
            LOG.warn("Invalid Flow tester endpoint '{}'", raw);
            return getEndpoint();
        }
    }

    private void sendFlowTesterCommand(final Prefs prefs, final boolean forceTranscript) {
        final String uri = prefs.getString("zepp_os_flow_tester_uri", "");
        if (uri == null || uri.trim().isEmpty()) {
            GB.toast("Flow command URI is empty", Toast.LENGTH_SHORT, GB.ERROR);
            return;
        }

        final boolean encrypted = prefs.getBoolean("zepp_os_flow_tester_encrypted", true);
        final boolean sendTranscript = forceTranscript
                || prefs.getBoolean("zepp_os_flow_tester_send_transcript", false);
        final String transcript = prefs.getString("zepp_os_flow_tester_transcript", "");
        sendFlowCommand(uri.trim(), getFlowTesterEndpoint(prefs), encrypted,
                sendTranscript ? transcript : null);
    }

    private void sendFlowTesterPreset(final Prefs prefs, final String uri) {
        final boolean encrypted = prefs.getBoolean("zepp_os_flow_tester_encrypted", true);
        sendFlowCommand(uri, getFlowTesterEndpoint(prefs), encrypted, null);
    }

    public void sendTimerCommand(final int seconds) {
        final String uri = "flex://timer/start?seconds=" + seconds;
        final byte[] uriBytes = uri.getBytes(StandardCharsets.UTF_8);
        final ByteBuffer buf = ByteBuffer.allocate(uriBytes.length + 6)
                .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_TIMER);
        buf.putInt(uriBytes.length + 1); // uint32 LE, includes trailing NUL
        buf.put(uriBytes);
        buf.put((byte) 0);
        LOG.info("Sending Flow TIMER command: {}", uri);
        write("send timer command", buf.array());
    }

    public void sendReply(final String text) {
        LOG.debug("Sending assistant simple text reply '{}'", text);

        final byte[] textBytes = StringUtils.ensureNotNull(text).getBytes(StandardCharsets.UTF_8);

        final ByteBuffer buf = ByteBuffer.allocate(textBytes.length + 2)
                .order(ByteOrder.LITTLE_ENDIAN);

        buf.put(CMD_REPLY_SIMPLE);
        buf.put(textBytes);
        buf.put((byte) 0);

        write("send simple text reply", buf.array());
    }

    public void sendReply(final String title, final String subtitle, final String text) {
        LOG.debug("Sending assistant complex text reply '{}', '{}', '{}'", title, subtitle, text);

        final byte[] titleBytes = StringUtils.ensureNotNull(title).getBytes(StandardCharsets.UTF_8);
        final byte[] subtitleBytes = StringUtils.ensureNotNull(subtitle).getBytes(StandardCharsets.UTF_8);
        final byte[] textBytes = StringUtils.ensureNotNull(text).getBytes(StandardCharsets.UTF_8);

        final int messageLength = titleBytes.length + subtitleBytes.length + textBytes.length + 3;

        final ByteBuffer buf = ByteBuffer.allocate(1 + 2 + 4 + messageLength)
                .order(ByteOrder.LITTLE_ENDIAN);

        buf.put(CMD_REPLY_COMPLEX);
        buf.putShort(COMPLEX_REPLY_RICH_TEXT);
        buf.putInt(messageLength);
        buf.put(titleBytes);
        buf.put((byte) 0);
        buf.put(subtitleBytes);
        buf.put((byte) 0);
        buf.put(textBytes);
        buf.put((byte) 0);

        write("send complex text reply", buf.array());
    }

    public void sendReply(final WeatherSpec weather) {
        // TODO finish this
        if (true) {
            LOG.warn("Reply with weather not fully implemented");
            return;
        }

        final ByteArrayOutputStream baos = new ByteArrayOutputStream();

        try {
            baos.write(0xfd); // ?
            baos.write(0x03); // ?
            baos.write(0x00); // ?
            baos.write(0x00); // ?

            baos.write(BLETypeConversions.fromUint32(weather.getTimestamp()));

            baos.write(StringUtils.ensureNotNull(weather.getLocation()).getBytes(StandardCharsets.UTF_8));
            baos.write(0);

            // FIXME long date string
            baos.write(0);

            baos.write(StringUtils.ensureNotNull(weather.getCurrentCondition()).getBytes(StandardCharsets.UTF_8));
            baos.write(0);

            // FIXME Second line for the condition
            baos.write(0);

            // FIXME

            baos.write(weather.getForecasts().size());
            for (final WeatherSpec.Daily forecast : weather.getForecasts()) {
                // FIXME
            }
        } catch (final IOException e) {
            LOG.error("Failed to encode weather payload", e);
            return;
        }

        final ByteBuffer buf = ByteBuffer.allocate(1 + 2 + 4 + baos.size())
                .order(ByteOrder.LITTLE_ENDIAN);

        buf.put(CMD_REPLY_COMPLEX);
        buf.putShort(COMPLEX_REPLY_WEATHER);
        buf.putInt(baos.size());
        buf.put(baos.toByteArray());

        write("send weather reply", buf.array());
    }

    public void sendReplyReminder() {
        // TODO implement
    }

    public void sendReplyAlarm() {
        // TODO implement
    }

    public void sendVoiceReply(final List<byte[]> voiceFrames) {
        try {
            final ZeppOsTransactionBuilder builder = createTransactionBuilder("send voice reply");

            for (final byte[] voiceFrame : voiceFrames) {
                // TODO encode
            }

            builder.queue();
        } catch (final Exception e) {
            LOG.error("Failed to send voice reply", e);
        }
    }

    public void setLanguage(final String language) {
        if (language == null) {
            LOG.warn("Assistant language is null");
            return;
        }

        final byte[] languageBytes = language.replace("_", "-").getBytes(StandardCharsets.UTF_8);

        final ByteBuffer buf = ByteBuffer.allocate(languageBytes.length + 2)
                .order(ByteOrder.LITTLE_ENDIAN);

        buf.put(CMD_SET_LANGUAGE);
        buf.put(languageBytes);
        buf.put((byte) 0);

        write("set assistant language", buf.array());
    }

    public void sendError(final byte errorCode, final String errorMessage) {
        final byte[] messageBytes = StringUtils.ensureNotNull(errorMessage).getBytes(StandardCharsets.UTF_8);

        final ByteBuffer buf = ByteBuffer.allocate(messageBytes.length + 3)
                .order(ByteOrder.LITTLE_ENDIAN);

        buf.put(CMD_ERROR);
        buf.put(errorCode);
        buf.put(messageBytes);
        buf.put((byte) 0);

        write("send assistant error", buf.array());
    }

    public void sendStartAck() {
        logFlow("TX start ack 0x03 00 (watch should enter LISTENING/VAD)");
        write("send assistant start ack", new byte[]{CMD_START_ACK, 0x00});
        beep();
    }

    private void beep() {
        if (!listeningBeep) {
            return;
        }
        try {
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            }
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP, 120);
        } catch (final Exception e) {
            LOG.warn("Could not play listening beep", e);
        }
    }

    public void sendCmdTriggered() {
        logFlow("TX forced stop 0x06");
        write("assistant cmd triggered", CMD_TRIGGERED);
    }

    public void sendVoiceMore() {
        write("assistant request more voice", CMD_REPLY_VOICE_MORE);
    }

    private void handleCapabilitiesResponse(final byte[] payload) {
        mVersion = payload[1] & 0xFF;
        if (mVersion != 3 && mVersion != 5) {
            LOG.warn("Unsupported assistant service version {}", mVersion);
            return;
        }
        // Some devices (e.g. Amazfit Band 7, version 3) only send 3 bytes
        final byte var1 = payload.length > 2 ? payload[2] : -1;
        if (var1 != 1) {
            LOG.warn("Unexpected value for var1 '{}'", var1);
        }
        final byte var2 = payload.length > 3 ? payload[3] : -1;
        if (var2 != 1) {
            LOG.warn("Unexpected value for var2 '{}'", var2);
        }

        getSupport().evaluateGBDeviceEvent(new GBDeviceEventUpdatePreferences(PREF_VERSION, mVersion));

        LOG.info("Assistant version={}, var1={}, var2={}", mVersion, var1, var2);

        if (mVersion == 3) {
            // only in Alexa (?)
            requestLanguages();
        }
    }

    private void handleSessionControl(final byte[] payload) {
        logFlow("RX session control 0x0c payload=" + GB.hexdump(payload));
        logFlow("TX session ack 0x0d");
        write("send assistant session ack", new byte[]{CMD_SESSION_CONTROL_ACK});
    }

    private String selectedSttModel() {
        return getDevicePrefs().getString(PREF_STT_MODEL, STT_MODEL_VOSK_ES);
    }

    private boolean sttVoskSelected() {
        return STT_MODEL_VOSK_ES.equals(selectedSttModel());
    }

    private boolean sttWhisperSelected() {
        final String selected = selectedSttModel();
        return STT_MODEL_WHISPER_TINY.equals(selected)
                || STT_MODEL_WHISPER_BASE.equals(selected)
                || STT_MODEL_WHISPER_MEDIUM.equals(selected);
    }

    private boolean sttModelSelected() {
        return sttVoskSelected() || sttWhisperSelected();
    }

    private boolean sttPreloadEnabled() {
        return getDevicePrefs().getBoolean(PREF_STT_PRELOAD, true);
    }

    private boolean sttEchoEnabled() {
        return getDevicePrefs().getBoolean(PREF_STT_ECHO, true);
    }

    private WhisperModelSpec whisperSpec(final String selected) {
        if (STT_MODEL_WHISPER_TINY.equals(selected)) {
            return new WhisperModelSpec(WHISPER_TINY_FILE, WHISPER_TINY_URL,
                    WHISPER_TINY_SIZE, WHISPER_TINY_SHA256);
        }
        if (STT_MODEL_WHISPER_BASE.equals(selected)) {
            return new WhisperModelSpec(WHISPER_BASE_FILE, WHISPER_BASE_URL,
                    WHISPER_BASE_SIZE, WHISPER_BASE_SHA256);
        }
        if (STT_MODEL_WHISPER_MEDIUM.equals(selected)) {
            return new WhisperModelSpec(WHISPER_MEDIUM_FILE, WHISPER_MEDIUM_URL,
                    WHISPER_MEDIUM_SIZE, WHISPER_MEDIUM_SHA256);
        }
        return null;
    }

    private void loadSttModelIfNeeded() {
        if (endpoint != ENDPOINT_ZEPP_FLOW) {
            return;
        }
        final String selected = selectedSttModel();
        if (STT_MODEL_OFF.equals(selected)) {
            logFlow("STT: disabled");
            return;
        }
        if (STT_MODEL_VOSK_ES.equals(selected)) {
            loadVoskModelIfNeeded();
            return;
        }
        if (STT_MODEL_WHISPER_TINY.equals(selected)
                || STT_MODEL_WHISPER_BASE.equals(selected)
                || STT_MODEL_WHISPER_MEDIUM.equals(selected)) {
            loadWhisperModelIfNeeded(selected);
            return;
        }
        logFlow("STT: unknown model " + selected);
    }

    private void loadVoskModelIfNeeded() {
        if (sttModelReady || sttModelLoading) {
            return;
        }
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            return;
        }
        sttModelLoading = true;
        final long start = System.currentTimeMillis();
        executor.execute(() -> {
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS);
                final File modelDir = unpackVoskModel(VOSK_ES_ASSET, VOSK_ES_DIR);
                final long unpacked = System.currentTimeMillis();
                logFlow("STT: model unpacked in " + (unpacked - start) + " ms: " + modelDir.getAbsolutePath());
                sttModel = new Model(modelDir.getAbsolutePath());
                sttModelReady = true;
                logFlow("STT: model loaded in " + (System.currentTimeMillis() - start) + " ms");
                if (sttStartPending) {
                    sttStartPending = false;
                    startSttSession();
                }
            } catch (final Exception e) {
                LOG.error("STT model load failed", e);
                logFlow("STT: model load failed: " + e);
            } finally {
                sttModelLoading = false;
            }
        });
    }

    private void reloadSttModel() {
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            return;
        }
        executor.execute(() -> {
            try {
                if (sttRecognizer != null) {
                    sttRecognizer.close();
                    sttRecognizer = null;
                }
                if (sttModel != null) {
                    sttModel.close();
                    sttModel = null;
                }
                if (whisperEngine != null) {
                    whisperEngine.release();
                    whisperEngine = null;
                }
            } catch (final Exception e) {
                LOG.warn("STT reload failed", e);
            }
            sttModelReady = false;
            sttModelLoading = false;
            whisperModelReady = false;
            whisperModelLoading = false;
            sttStartPending = false;
            loadSttModelIfNeeded();
        });
    }

    private void loadWhisperModelIfNeeded(final String selected) {
        if (whisperModelLoading || whisperModelReady) {
            return;
        }
        final WhisperModelSpec spec = whisperSpec(selected);
        if (spec == null) {
            return;
        }
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            return;
        }
        whisperModelLoading = true;
        final long start = System.currentTimeMillis();
        executor.execute(() -> {
            try {
                final File modelFile = ensureWhisperModel(spec);
                whisperModelPath = modelFile.getAbsolutePath();
                if (sttPreloadEnabled()) {
                    final WhisperEngine engine = new WhisperEngine(getContext(), whisperModelPath);
                    final long loadStart = System.currentTimeMillis();
                    engine.load();
                    whisperEngine = engine;
                    whisperModelReady = true;
                    logFlow("Whisper: loaded " + spec.fileName + " in "
                            + (System.currentTimeMillis() - loadStart) + " ms");
                } else {
                    logFlow("Whisper: model ready on disk, preload disabled: " + modelFile.getAbsolutePath());
                }
                logFlow("Whisper: setup finished in " + (System.currentTimeMillis() - start) + " ms");
                if (sttStartPending && sttWhisperSelected()) {
                    sttStartPending = false;
                    startSttSession();
                }
            } catch (final Exception e) {
                LOG.error("Whisper model setup failed", e);
                logFlow("Whisper: model setup failed: " + e);
            } finally {
                whisperModelLoading = false;
            }
        });
    }

    private File ensureWhisperModel(final WhisperModelSpec spec) throws Exception {
        final File dir = new File(getContext().getFilesDir(), WHISPER_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Could not create " + dir);
        }
        final File target = new File(dir, spec.fileName);
        if (target.isFile() && target.length() == spec.size) {
            logFlow("Whisper: model already present: " + target.getAbsolutePath());
            return target;
        }
        final File tmp = new File(dir, spec.fileName + ".part");
        if (tmp.exists() && !tmp.delete()) {
            throw new IOException("Could not remove " + tmp);
        }
        logFlow("Whisper: downloading " + spec.fileName + " (" + (spec.size / 1048576) + " MB)");
        final OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .build();
        final Request request = new Request.Builder().url(spec.url).build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code() + " downloading " + spec.url);
            }
            final long total = response.body().contentLength();
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long done = 0;
            int lastPercent = -1;
            try (InputStream in = response.body().byteStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                final byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    done += read;
                    final long expected = total > 0 ? total : spec.size;
                    final int percent = (int) Math.min(100, done * 100 / Math.max(1, expected));
                    if (percent >= lastPercent + 10) {
                        lastPercent = percent;
                        logFlow("Whisper: download " + percent + "% (" + (done / 1048576) + " MB)");
                    }
                }
            }
            final String actual = toHex(digest.digest());
            if (!spec.sha256.equalsIgnoreCase(actual)) {
                throw new IOException("SHA-256 mismatch for " + spec.fileName
                        + ": expected " + spec.sha256 + ", got " + actual);
            }
            if (target.exists() && !target.delete()) {
                throw new IOException("Could not replace " + target);
            }
            if (!tmp.renameTo(target)) {
                throw new IOException("Could not rename " + tmp + " to " + target);
            }
            logFlow("Whisper: downloaded and verified " + spec.fileName);
            return target;
        }
    }

    private String toHex(final byte[] bytes) {
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private void startSttSession() {
        if (!sttModelSelected()) {
            logFlow("STT: disabled by preference");
            return;
        }
        if (sttWhisperSelected()) {
            sttPcmBuffer = new ByteArrayOutputStream(16000 * 2 * 8);
            logFlow("Whisper: session buffer reset");
            return;
        }
        if (!sttModelReady) {
            sttStartPending = true;
            logFlow("STT: model not ready; waiting for load");
            return;
        }
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            return;
        }
        executor.execute(() -> {
            try {
                if (sttRecognizer != null) {
                    sttRecognizer.close();
                }
                sttRecognizer = new Recognizer(sttModel, 16000.0f);
                logFlow("STT: recognizer ready");
            } catch (final Exception e) {
                LOG.error("STT recognizer init failed", e);
                sttRecognizer = null;
                logFlow("STT: recognizer init failed: " + e);
            }
        });
    }

    private void feedStt(final byte[] pcm, final int length, final long now) {
        if (!sttModelSelected() || sttFinalized || sttReplySent) {
            return;
        }
        if (sttFirstFrameMs == 0) {
            sttFirstFrameMs = now;
            logFlow("STT: first PCM frame");
        }
        sttPcmBytes += length;
        sttFrameCount++;
        final byte[] copy = Arrays.copyOf(pcm, length);
        if (sttWhisperSelected()) {
            synchronized (this) {
                if (sttPcmBuffer == null) {
                    sttPcmBuffer = new ByteArrayOutputStream(16000 * 2 * 8);
                }
                sttPcmBuffer.write(copy, 0, copy.length);
            }
            return;
        }
        if (!sttModelReady) {
            return;
        }
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            return;
        }
        executor.execute(() -> {
            final Recognizer recognizer = sttRecognizer;
            if (recognizer == null) {
                return;
            }
            try {
                recognizer.acceptWaveForm(copy, copy.length);
                final String partial = parseVoskText(recognizer.getPartialResult(), "partial");
                if (partial != null && !partial.isEmpty()) {
                    if (sttFirstPartialMs == 0) {
                        sttFirstPartialMs = System.currentTimeMillis();
                        logFlow("STT: first partial after " + (sttFirstPartialMs - sttFirstFrameMs)
                                + " ms: " + truncate(partial));
                    }
                    sttPartialText = partial;
                }
            } catch (final Exception e) {
                LOG.error("STT acceptWaveform failed", e);
            }
        });
    }

    private void finalizeStt() {
        if (sttFinalized || sttReplySent) {
            maybeSendSttReply();
            return;
        }
        if (sttWhisperSelected()) {
            finalizeWhisperStt();
            return;
        }
        if (!sttModelSelected() || !sttModelReady) {
            sttFinalized = true;
            sttFinalText = "";
            sttFinalMs = System.currentTimeMillis();
            logFlow("STT: final without a loaded model");
            maybeSendSttReply();
            return;
        }
        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            sttFinalized = true;
            sttFinalText = "";
            sttFinalMs = System.currentTimeMillis();
            maybeSendSttReply();
            return;
        }
        executor.execute(() -> {
            String text = "";
            final Recognizer recognizer = sttRecognizer;
            try {
                if (recognizer != null) {
                    text = parseVoskText(recognizer.getFinalResult(), "text");
                }
            } catch (final Exception e) {
                LOG.error("STT getFinalResult failed", e);
            }
            sttFinalized = true;
            sttFinalMs = System.currentTimeMillis();
            sttFinalText = text == null ? "" : text.trim();
            final long first = sttFirstFrameMs > 0 ? sttFirstFrameMs : sttSessionStartMs;
            logFlow("STT: final after " + (sttFirstFrameMs == 0 ? -1 : sttFinalMs - first)
                    + " ms, audio=" + (sttPcmBytes / 32) + " ms: " + truncate(sttFinalText));
            handler.post(this::maybeSendSttReply);
        });
    }

    private void finalizeWhisperStt() {
        final byte[] pcm;
        synchronized (this) {
            pcm = sttPcmBuffer == null ? new byte[0] : sttPcmBuffer.toByteArray();
        }
        final File captureDir = beginCapture(pcm);
        if (pcm.length == 0) {
            sttFinalized = true;
            sttFinalText = "";
            sttFinalMs = System.currentTimeMillis();
            finishCapture(captureDir, "no_pcm", "", "", 0, 0, 0);
            logFlow("Whisper: no PCM captured");
            maybeSendSttReply();
            return;
        }

        final byte[] trimmed = trimVadPcm(pcm);
        final byte[] prepared = audioFilterEnabled ? applyAudioFilter(trimmed) : trimmed;
        final byte[] whisperPcm = padWhisperPcm(prepared, whisperMinMs);
        final int speechBytes = (vadVoiceStartBytes >= 0 && vadLastVoiceBytes > vadVoiceStartBytes)
                ? vadLastVoiceBytes - vadVoiceStartBytes : 0;
        final int speechMs = speechBytes / 32;
        writeCapturePrepared(captureDir, trimmed, prepared, speechMs);
        writeCaptureWhisper(captureDir, whisperPcm);
        logFlow("VAD audio: raw=" + (pcm.length / 32) + " ms, trimmed=" + (trimmed.length / 32)
                + " ms, voice=" + speechMs + " ms, rms_raw=" + rmsOf(pcm)
                + ", rms_prepared=" + rmsOf(prepared) + ", filter=" + audioFilterEnabled);
        logFlow("Whisper input: prepared=" + (prepared.length / 32)
                + " ms, padded=" + (whisperPcm.length / 32) + " ms");

        if (speechMs < sttMinSpeechMs) {
            sttFinalized = true;
            sttFinalText = "No se detectó voz";
            sttFinalMs = System.currentTimeMillis();
            final long first = sttFirstFrameMs > 0 ? sttFirstFrameMs : sttSessionStartMs;
            finishCapture(captureDir, "short_speech", "No se detectó voz", "", 0, 0, speechMs);
            logFlow("Whisper: skipped, voice=" + speechMs + " ms < min=" + sttMinSpeechMs
                    + " ms, captured=" + (pcm.length / 32) + " ms, after="
                    + (sttFinalMs - first) + " ms");
            maybeSendSttReply();
            return;
        }

        final ExecutorService executor = sttExecutor;
        if (executor == null) {
            sttFinalized = true;
            sttFinalText = "";
            sttFinalMs = System.currentTimeMillis();
            finishCapture(captureDir, "no_executor", "", "", 0, 0, speechMs);
            maybeSendSttReply();
            return;
        }
        executor.execute(() -> {
            String text = "";
            String plainText = "";
            long processingMs = 0;
            int tokenCount = -1;
            String failure = null;
            try {
                if (whisperEngine == null || !whisperEngine.isLoaded()) {
                    if (whisperModelPath == null) {
                        throw new IOException("Whisper model is not downloaded");
                    }
                    final WhisperEngine engine = new WhisperEngine(getContext(), whisperModelPath);
                    engine.load();
                    whisperEngine = engine;
                }
                final File wav = writeWhisperWav(whisperPcm);
                if (sttConfidenceEnabled) {
                    try {
                        final String selectedModel = selectedSttModel();
                        final int effectiveBeam = STT_MODEL_WHISPER_BASE.equals(selectedModel)
                                || STT_MODEL_WHISPER_MEDIUM.equals(selectedModel)
                                ? 1 : Math.max(1, whisperBeamSize);
                        logFlow("Whisper config: beam=" + effectiveBeam
                                + ", prompt=\"" + truncate(whisperInitialPrompt) + "\"");
                        final WhisperEngine.ConfidenceResult confidence =
                                whisperEngine.transcribePcmWithConfidence(
                                        whisperPcm,
                                        whisperLanguage,
                                        sttConfidenceAll,
                                        sttConfidenceThreshold,
                                        effectiveBeam,
                                        whisperInitialPrompt
                                );
                        text = confidence.getAnnotatedText();
                        plainText = confidence.getText();
                        processingMs = confidence.getProcessingTimeMs();
                        tokenCount = confidence.getTokens().size();
                        logFlow("Whisper confidence: tokens=" + tokenCount
                                + ", annotated=" + truncate(text)
                                + ", plain=" + truncate(plainText));
                    } catch (final Exception confidenceError) {
                        LOG.warn("Whisper confidence failed, falling back to plain text", confidenceError);
                        logFlow("Whisper confidence failed, fallback: " + confidenceError);
                        final WhisperResult result = whisperEngine.transcribe(wav.getAbsolutePath(), whisperLanguage);
                        text = result.getText();
                        plainText = text;
                        processingMs = result.getProcessingTimeMs();
                        tokenCount = -1;
                    }
                } else {
                    final WhisperResult result = whisperEngine.transcribe(wav.getAbsolutePath(), whisperLanguage);
                    text = result.getText();
                    plainText = text;
                    processingMs = result.getProcessingTimeMs();
                    tokenCount = -1;
                }
                logFlow("Whisper: processing=" + processingMs + " ms, text=" + truncate(plainText));
                if (!sttPreloadEnabled()) {
                    whisperEngine.release();
                    whisperEngine = null;
                }
            } catch (final Exception e) {
                failure = "whisper_error";
                LOG.error("Whisper transcription failed", e);
                logFlow("Whisper: transcription failed: " + e);
            }
            sttPlainText = plainText;
            if (llmEnabled && failure == null && !plainText.trim().isEmpty()) {
                try {
                    final String endpoint = llmProvider != null && "custom".equals(llmProvider)
                            ? llmEndpoint : LlmClient.DEFAULT_ENDPOINT;
                    final long llmStarted = System.currentTimeMillis();
                    final JSONObject llm = LlmClient.ask(
                            endpoint,
                            llmApiKey,
                            llmModel,
                            llmMaxTokens,
                            plainText,
                            text,
                            llmSystemPrompt
                    );
                    logFlow("LLM latency: " + (System.currentTimeMillis() - llmStarted)
                            + " ms, model=" + llmModel);
                    if (llm != null) {
                        final String tipo = llm.optString("tipo", "");
                        final String answer = llm.optString("respuesta", "").trim();
                        final String corrected = llm.optString("texto_corregido", "").trim();
                        final String skill = llm.optString("skill", "").trim();
                        boolean confirm = llm.optBoolean("requiere_confirmacion", false);
                        final boolean autoSkill = isAutoExecuteSkill(skill);
                        if (autoSkill) {
                            confirm = false;
                        }
                        String display = !answer.isEmpty() ? answer : (!corrected.isEmpty() ? corrected : text);
                        if (confirm && !display.contains("¿")) {
                            display = display + " ¿Confirmas?";
                        }
                        text = display;
                        pendingSkillUri = null;
                        if (llmUseSkills && !confirm && !skill.isEmpty() && !"null".equalsIgnoreCase(skill)) {
                            final String uri = buildSkillUri(skill, llm.optJSONObject("args"));
                            if (uri != null) {
                                pendingSkillUri = uri;
                                logFlow("LLM skill queued: " + skill + " -> " + uri);
                            } else {
                                logFlow("LLM skill rejected: " + skill);
                            }
                        }
                        logFlow("LLM: tipo=" + tipo + " skill=" + skill
                                + " confirm=" + confirm + " answer=" + truncate(display));
                    }
                } catch (final Exception llmError) {
                    LOG.warn("LLM request failed", llmError);
                    logFlow("LLM failed, keeping transcription: " + llmError);
                }
            }
            final int finalTokenCount = tokenCount;
            final String finishReason;
            if (failure != null) {
                finishReason = failure;
            } else if (text == null || text.trim().isEmpty()) {
                finishReason = "empty_transcript";
            } else {
                finishReason = "ok";
            }
            finishCapture(captureDir, finishReason, plainText, text, finalTokenCount, processingMs, speechMs);

            byte[] mp3 = null;
            long mp3Ms = 0;
            if (sttPlaybackEnabled && !"off".equals(playbackSource)) {
                try {
                    final byte[] playbackPcm = "received".equals(playbackSource) ? pcm : prepared;
                    final long encodeStart = System.currentTimeMillis();
                    mp3 = encodeMp3(playbackPcm);
                    mp3Ms = System.currentTimeMillis() - encodeStart;
                    logFlow("MP3 playback: encoded " + (mp3 == null ? 0 : mp3.length)
                            + " bytes in " + mp3Ms + " ms");
                } catch (final Exception e) {
                    LOG.error("MP3 encode failed", e);
                    logFlow("MP3 playback encode failed: " + e);
                }
            }
            sttFinalized = true;
            sttFinalMs = System.currentTimeMillis();
            sttFinalText = text == null ? "" : text.trim();
            final long first = sttFirstFrameMs > 0 ? sttFirstFrameMs : sttSessionStartMs;
            logFlow("STT: final after " + (sttFirstFrameMs == 0 ? -1 : sttFinalMs - first)
                    + " ms, audio=" + (sttPcmBytes / 32) + " ms, whisper_processing="
                    + processingMs + " ms, mp3=" + mp3Ms + " ms: " + truncate(sttFinalText));
            final byte[] playback = mp3;
            final Prefs prefs = getDevicePrefs();
            final short endpoint = parseEndpoint(prefs, "zepp_os_flow_lab_endpoint", "4a");
            final boolean encrypted = prefs.getBoolean("zepp_os_flow_lab_encrypted", true);
            handler.post(() -> {
                maybeSendSttReply();
                if (playback != null && playback.length > 0) {
                    handler.postDelayed(() -> sendAudioBytes(playback, endpoint, encrypted), 300);
                }
            });
        });
    }

    private byte[] trimVadPcm(final byte[] pcm) {
        if (vadVoiceStartBytes < 0 || vadLastVoiceBytes <= vadVoiceStartBytes) {
            return pcm;
        }
        final int start = Math.max(0, vadVoiceStartBytes - (int) (vadPreRollMs * 32));
        final int end = Math.min(pcm.length, vadLastVoiceBytes + (int) (vadPostRollMs * 32));
        if (start >= end) {
            return pcm;
        }
        return Arrays.copyOfRange(pcm, start, end);
    }

    private byte[] applyAudioFilter(final byte[] pcm) {
        final int sampleCount = pcm.length / 2;
        if (sampleCount == 0) {
            return pcm;
        }
        final double[] work = new double[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            work[i] = (short) ((pcm[i * 2] & 0xff) | ((pcm[i * 2 + 1] & 0xff) << 8));
        }
        final double rmsIn = rmsDbfs(work, sampleCount);
        final double peakIn = peakDbfs(work, sampleCount);

        if (audioPreemphasis) {
            double previous = work[0];
            for (int i = 0; i < sampleCount; i++) {
                final double current = work[i];
                work[i] = current - 0.97 * previous;
                previous = current;
            }
        }

        double mean = 0;
        for (final double value : work) {
            mean += value;
        }
        mean /= sampleCount;
        for (int i = 0; i < sampleCount; i++) {
            work[i] -= mean;
        }

        final double dt = 1.0 / 16000.0;
        if (audioHighpassHz > 0) {
            final double rc = 1.0 / (2.0 * Math.PI * audioHighpassHz);
            final double alpha = rc / (rc + dt);
            double prevX = 0;
            double prevY = 0;
            for (int i = 0; i < sampleCount; i++) {
                final double x = work[i];
                final double y = alpha * (prevY + x - prevX);
                prevX = x;
                prevY = y;
                work[i] = y;
            }
        }

        if (audioNoiseGate) {
            applyNoiseGate(work, sampleCount);
        }

        if (audioLowpassHz > 0 && audioLowpassHz < 7900) {
            final double rc = 1.0 / (2.0 * Math.PI * audioLowpassHz);
            final double alpha = dt / (rc + dt);
            double prevY = 0;
            for (int i = 0; i < sampleCount; i++) {
                prevY += alpha * (work[i] - prevY);
                work[i] = prevY;
            }
        }

        if (audioNormalize) {
            normalizeLoudness(work, sampleCount);
        } else {
            applyPeakLimiter(work, sampleCount);
        }

        final double rmsOut = rmsDbfs(work, sampleCount);
        final double peakOut = peakDbfs(work, sampleCount);
        logFlow(String.format(Locale.US,
                "Audio filter: n=%d, rms_in=%.1f dBFS, peak_in=%.1f dBFS, "
                        + "rms_out=%.1f dBFS, peak_out=%.1f dBFS, hp=%d Hz, lp=%d Hz, "
                        + "gate=%s (%.0f dBFS), normalize=%s (target=%d dBFS, limit=%d dBFS)",
                sampleCount, rmsIn, peakIn, rmsOut, peakOut,
                audioHighpassHz, audioLowpassHz, audioNoiseGate, (double) audioNoiseGateDb,
                audioNormalize, audioTargetRmsDb, audioLimiterDb));

        final byte[] out = new byte[pcm.length];
        for (int i = 0; i < sampleCount; i++) {
            int value = (int) Math.round(work[i]);
            value = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
            out[i * 2] = (byte) (value & 0xff);
            out[i * 2 + 1] = (byte) ((value >> 8) & 0xff);
        }
        return out;
    }

    /**
     * Light downward expander. It attenuates steady background noise between
     * words without the metallic artefacts of aggressive spectral denoising.
     * Off by default; speech at normal level is not affected.
     */
    private void applyNoiseGate(final double[] work, final int sampleCount) {
        final double threshold = Short.MAX_VALUE * Math.pow(10.0, audioNoiseGateDb / 20.0);
        if (threshold <= 0) {
            return;
        }
        final double attack = Math.exp(-1.0 / (0.005 * 16000.0));
        final double release = Math.exp(-1.0 / (0.100 * 16000.0));
        final double floorGain = Math.pow(10.0, -24.0 / 20.0);
        double envelope = 0;
        for (int i = 0; i < sampleCount; i++) {
            final double absolute = Math.abs(work[i]);
            final double coefficient = absolute > envelope ? attack : release;
            envelope = coefficient * envelope + (1.0 - coefficient) * absolute;
            if (envelope < threshold) {
                final double gain = Math.max(floorGain, envelope / threshold);
                work[i] *= gain;
            }
        }
    }

    /**
     * Normalise average speech level to a stable RMS target, then apply a
     * sample-peak ceiling so that the result never clips. Whisper is sensitive
     * to very quiet and clipped input; this keeps the level uniform.
     */
    private void normalizeLoudness(final double[] work, final int sampleCount) {
        double sumSquares = 0;
        for (final double value : work) {
            sumSquares += value * value;
        }
        final double rms = Math.sqrt(sumSquares / sampleCount);
        if (rms < 1.0) {
            return;
        }
        final double target = Short.MAX_VALUE * Math.pow(10.0, audioTargetRmsDb / 20.0);
        double gain = target / rms;
        gain = Math.max(0.05, Math.min(20.0, gain));
        for (int i = 0; i < sampleCount; i++) {
            work[i] *= gain;
        }
        applyPeakLimiter(work, sampleCount);
    }

    private void applyPeakLimiter(final double[] work, final int sampleCount) {
        final double ceiling = Short.MAX_VALUE * Math.pow(10.0, audioLimiterDb / 20.0);
        double peak = 0;
        for (final double value : work) {
            peak = Math.max(peak, Math.abs(value));
        }
        if (peak > ceiling && peak > 0) {
            final double scale = ceiling / peak;
            for (int i = 0; i < sampleCount; i++) {
                work[i] *= scale;
            }
        }
    }

    private double rmsDbfs(final double[] samples, final int sampleCount) {
        double sumSquares = 0;
        for (final double sample : samples) {
            sumSquares += sample * sample;
        }
        final double rms = Math.sqrt(sumSquares / sampleCount);
        return 20.0 * Math.log10(Math.max(rms, 1.0) / Short.MAX_VALUE);
    }

    private double peakDbfs(final double[] samples, final int sampleCount) {
        double peak = 0;
        for (final double sample : samples) {
            peak = Math.max(peak, Math.abs(sample));
        }
        return 20.0 * Math.log10(Math.max(peak, 1.0) / Short.MAX_VALUE);
    }

    private int rmsOf(final byte[] pcm) {
        final int sampleCount = pcm.length / 2;
        if (sampleCount == 0) {
            return 0;
        }
        double sum = 0;
        for (int i = 0; i < sampleCount; i++) {
            final short sample = (short) ((pcm[i * 2] & 0xff) | ((pcm[i * 2 + 1] & 0xff) << 8));
            sum += (double) sample * sample;
        }
        return (int) Math.sqrt(sum / sampleCount);
    }

    private void runConfidenceSelfTest(final File wavFile) {
        try {
            final byte[] wav = new byte[(int) wavFile.length()];
            try (FileInputStream input = new FileInputStream(wavFile)) {
                int offset = 0;
                while (offset < wav.length) {
                    final int read = input.read(wav, offset, wav.length - offset);
                    if (read <= 0) break;
                    offset += read;
                }
            }
            final byte[] pcm = Arrays.copyOfRange(wav, Math.min(44, wav.length), wav.length);
            final WhisperEngine engine = whisperEngine;
            if (engine == null || !engine.isLoaded()) {
                logFlow("Whisper confidence self-test: model not ready");
                return;
            }
            final int beam = parseIntPref(getDevicePrefs(), PREF_WHISPER_BEAM, 5);
            final String prompt = getDevicePrefs().getString(PREF_WHISPER_PROMPT, DEFAULT_WHISPER_PROMPT);
            final WhisperEngine.ConfidenceResult result =
                    engine.transcribePcmWithConfidence(pcm, whisperLanguage, true, 0.85f, beam, prompt);
            logFlow("Whisper confidence self-test: plain=" + truncate(result.getText())
                    + " annotated=" + truncate(result.getAnnotatedText())
                    + " tokens=" + result.getTokens().size()
                    + " processing=" + result.getProcessingTimeMs() + " ms");
        } catch (final Throwable t) {
            LOG.error("Whisper confidence self-test failed", t);
            logFlow("Whisper confidence self-test failed: " + t);
        }
    }

    private void runMp3SelfTest() {
        try {
            final int sampleRate = 16000;
            final int samples = sampleRate;
            final byte[] pcm = new byte[samples * 2];
            for (int i = 0; i < samples; i++) {
                final short value = (short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * i / sampleRate)
                        * 0.3 * Short.MAX_VALUE);
                pcm[i * 2] = (byte) (value & 0xff);
                pcm[i * 2 + 1] = (byte) ((value >> 8) & 0xff);
            }
            final byte[] mp3 = encodeMp3(pcm);
            logFlow("MP3 self-test: " + (mp3 == null ? 0 : mp3.length) + " bytes from 16000 Hz PCM");
        } catch (final Exception e) {
            LOG.warn("MP3 self-test failed", e);
            logFlow("MP3 self-test failed: " + e);
        }
    }

    private byte[] encodeMp3(final byte[] pcm) {
        final int sampleCount = pcm.length / 2;
        if (sampleCount == 0) {
            return new byte[0];
        }
        final short[] samples = new short[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            samples[i] = (short) ((pcm[i * 2] & 0xff) | ((pcm[i * 2 + 1] & 0xff) << 8));
        }
        // The official Flow TTS MP3 frames are MPEG-2 Layer III, 16 kHz,
        // 32 kbps mono (header ff f3 48 c4). Keep 16 kHz as the default; the
        // preference remains for controlled experiments.
        final int requestedRate = parseIntPref(getDevicePrefs(), PREF_MP3_SAMPLE_RATE, 16000);
        final int outputSampleRate = Math.max(8000, Math.min(48000, requestedRate));
        final int outputSampleCount = (int) Math.round(sampleCount * (double) outputSampleRate / 16000.0);
        final short[] resampled = new short[outputSampleCount];
        for (int i = 0; i < outputSampleCount; i++) {
            final double position = i * 16000.0 / outputSampleRate;
            final int index = (int) position;
            final double fraction = position - index;
            final int s0 = samples[Math.min(index, sampleCount - 1)];
            final int s1 = samples[Math.min(index + 1, sampleCount - 1)];
            resampled[i] = (short) Math.round(s0 + (s1 - s0) * fraction);
        }
        final LameBuilder builder = new LameBuilder()
                .setInSampleRate(outputSampleRate)
                .setOutChannels(1)
                .setOutBitrate(outputSampleRate <= 24000 ? 32 : 128)
                .setOutSampleRate(outputSampleRate)
                .setMode(LameBuilder.Mode.MONO)
                .setQuality(5)
                .setVbrMode(LameBuilder.VbrMode.VBR_OFF);
        final AndroidLame lame = builder.build();
        final byte[] encodedBuffer = new byte[outputSampleCount * 2 + 8192];
        // encodeBufferInterLeaved() reads L/R pairs. With a mono buffer it
        // advances two input samples per MP3 frame, making the voice play at
        // double speed/pitch (the classic "chipmunk" effect). Use the
        // non-interleaved entry point for mono instead.
        final int encoded = lame.encode(resampled, resampled, outputSampleCount, encodedBuffer);
        final byte[] flushBuffer = new byte[8192];
        final int flushed = lame.flush(flushBuffer);
        lame.close();
        final int encodedBytes = Math.max(0, encoded);
        final int flushedBytes = Math.max(0, flushed);
        final byte[] out = new byte[encodedBytes + flushedBytes];
        System.arraycopy(encodedBuffer, 0, out, 0, encodedBytes);
        System.arraycopy(flushBuffer, 0, out, encodedBytes, flushedBytes);
        logFlow("MP3 encode: requested=" + requestedRate + " Hz, output="
                + outputSampleRate + " Hz, samples=" + outputSampleCount
                + ", pcm=" + sampleCount);
        if (out.length >= 4) {
            logFlow(String.format(Locale.US, "MP3 header: %02x %02x %02x %02x",
                    out[0] & 0xff, out[1] & 0xff, out[2] & 0xff, out[3] & 0xff));
        }
        try {
            final File playbackFile = new File(getContext().getCacheDir(), "whisper-playback.mp3");
            try (FileOutputStream fos = new FileOutputStream(playbackFile)) {
                fos.write(out);
            }
            logFlow("MP3 file: " + playbackFile.getAbsolutePath() + " (" + out.length + " bytes)");
        } catch (final Exception e) {
            LOG.warn("Could not save playback MP3", e);
        }
        return out;
    }

    private void sendAudioBytes(final byte[] mp3, final short endpoint, final boolean encrypted) {
        if (mp3 == null || mp3.length == 0) {
            return;
        }
        final int paddedLength = ((mp3.length + 8191) / 8192) * 8192;
        final byte[] padded = Arrays.copyOf(mp3, paddedLength);
        logFlow("TX processed audio: " + mp3.length + " bytes, " + (paddedLength / 8192) + " chunks");
        for (int offset = 0; offset < paddedLength; offset += 8192) {
            final ByteBuffer chunk = ByteBuffer.allocate(6 + 8192).order(ByteOrder.LITTLE_ENDIAN);
            chunk.put((byte) 0x0a);
            chunk.put((byte) 0x00);
            chunk.putInt(8192);
            chunk.put(padded, offset, 8192);
            getSupport().writeToChunked2021("send processed audio chunk", endpoint, chunk.array(), encrypted);
        }
        final byte[] finalPadding = new byte[1504];
        Arrays.fill(finalPadding, (byte) 0x55);
        final ByteBuffer end = ByteBuffer.allocate(6 + 1504).order(ByteOrder.LITTLE_ENDIAN);
        end.put((byte) 0x0a);
        end.put((byte) 0x01);
        end.putInt(1504);
        end.put(finalPadding);
        getSupport().writeToChunked2021("send processed audio end", endpoint, end.array(), encrypted);
    }

    private File writeWhisperWav(final byte[] pcm) throws IOException {
        final File file = new File(getContext().getCacheDir(), "whisper-input.wav");
        writeWavFile(file, pcm);
        return file;
    }

    private void writeWavFile(final File file, final byte[] pcm) throws IOException {
        final int sampleRate = 16000;
        final int channels = 1;
        final int bitsPerSample = 16;
        final int dataLength = pcm == null ? 0 : pcm.length;
        final int byteRate = sampleRate * channels * bitsPerSample / 8;
        final int blockAlign = channels * bitsPerSample / 8;
        final ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        header.putInt(36 + dataLength);
        header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) channels);
        header.putInt(sampleRate);
        header.putInt(byteRate);
        header.putShort((short) blockAlign);
        header.putShort((short) bitsPerSample);
        header.put("data".getBytes(StandardCharsets.US_ASCII));
        header.putInt(dataLength);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(header.array());
            if (pcm != null) {
                out.write(pcm);
            }
        }
    }

    /**
     * Starts a per-session capture for VAD/audio debugging. The raw WAV is the
     * complete decoded watch stream before VAD trimming and filtering; later
     * trimmed.wav and prepared.wav are written beside it.
     */
    private File beginCapture(final byte[] pcm) {
        if (!saveCaptureEnabled) {
            return null;
        }
        try {
            final File external = getContext().getExternalFilesDir(null);
            final File root = new File(external != null ? external : getContext().getFilesDir(), "flow-captures");
            final String id = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date())
                    + "-" + sttFrameCount;
            final File dir = new File(root, id);
            if (!dir.mkdirs()) {
                logFlow("Capture: could not create " + dir.getAbsolutePath());
                return null;
            }
            writeWavFile(new File(dir, "raw.wav"), pcm);
            appendCaptureMeta(dir, "id", id);
            appendCaptureMeta(dir, "created", new Date().toString());
            appendCaptureMeta(dir, "raw_ms", pcm.length / 32);
            appendCaptureMeta(dir, "stt_pcm_ms", sttPcmBytes / 32);
            appendCaptureMeta(dir, "frames", sttFrameCount);
            appendCaptureMeta(dir, "vad_voice_start_byte", vadVoiceStartBytes);
            appendCaptureMeta(dir, "vad_last_voice_byte", vadLastVoiceBytes);
            appendCaptureMeta(dir, "vad_threshold", vadThreshold);
            appendCaptureMeta(dir, "vad_silence_ms", vadSilenceMs);
            appendCaptureMeta(dir, "vad_preroll_ms", vadPreRollMs);
            appendCaptureMeta(dir, "vad_postroll_ms", vadPostRollMs);
            appendCaptureMeta(dir, "vad_no_voice_ms", vadNoVoiceMs);
            appendCaptureMeta(dir, "start_ack_ms", startAckDelayMs);
            appendCaptureMeta(dir, "min_speech_ms", sttMinSpeechMs);
            appendCaptureMeta(dir, "filter", audioFilterEnabled);
            appendCaptureMeta(dir, "highpass_hz", audioHighpassHz);
            appendCaptureMeta(dir, "lowpass_hz", audioLowpassHz);
            appendCaptureMeta(dir, "normalize", audioNormalize);
            appendCaptureMeta(dir, "target_rms_db", audioTargetRmsDb);
            appendCaptureMeta(dir, "limiter_db", audioLimiterDb);
            appendCaptureMeta(dir, "noise_gate", audioNoiseGate);
            appendCaptureMeta(dir, "noise_gate_db", audioNoiseGateDb);
            appendCaptureMeta(dir, "preemphasis", audioPreemphasis);
            appendCaptureMeta(dir, "mp3_sample_rate", getDevicePrefs().getString(PREF_MP3_SAMPLE_RATE, "16000"));
            logFlow("Capture: saved " + dir.getAbsolutePath());
            return dir;
        } catch (final Exception e) {
            LOG.warn("Could not start flow capture", e);
            logFlow("Capture: failed: " + e);
            return null;
        }
    }

    private byte[] padWhisperPcm(final byte[] pcm, final int minMs) {
        final int minBytes = 16000 * 2 * Math.max(0, minMs) / 1000;
        if (pcm.length >= minBytes) {
            return pcm;
        }
        final int leadingSilence = 16000 * 2 * 250 / 1000;
        final int target = Math.max(minBytes, pcm.length + leadingSilence);
        final byte[] out = new byte[target];
        System.arraycopy(pcm, 0, out, leadingSilence, pcm.length);
        return out;
    }

    private void writeCaptureWhisper(final File dir, final byte[] pcm) {
        if (dir == null) {
            return;
        }
        try {
            writeWavFile(new File(dir, "whisper.wav"), pcm);
            appendCaptureMeta(dir, "whisper_ms", pcm.length / 32);
        } catch (final Exception e) {
            LOG.warn("Could not write whisper capture", e);
        }
    }

    private void writeCapturePrepared(final File dir, final byte[] trimmed, final byte[] prepared, final int speechMs) {
        if (dir == null) {
            return;
        }
        try {
            writeWavFile(new File(dir, "trimmed.wav"), trimmed);
            writeWavFile(new File(dir, "prepared.wav"), prepared);
            appendCaptureMeta(dir, "trimmed_ms", trimmed.length / 32);
            appendCaptureMeta(dir, "prepared_ms", prepared.length / 32);
            appendCaptureMeta(dir, "voice_ms", speechMs);
            appendCaptureMeta(dir, "rms_raw", rmsOf(trimmed));
            appendCaptureMeta(dir, "rms_prepared", rmsOf(prepared));
        } catch (final Exception e) {
            LOG.warn("Could not write prepared capture", e);
            logFlow("Capture: prepared write failed: " + e);
        }
    }

    private void finishCapture(final File dir, final String reason, final String plain,
                               final String annotated, final int tokenCount, final long processingMs,
                               final int speechMs) {
        if (dir == null) {
            return;
        }
        final String plainText = plain == null ? "" : plain;
        final String annotatedText = annotated == null ? "" : annotated;
        final boolean review = !"ok".equals(reason) || plainText.isEmpty() || tokenCount == 0;
        appendCaptureMeta(dir, "reason", reason);
        appendCaptureMeta(dir, "voice_ms", speechMs);
        appendCaptureMeta(dir, "tokens", tokenCount);
        appendCaptureMeta(dir, "whisper_processing_ms", processingMs);
        appendCaptureMeta(dir, "transcript_plain", plainText);
        appendCaptureMeta(dir, "transcript_annotated", annotatedText);
        appendCaptureMeta(dir, "needs_review", review);
        logFlow("Capture: finished " + dir.getName() + " reason=" + reason
                + " review=" + review + " tokens=" + tokenCount);
    }

    private void appendCaptureMeta(final File dir, final String key, final Object value) {
        if (dir == null) {
            return;
        }
        final String safe = String.valueOf(value).replace('\r', ' ').replace('\n', ' ');
        try (FileOutputStream out = new FileOutputStream(new File(dir, "meta.txt"), true)) {
            out.write((key + "=" + safe + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (final Exception e) {
            LOG.warn("Could not append capture metadata", e);
        }
    }

    private void maybeSendSttReply() {
        if (!sttFlowReady || sttReplySent || !sttFinalized) {
            return;
        }
        if (holdActive) {
            holdActive = false;
            handler.removeCallbacks(holdTimeout);
            logFlow("hold: response ready, sending 0x06 and releasing listening");
            beep();
            sendCmdTriggered();
            handler.postDelayed(this::maybeSendSttReply, 250);
            return;
        }
        sttReplySent = true;
        final String text = sttFinalText == null ? "" : sttFinalText;
        final String display = text.isEmpty() ? "No se reconoció voz." : text;
        final Prefs prefs = getDevicePrefs();
        final short endpoint = parseEndpoint(prefs, "zepp_os_flow_lab_endpoint", "4a");
        final boolean encrypted = prefs.getBoolean("zepp_os_flow_lab_encrypted", true);
        final long now = System.currentTimeMillis();
        sttResponseMs = now;
        final long first = sttFirstFrameMs > 0 ? sttFirstFrameMs : sttSessionStartMs;
        final String summary = "STT latency: audio=" + (sttPcmBytes / 32) + " ms"
                + ", first_frame=" + (sttFirstFrameMs == 0 ? -1 : sttFirstFrameMs - sttSessionStartMs) + " ms"
                + ", first_partial=" + (sttFirstPartialMs == 0 ? -1 : sttFirstPartialMs - first) + " ms"
                + ", final=" + (sttFinalMs == 0 ? -1 : sttFinalMs - first) + " ms"
                + ", flow_ready=" + (sttFlowReadyMs == 0 ? -1 : sttFlowReadyMs - first) + " ms"
                + ", response=" + (now - (sttFinalMs > 0 ? sttFinalMs : first)) + " ms";
        logFlow(summary);
        LOG.info(summary);
        logFlow("STT: sending transcript card: " + truncate(display));
        sendComplexReply(llmEnabled ? "Asistente" : "Transcripción", "", display, endpoint, encrypted);
        final String skillUri = pendingSkillUri;
        pendingSkillUri = null;
        if (skillUri != null) {
            logFlow("LLM executing skill: " + skillUri);
            handler.postDelayed(() -> sendFlowCommand(skillUri, endpoint, encrypted, null), 500);
        }
    }

    private String parseVoskText(final String json, final String key) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            return new JSONObject(json).optString(key, null);
        } catch (final JSONException e) {
            return null;
        }
    }

    private String truncate(final String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 120 ? text.substring(0, 120) + "..." : text;
    }

    private File unpackVoskModel(final String assetName, final String targetName) throws IOException {
        final File target = new File(getContext().getFilesDir(), targetName);
        File modelDir = findVoskModelDir(target);
        if (modelDir != null) {
            return modelDir;
        }
        deleteRecursive(target);
        if (!target.mkdirs() && !target.isDirectory()) {
            throw new IOException("Could not create " + target);
        }
        try (InputStream in = getContext().getAssets().open(assetName);
             ZipInputStream zis = new ZipInputStream(in)) {
            final byte[] buffer = new byte[8192];
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                final File out = new File(target, entry.getName());
                final String base = target.getCanonicalPath();
                final String canonical = out.getCanonicalPath();
                if (!canonical.equals(base) && !canonical.startsWith(base + File.separator)) {
                    throw new IOException("Bad zip entry " + entry.getName());
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    final File parent = out.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int read;
                        while ((read = zis.read(buffer)) > 0) {
                            fos.write(buffer, 0, read);
                        }
                    }
                }
            }
        }
        modelDir = findVoskModelDir(target);
        if (modelDir == null) {
            throw new IOException("Vosk model directory not found under " + target);
        }
        return modelDir;
    }

    private File findVoskModelDir(final File root) {
        if (root == null || !root.isDirectory()) {
            return null;
        }
        if (new File(root, "am/final.mdl").isFile()) {
            return root;
        }
        final File[] children = root.listFiles();
        if (children != null) {
            for (final File child : children) {
                if (child.isDirectory() && new File(child, "am/final.mdl").isFile()) {
                    return child;
                }
            }
        }
        return null;
    }

    private void deleteRecursive(final File file) {
        if (file == null || !file.exists()) {
            return;
        }
        final File[] children = file.listFiles();
        if (children != null) {
            for (final File child : children) {
                deleteRecursive(child);
            }
        }
        file.delete();
    }

    private void handleStart(final byte[] payload) {
        final byte var1 = payload[1];
        final byte var2 = payload[2];
        final byte var3 = payload[3];
        final byte var4 = payload[4];
        final String params = StringUtils.untilNullTerminator(payload, 5);

        LOG.info("Assistant starting: var1={}, var2={}, var3={}, var4={}, params={}", var1, var2, var3, var4, params);
        flowLabReplySent = false;
        voiceFrameLogged = false;
        recordingLimitMs = RECORDING_LIMIT_MS;
        final String limitValue = getDevicePrefs().getString("zepp_os_flow_lab_recording_limit_ms", "14000");
        try {
            recordingLimitMs = Long.parseLong(limitValue.trim());
        } catch (final NumberFormatException e) {
            LOG.warn("Invalid Flow lab recording limit '{}'", limitValue);
        }
        logFlow("watch opened Zepp Flow; waiting for ready event. params=" + params);
        logFlow("recording limit=" + recordingLimitMs + " ms (0 disables)");

        final Prefs vadPrefs = getDevicePrefs();
        vadThreshold = parseIntPref(vadPrefs, PREF_VAD_THRESHOLD, 250);
        vadSilenceMs = parseLongPref(vadPrefs, PREF_VAD_SILENCE_MS, 650);
        vadPreRollMs = parseLongPref(vadPrefs, PREF_VAD_PREROLL_MS, 300);
        vadPostRollMs = parseLongPref(vadPrefs, PREF_VAD_POSTROLL_MS, 200);
        vadNoVoiceMs = parseLongPref(vadPrefs, PREF_VAD_NO_VOICE_MS, 5000);
        startAckDelayMs = parseLongPref(vadPrefs, PREF_START_ACK_DELAY, 400);
        vadDebug = vadPrefs.getBoolean(PREF_VAD_DEBUG, false);
        audioFilterEnabled = vadPrefs.getBoolean(PREF_AUDIO_FILTER, true);
        audioHighpassHz = parseIntPref(vadPrefs, PREF_AUDIO_HIGHPASS, 85);
        audioLowpassHz = parseIntPref(vadPrefs, PREF_AUDIO_LOWPASS, 7600);
        audioNormalize = vadPrefs.getBoolean(PREF_AUDIO_NORMALIZE, true);
        audioPreemphasis = vadPrefs.getBoolean(PREF_AUDIO_PREEMPHASIS, false);
        audioTargetRmsDb = parseIntPref(vadPrefs, PREF_AUDIO_TARGET_RMS_DB, -20);
        audioLimiterDb = parseIntPref(vadPrefs, PREF_AUDIO_LIMITER_DB, -1);
        audioNoiseGate = vadPrefs.getBoolean(PREF_AUDIO_NOISE_GATE, false);
        audioNoiseGateDb = parseIntPref(vadPrefs, PREF_AUDIO_NOISE_GATE_DB, -45);
        sttMinSpeechMs = parseIntPref(vadPrefs, PREF_STT_MIN_SPEECH_MS, 400);
        sttConfidenceEnabled = vadPrefs.getBoolean(PREF_STT_CONFIDENCE, false);
        sttConfidenceAll = vadPrefs.getBoolean(PREF_STT_CONFIDENCE_ALL, true);
        sttConfidenceThreshold = parseFloatPref(vadPrefs, PREF_STT_CONFIDENCE_THRESHOLD, 0.85f);
        saveCaptureEnabled = vadPrefs.getBoolean(PREF_SAVE_CAPTURE, false);
        whisperBeamSize = parseIntPref(vadPrefs, PREF_WHISPER_BEAM, 5);
        whisperInitialPrompt = vadPrefs.getString(PREF_WHISPER_PROMPT, DEFAULT_WHISPER_PROMPT);
        whisperLanguage = vadPrefs.getString(PREF_WHISPER_LANGUAGE, "es");
        whisperMinMs = parseIntPref(vadPrefs, PREF_WHISPER_MIN_MS, 1500);
        llmEnabled = vadPrefs.getBoolean(PREF_LLM_ENABLED, false);
        llmProvider = vadPrefs.getString(PREF_LLM_PROVIDER, "opencode");
        llmEndpoint = vadPrefs.getString(PREF_LLM_ENDPOINT, LlmClient.DEFAULT_ENDPOINT);
        llmApiKey = vadPrefs.getString(PREF_LLM_API_KEY, "");
        llmModel = vadPrefs.getString(PREF_LLM_MODEL, LlmClient.DEFAULT_MODEL);
        llmMaxTokens = parseIntPref(vadPrefs, PREF_LLM_MAX_TOKENS, 1200);
        llmUseSkills = vadPrefs.getBoolean(PREF_LLM_SKILLS, true);
        llmSystemPrompt = vadPrefs.getString(PREF_LLM_SYSTEM_PROMPT, "");
        holdAfterSpeechMs = parseLongPref(vadPrefs, PREF_HOLD_AFTER_SPEECH_MS, 0);
        listeningBeep = vadPrefs.getBoolean(PREF_LISTENING_BEEP, false);
        pendingSkillUri = null;
        holdActive = false;
        sttPlaybackEnabled = vadPrefs.getBoolean(PREF_STT_PLAYBACK, false);
        playbackSource = vadPrefs.getString(PREF_PLAYBACK_SOURCE, "processed");
        vadVoiceStartBytes = -1;
        vadLastVoiceBytes = -1;
        logFlow("VAD config: threshold=" + vadThreshold
                + " silence=" + vadSilenceMs + " ms"
                + " preroll=" + vadPreRollMs + " ms"
                + " postroll=" + vadPostRollMs + " ms"
                + " no_voice=" + vadNoVoiceMs + " ms"
                + " filter=" + audioFilterEnabled
                + " highpass=" + audioHighpassHz + " Hz"
                + " lowpass=" + audioLowpassHz + " Hz"
                + " normalize=" + audioNormalize
                + " target_rms=" + audioTargetRmsDb + " dBFS"
                + " limiter=" + audioLimiterDb + " dBFS"
                + " noise_gate=" + audioNoiseGate
                + " gate_db=" + audioNoiseGateDb + " dBFS"
                + " min_speech=" + sttMinSpeechMs + " ms"
                + " confidence=" + sttConfidenceEnabled
                + " confidence_all=" + sttConfidenceAll
                + " confidence_threshold=" + sttConfidenceThreshold
                + " save_capture=" + saveCaptureEnabled
                + " whisper_beam=" + whisperBeamSize
                + " whisper_prompt_len=" + whisperInitialPrompt.length()
                + " whisper_min_ms=" + whisperMinMs
                + " whisper_language=" + whisperLanguage
                + " llm=" + llmEnabled
                + " llm_provider=" + llmProvider
                + " llm_model=" + llmModel
                + " llm_skills=" + llmUseSkills
                + " llm_system_prompt_len=" + (llmSystemPrompt == null ? 0 : llmSystemPrompt.length())
                + " hold_after_speech_ms=" + holdAfterSpeechMs
                + " listening_beep=" + listeningBeep
                + " preemphasis=" + audioPreemphasis
                + " debug=" + vadDebug
                + " playback=" + sttPlaybackEnabled
                + " playback_source=" + playbackSource
                + " ack_delay=" + startAckDelayMs + " ms");

        handler.removeCallbacks(flowLabTrigger);
        if (flowLabEnabled()) {
            final String delayValue = getDevicePrefs().getString("zepp_os_flow_lab_trigger_delay", "7000");
            try {
                final long delay = Long.parseLong(delayValue.trim());
                if (delay > 0) {
                    logFlow("automatic 0x06 trigger scheduled in " + delay + " ms");
                    handler.postDelayed(flowLabTrigger, delay);
                }
            } catch (final NumberFormatException e) {
                LOG.warn("Invalid Flow lab trigger delay '{}'", delayValue);
            }
        }

        final int sampleRate = 16000; // FIXME how to detect sample rate?

        vadVoiceDetected = false;
        vadStopSent = false;
        holdActive = false;
        handler.removeCallbacks(holdTimeout);
        vadLastVoiceMs = 0;
        vadSessionStartMs = System.currentTimeMillis();
        vadFrameCount = 0;
        vadBuffer.clear();
        try {
            vadDecoder = new OpusDecoder(sampleRate, 1);
        } catch (final OpusException e) {
            LOG.error("Failed to initialize VAD opus decoder", e);
            vadDecoder = null;
        }

        sttSessionActive = true;
        sttFinalized = false;
        sttReplySent = false;
        sttFlowReady = false;
        sttFinalText = null;
        sttPlainText = null;
        sttPartialText = null;
        sttSessionStartMs = System.currentTimeMillis();
        sttFirstFrameMs = 0;
        sttFirstPartialMs = 0;
        sttFinalMs = 0;
        sttFlowReadyMs = 0;
        sttResponseMs = 0;
        sttPcmBytes = 0;
        sttFrameCount = 0;
        startSttSession();

        recordingLimitScheduled = false;
        handler.removeCallbacks(recordingLimit);
        if (startVoiceService()) {
            // The external voice service gets the raw opus frames, no need to decode or play them
            handler.postDelayed(this::sendStartAck, startAckDelayMs);
            return;
        }

        try {
            opusDecoder = new OpusDecoder(sampleRate, 1);
        } catch (final OpusException e) {
            LOG.error("Failed to initialize opus decoder", e);
            write("send assistant start nack", new byte[]{CMD_START_ACK, ERROR_UNAUTHORIZED});
            return;
        }

        if (DUMP_RAW_VOICE) {
            // for decoding debug
            try {
                final File writableExportDirectory = getCoordinator().getWritableExportDirectory(getSupport().getDevice(), true);
                final File targetDir = new File(writableExportDirectory, "assistantRawVoice");
                targetDir.mkdirs();
                final String filename = DateTimeUtils.formatIso8601(new Date()) + ".opus";
                final File outputFile = new File(targetDir, filename);
                rawVoiceOutputStream = new FileOutputStream(outputFile);
                LOG.debug("Started assistant raw voice output to {}", outputFile);
            } catch (final Exception e) {
                LOG.error("Failed to open raw voice output stream", e);
            }
        }

        closePcmOutputStream();
        if (DUMP_DECODED_PCM) {
            try {
                final File captureFile = new File(getContext().getFilesDir(), "assistant-capture.pcm");
                pcmOutputStream = new FileOutputStream(captureFile, false);
                LOG.info("Capturing decoded assistant audio to {}", captureFile);
            } catch (final Exception e) {
                LOG.error("Failed to open assistant PCM capture", e);
            }
        }
        if (DUMP_RAW_PAYLOADS) {
            try {
                final File rawFile = new File(getContext().getFilesDir(), "assistant-voice-raw.bin");
                rawPayloadOutputStream = new FileOutputStream(rawFile, false);
                LOG.info("Capturing raw assistant payloads to {}", rawFile);
            } catch (final Exception e) {
                LOG.error("Failed to open raw assistant payload capture", e);
            }
        }
        if (DUMP_OPUS_FRAMES) {
            try {
                final File opusFile = new File(getContext().getFilesDir(), "assistant-opus-frames.bin");
                opusFrameOutputStream = new FileOutputStream(opusFile, false);
                LOG.info("Capturing assistant Opus frames to {}", opusFile);
            } catch (final Exception e) {
                LOG.error("Failed to open assistant Opus frame capture", e);
            }
        }
        try {
            final File indexFile = new File(getContext().getFilesDir(), "assistant-voice-raw.index.csv");
            rawIndexOutputStream = new FileOutputStream(indexFile, false);
            rawIndexOutputStream.write("record,elapsed_ms,payload_bytes,declared_bytes\n".getBytes(StandardCharsets.US_ASCII));
            rawIndexOutputStream.flush();
            rawRecordIndex = 0;
            rawCaptureStartMs = System.currentTimeMillis();
        } catch (final Exception e) {
            LOG.error("Failed to open raw assistant index", e);
        }

        if (CAPTURE_ONLY) {
            handler.postDelayed(this::sendStartAck, startAckDelayMs);
            return;
        }

        audioTrack = new AudioTrack(
                AudioManager.STREAM_MUSIC,
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                AudioTrack.getMinBufferSize(
                        16000,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                ),
                AudioTrack.MODE_STREAM
        );

        // Send the start ack with a slight delay, to give enough time for the connection to switch to fast mode
        // I can't seem to get the callback for onConnectionUpdated working, and if we reply too soon the watch
        // will just stay stuck "Connecting...". It seems like it takes ~350ms to switch to fast connection.
        handler.postDelayed(this::sendStartAck, startAckDelayMs);
    }

    private void handleEnd(final byte[] payload) {
        LOG.info("Assistant session ended");
        logFlow("watch ended the Zepp Flow session");
        voiceBuffer.position(0);
        closePcmOutputStream();

        if (opusDecoder != null) {
            opusDecoder = null;
        }
        vadDecoder = null;
        vadBuffer.clear();
        sttSessionActive = false;
        sttFlowReady = false;
        if (audioTrack != null) {
            audioTrack.release();
            audioTrack = null;
        }

        if (DUMP_RAW_VOICE && rawVoiceOutputStream != null) {
            try {
                rawVoiceOutputStream.close();
            } catch (final IOException e) {
                LOG.error("Failed to close raw opus output stream");
            }
        }

        handler.removeCallbacks(recordingLimit);
        handler.removeCallbacks(flowLabTrigger);
        if (isVoiceServiceActive()) {
            voiceServiceBridge.end();
        }
    }

    private void processVad(final byte[] payload) {
        if (vadDecoder == null || payload.length <= 5) {
            return;
        }
        final long now = System.currentTimeMillis();
        if (vadSessionStartMs == 0) {
            vadSessionStartMs = now;
        }
        vadBuffer.put(payload, 5, payload.length - 5);
        vadBuffer.flip();
        while (vadBuffer.remaining() >= 8) {
            final int frameSize = vadBuffer.getInt();
            if (frameSize <= 0 || frameSize > MAX_FRAME_SIZE) {
                vadBuffer.clear();
                break;
            }
            if (vadBuffer.remaining() < 4 + frameSize) {
                vadBuffer.position(vadBuffer.position() - 4);
                break;
            }
            vadBuffer.getInt(); // 4-byte frame metadata
            final byte[] frame = new byte[frameSize];
            vadBuffer.get(frame);
            try {
                final int decodedSamples = vadDecoder.decode(frame, 0, frame.length, vadPcm, 0, MAX_FRAME_SIZE, false);
                if (decodedSamples <= 0) {
                    continue;
                }
                feedStt(vadPcm, decodedSamples * 2, now);
                double sum = 0;
                for (int i = 0; i < decodedSamples * 2; i += 2) {
                    final short sample = (short) ((vadPcm[i] & 0xff) | ((vadPcm[i + 1] & 0xff) << 8));
                    sum += (double) sample * sample;
                }
                final int rms = (int) Math.sqrt(sum / decodedSamples);
                vadFrameCount++;
                if (vadDebug || vadFrameCount <= 5) {
                    logFlow("VAD frame " + vadFrameCount + " rms=" + rms);
                }
                final boolean voice = rms >= vadThreshold;
                if (voice) {
                    if (!vadVoiceDetected) {
                        vadVoiceStartBytes = Math.max(0, sttPcmBytes - decodedSamples * 2);
                        logFlow("VAD: voice detected (rms=" + rms + ", pre_roll_from_byte="
                                + vadVoiceStartBytes + ")");
                    }
                    vadVoiceDetected = true;
                    vadLastVoiceMs = now;
                    vadLastVoiceBytes = sttPcmBytes;
                } else if (vadVoiceDetected && !vadStopSent && now - vadLastVoiceMs >= vadSilenceMs) {
                    vadStopSent = true;
                    if (holdAfterSpeechMs > 0) {
                        holdActive = true;
                        logFlow("VAD: silence " + (now - vadLastVoiceMs) + " ms; holding listening for "
                                + holdAfterSpeechMs + " ms");
                        beep();
                        handler.postDelayed(() -> {
                            if (!sttFinalized) {
                                finalizeStt();
                            }
                        }, 250);
                        handler.postDelayed(holdTimeout, holdAfterSpeechMs);
                    } else {
                        logFlow("VAD: silence " + (now - vadLastVoiceMs) + " ms (rms=" + rms
                                + ", silence_limit=" + vadSilenceMs + "); sending 0x06");
                        sendCmdTriggered();
                    }
                }
            } catch (final Exception e) {
                LOG.error("VAD opus decode failed", e);
            }
        }
        vadBuffer.compact();

        if (!vadVoiceDetected && !vadStopSent && now - vadSessionStartMs >= vadNoVoiceMs) {
            vadStopSent = true;
            logFlow("VAD: no voice after " + vadNoVoiceMs + " ms; sending 0x06");
            sendCmdTriggered();
        }
    }

    public void handleVoiceData(final byte[] payload) {
        LOG.info("Got {} bytes of voice data ({})", payload.length, BLETypeConversions.toUint32(payload, 1));
        if (!voiceFrameLogged) {
            voiceFrameLogged = true;
            logFlow("VAD/voice: first 0x05 audio frame, " + payload.length + " bytes");
        }
        processVad(payload);

        if (DUMP_RAW_PAYLOADS && rawPayloadOutputStream != null) {
            try {
                rawPayloadOutputStream.write(payload);
                rawPayloadOutputStream.flush();
            } catch (final IOException e) {
                LOG.error("Failed to dump raw assistant payload", e);
            }
        }
        if (rawIndexOutputStream != null) {
            try {
                final long elapsed = System.currentTimeMillis() - rawCaptureStartMs;
                final long declared = BLETypeConversions.toUint32(payload, 1);
                final String line = rawRecordIndex + "," + elapsed + "," + payload.length + "," + declared + "\n";
                rawIndexOutputStream.write(line.getBytes(StandardCharsets.US_ASCII));
                rawIndexOutputStream.flush();
                rawRecordIndex++;
            } catch (final IOException e) {
                LOG.error("Failed to write raw assistant index", e);
            }
        }

        if (DUMP_RAW_VOICE && rawVoiceOutputStream != null) {
            try {
                rawVoiceOutputStream.write(payload, 5, payload.length - 5);
                rawVoiceOutputStream.flush();
            } catch (final IOException e) {
                LOG.error("Failed to dump raw opus payload", e);
            }
        }

        if (CAPTURE_ONLY) {
            return;
        }

        this.voiceBuffer.put(payload, 5, payload.length - 5);
        this.voiceBuffer.flip();

        while (voiceBuffer.remaining() > 0) {
            voiceBuffer.mark();

            final int frameSizeBytes = mVersion >= 5 ? 4 : 1;

            if (voiceBuffer.remaining() < frameSizeBytes) {
                voiceBuffer.reset();
                break;
            }

            final int frameSize;
            switch (frameSizeBytes) {
                case 1:
                    frameSize = voiceBuffer.get() & 0xff;
                    break;
                case 4:
                    frameSize = voiceBuffer.getInt();
                    if (voiceBuffer.remaining() < 4) {
                        voiceBuffer.reset();
                        break;
                    }
                    voiceBuffer.getInt(); // 4-byte metadata before the frame
                    break;
                default:
                    throw new IllegalArgumentException("Unknown frame size " + frameSizeBytes);
            }

            if (voiceBuffer.remaining() < frameSize) {
                voiceBuffer.reset(); // Not enough data for full frame
                break;
            }

            if (frameSize == 0) {
                continue;
            }

            final byte[] frame = new byte[frameSize];
            voiceBuffer.get(frame);

            if (DUMP_OPUS_FRAMES && opusFrameOutputStream != null) {
                try {
                    opusFrameOutputStream.write((frameSize >>> 24) & 0xff);
                    opusFrameOutputStream.write((frameSize >>> 16) & 0xff);
                    opusFrameOutputStream.write((frameSize >>> 8) & 0xff);
                    opusFrameOutputStream.write(frameSize & 0xff);
                    opusFrameOutputStream.write(frame);
                    opusFrameOutputStream.flush();
                } catch (final IOException e) {
                    LOG.error("Failed to dump Opus frame", e);
                }
            }

            LOG.trace("Voice Data Frame: {}", GB.lazyHexdump(frame));

            if (isVoiceServiceActive()) {
                if (recordingLimitMs > 0 && !recordingLimitScheduled) {
                    recordingLimitScheduled = true;
                    handler.postDelayed(recordingLimit, recordingLimitMs);
                }
                voiceServiceBridge.sendVoiceFrame(frame);
                continue;
            }

            if (opusDecoder != null) {
                try {
                    final byte[] pcm = new byte[MAX_FRAME_SIZE * CHANNELS * 2];
                    final int decodedSamples = opusDecoder.decode(frame, 0, frame.length, pcm, 0, MAX_FRAME_SIZE, false);
                    LOG.debug("Opus decode: {}", decodedSamples);
                    if (decodedSamples > 0 && pcmOutputStream != null) {
                        try {
                            pcmOutputStream.write(pcm, 0, decodedSamples * 2 /* 16 bit */);
                            pcmOutputStream.flush();
                        } catch (final IOException e) {
                            LOG.error("Failed to write PCM capture", e);
                        }
                    }
                    if (audioTrack != null) {
                        audioTrack.write(pcm, 0, decodedSamples * 2 /* 16 bit */);
                    }
                } catch (final Exception e) {
                    LOG.error("Failed to decode opus frame", e);
                }
            }
        }

        voiceBuffer.compact();
    }

    private void handleLanguagesResponse(final byte[] payload) {
        if (payload[1] != 1) {
            LOG.warn("Assistant language response status = {}", payload[1]);
            return;
        }

        int pos = 2;
        final String currentLanguage = StringUtils.untilNullTerminator(payload, pos);
        pos = pos + currentLanguage.length() + 1;

        final int numLanguages = payload[pos++] & 0xFF;
        final List<String> allLanguages = new ArrayList<>();

        for (int i = 0; i < numLanguages; i++) {
            final String language = StringUtils.untilNullTerminator(payload, pos);
            allLanguages.add(language);
            pos = pos + language.length() + 1;
        }

        LOG.info("Got assistant language = {}, supported languages = {}", currentLanguage, allLanguages);

        final GBDeviceEventUpdatePreferences evt = new GBDeviceEventUpdatePreferences()
                .withPreference(PREF_VOICE_SERVICE_LANGUAGE, currentLanguage.replace("-", "_"))
                .withPreference(DeviceSettingsUtils.getPrefPossibleValuesKey(PREF_VOICE_SERVICE_LANGUAGE), TextUtils.join(",", allLanguages).replace("-", "_"));
        getSupport().evaluateGBDeviceEvent(evt);
    }

    /**
     * Starts forwarding the voice session to the external voice service, if one is configured.
     *
     * @return true if voice will be handled by the external voice service
     */
    private boolean startVoiceService() {
        final Prefs devicePrefs = getDevicePrefs();
        final String servicePackage = devicePrefs.getString(PREF_VOICE_SERVICE_PACKAGE, "");
        final String serviceClass = devicePrefs.getString(PREF_VOICE_SERVICE_CLASS, "");
        if (!ZeppOsVoiceServiceBridge.isConfigured(servicePackage, serviceClass)) {
            return false;
        }
        if (voiceServiceBridge == null) {
            voiceServiceBridge = new ZeppOsVoiceServiceBridge(getContext(), this);
        }
        if (!voiceServiceBridge.start(servicePackage, serviceClass)) {
            GB.toast(getContext().getString(R.string.voice_service_not_found), Toast.LENGTH_LONG, GB.ERROR);
            return false;
        }
        return true;
    }

    private boolean isVoiceServiceActive() {
        return voiceServiceBridge != null && voiceServiceBridge.isActive();
    }

    private void stopVoiceService() {
        if (voiceServiceBridge != null) {
            voiceServiceBridge.stop();
        }
    }

    @Override
    public void onVoiceServiceReply(final String title, final String subtitle, final String text) {
        if (StringUtils.isNullOrEmpty(title) && StringUtils.isNullOrEmpty(subtitle)) {
            sendReply(text);
        } else {
            sendReply(title, subtitle, text);
        }
    }

    @Override
    public void onVoiceServiceError(final String message) {
        sendReply(message);
    }

    public static boolean isSupported(final Prefs devicePrefs) {
        final int version = devicePrefs.getInt(PREF_VERSION, 0);
        return version >= 3 && version <= 5;
    }
}
