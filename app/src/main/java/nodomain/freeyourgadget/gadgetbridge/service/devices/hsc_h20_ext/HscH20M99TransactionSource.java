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

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;

/**
 * [OSSERVAZIONE] Sorgente device-specific per M99: risolve il supporto BTLE H20 tramite le API
 * generiche di DCS e usa la coda BLE esistente. Nessuna dipendenza dai metodi M99-specifici di DCS.
 */
public final class HscH20M99TransactionSource
        implements M99ExtensionsProductionTransportFactory.TransactionSource {

    /** [OSSERVAZIONE] Operazioni minime sul device BTLE, testabili senza Android. */
    interface BleDeviceOps {
        void queueWrite(String taskName, UUID characteristic, byte[] packet);

        boolean isLinkActive();

        int attMtu();
    }

    /** [OSSERVAZIONE] Risoluzione del device per indirizzo; fallback sicuro se assente. */
    interface DeviceLookup {
        BleDeviceOps find(String address);
    }

    private final DeviceLookup lookup;

    public HscH20M99TransactionSource() {
        this(HscH20M99TransactionSource::lookupFromDcs);
    }

    HscH20M99TransactionSource(final DeviceLookup lookup) {
        this.lookup = lookup;
    }

    @Override
    public void queueWrite(final String deviceAddress, final String taskName,
                           final UUID characteristic, final byte[] packet) {
        final BleDeviceOps ops = findOps(deviceAddress);
        if (ops == null) {
            return;
        }
        ops.queueWrite(taskName, characteristic, packet);
    }

    @Override
    public boolean isLinkActive(final String deviceAddress) {
        final BleDeviceOps ops = findOps(deviceAddress);
        return ops != null && ops.isLinkActive();
    }

    @Override
    public int attMtu(final String deviceAddress) {
        final BleDeviceOps ops = findOps(deviceAddress);
        if (ops == null) {
            return M99ExtensionsConstants.DEFAULT_ATT_MTU;
        }
        return ops.attMtu();
    }

    private BleDeviceOps findOps(final String deviceAddress) {
        if (lookup == null || deviceAddress == null) {
            return null;
        }
        try {
            return lookup.find(deviceAddress);
        } catch (final Exception ignored) {
            return null;
        }
    }

    static BleDeviceOps lookupFromDcs(final String address) {
        final DeviceCommunicationService service = DeviceCommunicationService.getInstance();
        if (service == null) {
            return null;
        }
        try {
            final GBDevice device = service.getDeviceByAddress(address);
            final DeviceCommunicationService.DeviceStruct struct = service.getDeviceStruct(device);
            final DeviceSupport support = struct.getDeviceSupport();
            if (support instanceof AbstractBTLESingleDeviceSupport btleSupport) {
                return new RealBleDeviceOps(btleSupport);
            }
        } catch (final Exception ignored) {
            // [OSSERVAZIONE] Fallback sicuro: nessuna scrittura su device non disponibile.
        }
        return null;
    }

    private static final class RealBleDeviceOps implements BleDeviceOps {
        private final AbstractBTLESingleDeviceSupport support;

        RealBleDeviceOps(final AbstractBTLESingleDeviceSupport support) {
            this.support = support;
        }

        @Override
        public void queueWrite(final String taskName, final UUID characteristic, final byte[] packet) {
            final TransactionBuilder builder = support.createTransactionBuilder(taskName);
            if (builder == null) {
                return;
            }
            builder.write(characteristic, packet).queue();
        }

        @Override
        public boolean isLinkActive() {
            final GBDevice device = support.getDevice();
            return device != null && device.isInitialized();
        }

        @Override
        public int attMtu() {
            final int mtu = support.getMTU(0);
            if (mtu >= M99ExtensionsConstants.DEFAULT_ATT_MTU) {
                return mtu;
            }
            return M99ExtensionsConstants.DEFAULT_ATT_MTU;
        }
    }
}
