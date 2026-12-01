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

import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;

/**
 * [OSSERVAZIONE] Ponte dai metadata GB esistenti al canale MEDIA_STATE dedicato.
 * [OSSERVAZIONE] Nessun intent, nessun servizio, nessuna connessione automatica: il link
 * viene ricevuto gia' costruito e viene usato solo se attivo.
 */
public final class M99ExtensionsMusicInfoBridge {
    /** [OSSERVAZIONE] Stato dedicato: 0=PLAYING, 1=PAUSED, 2=STOPPED, 3=UNKNOWN. */
    private static final byte STATE_PLAYING = 0;
    private static final byte STATE_PAUSED = 1;
    private static final byte STATE_STOPPED = 2;
    private static final byte STATE_UNKNOWN = 3;

    /** [OSSERVAZIONE] Ultimo MusicStateSpec valido ricevuto, condiviso tra gli hook additivi. */
    private static volatile MusicStateSpec lastValidState;

    /** [OSSERVAZIONE] Costruttore stateless: la cache e' di classe. */
    public M99ExtensionsMusicInfoBridge() {
    }

    /** [OSSERVAZIONE] Azzera la cache di stato; usato solo dai test. */
    static void clearCachedState() {
        lastValidState = null;
    }

    /** [OSSERVAZIONE] Codifica stato dedicato + titolo/artista length-prefixed. */
    public static byte[] encodeMusicState(final byte playbackState,
                                          final String title, final String artist) {
        return M99ExtensionsPayloads.encodeMediaState(playbackState, title, artist);
    }

    /**
     * [OSSERVAZIONE] Se state e' null usa l'ultimo stato valido cached.
     * [INFERENZA] La cache viene aggiornata anche se il link non e' ancora attivo.
     * [OSSERVAZIONE] No-op se non esiste uno stato utilizzabile o se il link e' nullo/non connesso.
     */
    public void publish(final MusicSpec spec, final MusicStateSpec state,
                        final M99ExtensionsGattClient link) {
        if (state != null) {
            lastValidState = state;
        }
        final MusicStateSpec effectiveState = state != null ? state : lastValidState;
        if (effectiveState == null || link == null || !link.isConnected()) {
            return;
        }
        final String title = spec == null ? null : spec.getTrack();
        final String artist = spec == null ? null : spec.getArtist();
        link.sendMediaState(encodeMusicState(mapState(effectiveState.getState()), title, artist));
    }

    /** [OSSERVAZIONE] GB STATE_UNKNOWN e' -1; qualsiasi valore non noto diventa 3. */
    private static byte mapState(final byte gbState) {
        final int value = gbState & 0xff;
        if (value == MusicStateSpec.STATE_PLAYING) {
            return STATE_PLAYING;
        }
        if (value == MusicStateSpec.STATE_PAUSED) {
            return STATE_PAUSED;
        }
        if (value == MusicStateSpec.STATE_STOPPED) {
            return STATE_STOPPED;
        }
        return STATE_UNKNOWN;
    }
}
