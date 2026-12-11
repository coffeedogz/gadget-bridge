/* Copyright (C) 2026 Fabian Pegel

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

import android.os.Handler;
import android.os.Looper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Setting;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Tone;

/** Model-specific tone transfer. All state and callbacks are confined to the main looper. */
class HuaweiFreebuds7ToneTransfer {
    private static final Logger LOG = LoggerFactory.getLogger(HuaweiFreebuds7ToneTransfer.class);

    private enum Stage { CASE, STATE, NEGOTIATE, PARAMETERS, DATA, APPLY, CONFIRM, FINISHED }

    private final HuaweiFreebuds7Support support;
    private final HuaweiPacket.ParamsProvider params;
    private final Freebuds7Tone tone;
    private final Consumer<Boolean> completion;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> finish(false);
    private Stage stage;
    private byte[] original;
    private byte[] selected;
    private byte[] file;
    private int unitSize;
    private int interval;
    private boolean accepted;
    private boolean copiedToCase;

    HuaweiFreebuds7ToneTransfer(final HuaweiFreebuds7Support support, final Freebuds7Tone tone,
                               final Consumer<Boolean> completion) {
        this.support = support;
        this.params = support.getSupportProvider().getParamsProvider();
        this.tone = tone;
        this.completion = completion;
    }

    void start() {
        stage = tone == null ? Stage.STATE : Stage.CASE;
        handler.postDelayed(() -> finish(false), 120000);
        touchTimeout();
        send(tone == null ? Freebuds7Setting.CASE_OPEN_SOUND.query(params)
                : Freebuds7Setting.packet(params, 0x2b, 0x25, new HuaweiTLV().put(3)));
    }

    void receive(final HuaweiPacket packet) {
        if (stage == Stage.FINISHED) {
            return;
        }
        final HuaweiTLV tlv = packet.getTlv();
        try {
            if (packet.serviceId == 0x2b && packet.commandId == 0x25 && stage == Stage.CASE) {
                if (!tlv.contains(3) || !tlv.contains(4) || tlv.getByte(3) != 1 || tlv.getByte(4) != 1) {
                    throw new IOException("Both earbuds must be in the charging case");
                }
                stage = Stage.STATE;
                send(Freebuds7Setting.CASE_OPEN_SOUND.query(params));
            } else if (Freebuds7Setting.CASE_OPEN_SOUND.matchesResponse(packet)) {
                final byte[] state = Freebuds7Tone.readState(packet);
                if (state == null) {
                    return;
                }
                if (stage == Stage.STATE) {
                    original = state;
                    if (tone == null) {
                        apply();
                    } else {
                        stage = Stage.NEGOTIATE;
                        send(ota(1, new HuaweiTLV().put(1, (byte) 1).put(2, (short) 0)
                                .put(3, (byte) 0).put(6, (byte) 4).put(9, tone.getTransferSize()).put(10, (byte) 0)));
                    }
                } else if (stage == Stage.CONFIRM) {
                    finish(Arrays.equals(selected, state));
                } else {
                    return;
                }
            } else if (packet.serviceId == 9 && tone != null) {
                final int command = packet.commandId & 0xff;
                if (command == 7) {
                    throw new IOException("Tone transfer rejected: " + tlv.getAsLong(0x7f));
                } else if (command == 1 && stage == Stage.NEGOTIATE) {
                    // Negotiation explicitly selects file type 4; this is never a firmware upload.
                    if (tlv.getAsLong(0x7f) != 100000 || tlv.getByte(6) != 4) {
                        throw new IOException("Tone transfer negotiation failed");
                    }
                    file = tone.encode(tlv.getBytes(11));
                    stage = Stage.PARAMETERS;
                    send(ota(2, new HuaweiTLV()));
                } else if (command == 10 && stage == Stage.PARAMETERS) {
                    send(ota(2, new HuaweiTLV().put(7, (byte) 1)));
                } else if (command == 2 && stage == Stage.PARAMETERS) {
                    unitSize = tlv.getAsInteger(3) - 9;
                    interval = tlv.contains(4) ? tlv.getAsInteger(4) : 10;
                    if (unitSize < 32 || unitSize > 4096 || interval < 0 || interval > 1000
                            || (tlv.contains(5) && tlv.getAsInteger(5) != 0)) {
                        throw new IOException("Unsupported tone transfer parameters");
                    }
                    stage = Stage.DATA;
                    send(ota(9, new HuaweiTLV().put(1, (byte) 1)));
                } else if (command == 3 && stage == Stage.DATA) {
                    sendChunk(tlv);
                } else if (command == 6 && stage == Stage.DATA) {
                    if (tlv.getByte(1) != 1 || tlv.getByte(3) != 2) {
                        throw new IOException("Tone file was not accepted");
                    }
                    accepted = true;
                    finishCopyIfReady();
                } else if (command == 5 && stage == Stage.DATA) {
                    final long total = tlv.getAsLong(1);
                    final long received = tlv.getAsLong(2);
                    if (total != file.length * 2L || received < 0 || received > total || tlv.getByte(4) != 2) {
                        throw new IOException("Invalid tone copy progress");
                    }
                    support.getSupportProvider().onUploadProgress(R.string.huawei_freebuds7_tone_transferring,
                            (int) (received * 100 / total), true);
                    copiedToCase = received == total;
                    finishCopyIfReady();
                } else {
                    return;
                }
            } else {
                return;
            }
            if (stage != Stage.FINISHED) {
                touchTimeout();
            }
        } catch (final HuaweiPacket.ParseException | IOException | IllegalArgumentException e) {
            LOG.warn("Opening-melody transfer failed", e);
            finish(false);
        }
    }

