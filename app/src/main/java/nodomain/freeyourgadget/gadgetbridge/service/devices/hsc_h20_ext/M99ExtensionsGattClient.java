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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;

/**
 * [OSSERVAZIONE] Secondo link GATT BLE parallelo al link Hisport. Non apre connessioni in
 * automatico: il trasporto viene iniettato e {@link #connect()} e' esplicito.
 * [OSSERVAZIONE] HELLO invia la MTU ATT richiesta (512); la useful negoziata e' 20..509.
 * [INFERENZA] HELLO/ACK/RESET su CTRL, senza connessioni automatiche.
 */
public final class M99ExtensionsGattClient {
    /**
     * [OSSERVAZIONE] Adapter minimale: nessun collegamento viene aperto qui. L'implementazione
     * reale deve usare le API BLE gia' presenti in GB (TransactionBuilder/GattCallback).
     */
    public interface Transport {
        /** [OSSERVAZIONE] Apre il link solo se richiesto esplicitamente. */
        boolean open();

        /** [OSSERVAZIONE] Chiude il link; nessuna risorsa viene toccata dai test. */
        void close();

        /** [OSSERVAZIONE] @return la MTU ATT disponibile (default 23 se non negoziata). */
        int mtu();

        /** [OSSERVAZIONE] Scrive un frame sulla characteristic indicata. */
        void write(UUID characteristic, byte[] packet);
    }

    private static volatile M99ExtensionsGattClient activeInstance;

    private final Transport transport;
    private final M99ExtensionsReassembler reassembler =
            new M99ExtensionsReassembler(M99ExtensionsConstants.REASSEMBLY_TIMEOUT_MS);
    private final AtomicInteger seq = new AtomicInteger();

    private volatile boolean connected;
    /** [OSSERVAZIONE] Dimensione utile di scrittura ATT negoziata (20..509). */
    private volatile int negotiatedUseful;
    private volatile M99ExtensionsMusicCommandHandler commandHandler;

    /** [OSSERVAZIONE] Iniezione del trasporto: nessuna connessione viene aperta qui. */
    public M99ExtensionsGattClient(final Transport transport) {
        this.transport = transport;
        this.negotiatedUseful = M99ExtensionsConstants.usefulFrom(
                transport == null ? M99ExtensionsConstants.DEFAULT_ATT_MTU : transport.mtu());
    }

    /** [OSSERVAZIONE] Usato solo dall'hook additivo in NotificationListener. */
    public static M99ExtensionsGattClient getActiveInstance() {
        return activeInstance;
    }

    /** [OSSERVAZIONE] Nessuna connessione automatica: viene stabilita solo da connect(). */
    public void connect() {
        if (transport == null || !transport.open()) {
            connected = false;
            return;
        }
        final int offered = transport.mtu();
        negotiatedUseful = M99ExtensionsConstants.usefulFrom(offered);
        connected = true;
        activeInstance = this;
        // [OSSERVAZIONE] HELLO porta la MTU ATT richiesta, non la useful negoziata.
        writeCtrl(M99ExtensionsHandshake.hello(M99ExtensionsConstants.MTU_MAX));
    }

    /** [OSSERVAZIONE] Chiusura esplicita: RESET, cleanup dello statico e del riassembler. */
    public void disconnect() {
        if (!connected) {
            return;
        }
        writeCtrl(M99ExtensionsHandshake.reset(negotiatedUseful));
        connected = false;
        if (activeInstance == this) {
            activeInstance = null;
        }
        if (transport != null) {
            transport.close();
        }
        reassembler.reset();
    }

    /** [OSSERVAZIONE] @return true solo dopo una connect() esplicita riuscita. */
    public boolean isConnected() {
        return connected;
    }

    /** [OSSERVAZIONE] @return la dimensione utile di scrittura ATT negoziata (20..509). */
    public int getNegotiatedUseful() {
        return negotiatedUseful;
    }

    /** [OSSERVAZIONE] Registra il sink per gli ordinali MEDIA_CMD in ingresso. */
    public void setCommandHandler(final M99ExtensionsMusicCommandHandler.EventSink sink) {
        this.commandHandler = new M99ExtensionsMusicCommandHandler(sink);
    }

    /** [OSSERVAZIONE] Invia un comando media sul canale dedicato. */
    public void sendMediaCommand(final byte[] payload) {
        send(M99ExtensionsConstants.TYPE_MEDIA_CMD, M99ExtensionsConstants.MEDIA_CMD_OUT, payload);
    }

    /** [OSSERVAZIONE] Invia lo stato media sul canale dedicato. */
    public void sendMediaState(final byte[] payload) {
        send(M99ExtensionsConstants.TYPE_MEDIA_STATE, M99ExtensionsConstants.MEDIA_STATE_IN, payload);
    }

