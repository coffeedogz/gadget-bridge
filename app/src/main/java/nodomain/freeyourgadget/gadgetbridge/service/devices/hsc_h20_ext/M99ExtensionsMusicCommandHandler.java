/*  Copyright (C) 2026 Freeyourgadget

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import android.content.Context;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

/** [OSSERVAZIONE] Ordinale non valido => nessun evento e nessuna eccezione. */
public final class M99ExtensionsMusicCommandHandler {
    public interface EventSink {
        void onEvent(GBDeviceEventMusicControl.Event event);
    }

    private final EventSink sink;

    public M99ExtensionsMusicCommandHandler(final EventSink sink) {
        this.sink = sink;
    }

    public void onCommand(final byte[] payload) {
        final GBDeviceEventMusicControl.Event event = M99ExtensionsPayloads.decodeMediaCommand(payload);
        if (event != null && sink != null) {
            sink.onEvent(event);
        }
    }

    /**
     * [OSSERVAZIONE] Sink di produzione: intent locale GB via GBDeviceEventMusicControl.evaluate();
     * nessun intent custom e nessuna modifica a GBMusicControlReceiver.java.
     */
    public static EventSink forDevice(final Context context, final GBDevice device) {
        return event -> new GBDeviceEventMusicControl(event).evaluate(context, device);
    }
}