    private void sendChunk(final HuaweiTLV tlv) throws HuaweiPacket.ParseException, IOException {
        final long offset = tlv.getAsLong(1);
        final long length = tlv.getAsLong(2);
        if (tlv.getByte(5) != 2 || offset < 0 || offset >= file.length || length <= 0 || length > 65536) {
            throw new IOException("Invalid tone data request");
        }
        final int count = (int) ((Math.min(length, file.length - offset) + unitSize - 1) / unitSize);
        if (count > 256) {
            throw new IOException("Too many tone packets requested");
        }
        final byte[] bitmap = tlv.contains(3) ? tlv.getBytes(3) : new byte[0];
        int delay = 0;
        for (int index = 0; index < count; index++) {
            if (index / 8 < bitmap.length && ((bitmap[index / 8] >> (index % 8)) & 1) != 0) {
                continue;
            }
            final HuaweiPacket packet = Freebuds7Tone.dataPacket(params, file, (int) offset, index, unitSize, (int) length);
            handler.postDelayed(() -> {
                if (stage == Stage.DATA) {
                    send(packet);
                }
            }, delay);
            delay += interval;
        }
    }

    private void finishCopyIfReady() {
        if (accepted && copiedToCase) {
            stage = Stage.APPLY;
            handler.postDelayed(this::apply, 2000);
        }
    }

    private void apply() {
        if (stage == Stage.FINISHED) {
            return;
        }
        selected = Freebuds7Tone.select(original, tone == null);
        stage = Stage.CONFIRM;
        send(Freebuds7Setting.packet(params, 0x2b, 0xb4, new HuaweiTLV().put(1, (byte) 16).put(2, selected)));
        handler.postDelayed(() -> send(Freebuds7Setting.CASE_OPEN_SOUND.query(params)), 250);
    }

    private HuaweiPacket ota(final int command, final HuaweiTLV tlv) {
        return Freebuds7Setting.packet(params, 9, command, tlv);
    }

    private void send(final HuaweiPacket packet) {
        if (stage == Stage.FINISHED) {
            return;
        }
        try {
            support.send(packet);
        } catch (final IOException e) {
            LOG.warn("Failed to send opening-melody packet", e);
            finish(false);
        }
    }

    private void touchTimeout() {
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, 30000);
    }

    void finish(final boolean success) {
        if (stage == Stage.FINISHED) {
            return;
        }
        stage = Stage.FINISHED;
        handler.removeCallbacksAndMessages(null);
        file = null;
        completion.accept(success);
    }
}