    /** [OSSERVAZIONE] Invia una notifica con icona, frammentata se necessario. */
    public void sendIconNotification(final byte[] message) {
        send(M99ExtensionsConstants.TYPE_ICON_NOTIFICATION, M99ExtensionsConstants.NOTIF_IN, message);
    }

    /**
     * [OSSERVAZIONE] Notifiche GATT in ingresso: CTRL gestisce l'handshake, MEDIA_CMD_OUT
     * instrada gli ordinali al sink GB nativo, NOTIF_IN viene riassemblato se necessario.
     */
    public void onNotification(final UUID characteristic, final byte[] packet) {
        if (!connected || packet == null) {
            return;
        }
        if (M99ExtensionsConstants.CTRL.equals(characteristic)) {
            final M99ExtensionsCodec.Frame frame = M99ExtensionsCodec.decode(packet);
            if (frame != null && frame.type == M99ExtensionsConstants.TYPE_CTRL) {
                onCtrlNotification(frame.payload);
            }
            return;
        }
        if (M99ExtensionsConstants.MEDIA_CMD_OUT.equals(characteristic)) {
            final M99ExtensionsCodec.Frame frame = M99ExtensionsCodec.decode(packet);
            if (frame != null && frame.type == M99ExtensionsConstants.TYPE_MEDIA_CMD
                    && commandHandler != null) {
                commandHandler.onCommand(frame.payload);
            }
            return;
        }
        if (M99ExtensionsConstants.NOTIF_IN.equals(characteristic)) {
            reassembler.accept(packet, System.currentTimeMillis());
        }
    }

    /** [OSSERVAZIONE] Payload CTRL (senza framing) ricevuto dal watch. */
    public void onCtrlNotification(final byte[] payload) {
        final M99ExtensionsHandshake.Message msg = M99ExtensionsHandshake.parse(payload);
        if (msg == null || !connected) {
            return;
        }
        if (msg.isHello()) {
            // [OSSERVAZIONE] Rispondiamo con la useful, mai con la MTU grezza 512.
            writeCtrl(M99ExtensionsHandshake.ack(negotiatedUseful));
        } else if (msg.isAck()) {
            negotiatedUseful = M99ExtensionsConstants.clampUseful(msg.mtu);
        } else if (msg.isReset()) {
            seq.set(0);
            reassembler.reset();
        }
    }

    /**
     * [INFERENZA] Le scritture partono subito, senza attendere un ACK prima del primo chunk.
     * [OSSERVAZIONE] negotiatedUseful viene passato direttamente: il codec sottrae FRAME_OVERHEAD.
     */
    private void send(final byte type, final UUID characteristic, final byte[] payload) {
        if (!connected || transport == null) {
            return;
        }
        final List<byte[]> frames = M99ExtensionsCodec.chunk(
                type, (byte) 0, nextSeq(), payload, negotiatedUseful);
        for (final byte[] frame : frames) {
            transport.write(characteristic, frame);
        }
    }

    /** [OSSERVAZIONE] Avvolge il payload CTRL nel framing dedicato e lo scrive. */
    private void writeCtrl(final byte[] payload) {
        if (transport != null) {
            transport.write(M99ExtensionsConstants.CTRL,
                    M99ExtensionsCodec.wrap(M99ExtensionsConstants.TYPE_CTRL,
                            (byte) 0, nextSeq(), 1, 0, payload));
        }
    }

    /** [OSSERVAZIONE] Sequenza atomica mod 256. */
    private int nextSeq() {
        return seq.getAndIncrement() & 0xff;
    }

    /**
     * [OSSERVAZIONE] Adapter facoltativo verso la coda BLE esistente di GB: non apre la
     * connessione; il chiamante fornisce il predicate che dice se il link e' attivo.
     * [INFERENZA] Senza supplier la MTU ATT resta il default 23.
     */
    public static Transport forTransaction(final TransactionBuilder builder,
                                           final BooleanSupplier linkActive) {
        return forTransaction(builder, linkActive,
                () -> M99ExtensionsConstants.DEFAULT_ATT_MTU);
    }

    /** [OSSERVAZIONE] Variante con la MTU ATT reale fornita dal chiamante. */
    public static Transport forTransaction(final TransactionBuilder builder,
                                           final BooleanSupplier linkActive,
                                           final IntSupplier attMtu) {
        return new Transport() {
            @Override
            public boolean open() {
                return linkActive != null && linkActive.getAsBoolean();
            }

            @Override
            public void close() {
                // [OSSERVAZIONE] La chiusura del link resta di competenza del chiamante.
            }

            @Override
            public int mtu() {
                return attMtu == null ? M99ExtensionsConstants.DEFAULT_ATT_MTU : attMtu.getAsInt();
            }

            @Override
            public void write(final UUID characteristic, final byte[] packet) {
                builder.write(characteristic, packet);
            }
        };
    }
}
