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

import java.util.logging.Level;
import java.util.logging.Logger;

import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;

/**
 * [OSSERVAZIONE] Wiring esplicito del canale GATT dedicato: il client viene creato e connesso
 * solo quando arriva uno stato musicale per un H20 connesso. Nessuna connessione a boot.
 */
public final class M99ExtensionsWiringManager {
    /** [OSSERVAZIONE] @return l'indirizzo del primo H20 connesso, null se nessuno e' connesso. */
    public interface H20Presence {
        String connectedH20Address();
    }

    /** [OSSERVAZIONE] Crea il trasporto senza aprire il link. */
    public interface TransportFactory {
        M99ExtensionsGattClient.Transport create(String deviceAddress);
    }

    private final H20Presence presence;
    private final TransportFactory factory;
    private M99ExtensionsGattClient client;

    public M99ExtensionsWiringManager(final H20Presence presence, final TransportFactory factory) {
        this.presence = presence;
        this.factory = factory;
    }

    /**
     * [OSSERVAZIONE] Unico punto in cui il client viene creato/connesso e lo stato pubblicato.
     * [OSSERVAZIONE] Ogni errore di wiring viene loggato e non propagato al chiamante.
     */
    public void onMusicState(final MusicSpec spec, final MusicStateSpec state) {
        try {
            final String address = presence.connectedH20Address();
            if (address == null) {
                return;
            }
            if (client == null || !client.isConnected()) {
                final M99ExtensionsGattClient.Transport transport = factory.create(address);
                if (transport == null) {
                    return;
                }
                client = new M99ExtensionsGattClient(transport);
                client.connect();
                if (!client.isConnected()) {
                    client = null;
                }
            }
            new M99ExtensionsMusicInfoBridge().publish(spec, state, client);
        } catch (final RuntimeException e) {
            Logger.getLogger(M99ExtensionsWiringManager.class.getName())
                    .log(Level.WARNING, "Failed to wire M99 extensions music state", e);
        }
    }

    /** [OSSERVAZIONE] Usato solo dai test per il cleanup. */
    M99ExtensionsGattClient clientForTest() {
        return client;
    }
}
