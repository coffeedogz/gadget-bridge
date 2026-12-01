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

import java.util.List;

/**
 * [OSSERVAZIONE] Rilevamento del primo H20 connesso a partire da uno snapshot fornito dal chiamante.
 * [OSSERVAZIONE] Classe pura: nessun accesso a GBApplication, Android o DeviceManager.
 */
public final class M99ExtensionsProductionH20Presence implements M99ExtensionsWiringManager.H20Presence {
    /** [OSSERVAZIONE] Fonte dei dati di connessione, fornita dall'integrazione Android. */
    public interface DeviceSnapshot {
        List<String> connectedAddresses();

        boolean isH20(String address);
    }

    private final DeviceSnapshot snapshot;

    public M99ExtensionsProductionH20Presence(final DeviceSnapshot snapshot) {
        this.snapshot = snapshot;
    }

    /** [OSSERVAZIONE] Ritorna il primo indirizzo connesso che e' un H20, null se nessuno. */
    @Override
    public String connectedH20Address() {
        for (final String address : snapshot.connectedAddresses()) {
            if (snapshot.isH20(address)) {
                return address;
            }
        }
        return null;
    }
}
