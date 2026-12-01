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

import java.util.UUID;

/**
 * [OSSERVAZIONE] Adapter dal wiring al trasporto BLE reale: crea il trasporto senza aprire il
 * link; ogni operazione viene delegata alla coda BLE esistente tramite {@link TransactionSource}.
 */
public final class M99ExtensionsProductionTransportFactory
        implements M99ExtensionsWiringManager.TransportFactory {
    /** [OSSERVAZIONE] Nome del task usato per accodare le scritture dedicate. */
    public static final String TASK_NAME = "m99-ext-media";

    /** [OSSERVAZIONE] Fonte delegata: coda BLE, stato del link e MTU ATT per indirizzo. */
    public interface TransactionSource {
        void queueWrite(String deviceAddress, String taskName, UUID characteristic, byte[] packet);

        boolean isLinkActive(String deviceAddress);

        int attMtu(String deviceAddress);
    }

    private final TransactionSource source;

    public M99ExtensionsProductionTransportFactory(final TransactionSource source) {
        this.source = source;
    }

    /** [OSSERVAZIONE] Nessuna apertura del link: avviene solo da Transport.open(). */
    @Override
    public M99ExtensionsGattClient.Transport create(final String address) {
        return new M99ExtensionsGattClient.Transport() {
            @Override
            public boolean open() {
                return source.isLinkActive(address);
            }

            @Override
            public void close() {
                // [OSSERVAZIONE] La chiusura del link resta di competenza del chiamante.
            }

            @Override
            public int mtu() {
                return source.attMtu(address);
            }

            @Override
            public void write(final UUID characteristic, final byte[] packet) {
                source.queueWrite(address, TASK_NAME, characteristic, packet);
            }
        };
    }
}
