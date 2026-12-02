/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.pebble;

import static nodomain.freeyourgadget.gadgetbridge.activities.loyaltycards.LoyaltyCardsSettingsConst.LOYALTY_CARDS_SYNC_WATCH_REQUEST;

import android.content.Context;
import android.util.Pair;
import android.widget.Toast;

import androidx.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.CatimaManager;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.LoyaltyCard;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventSendBytes;
import nodomain.freeyourgadget.gadgetbridge.devices.pebble.PebbleHardware;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Sends Catima loyalty cards to the Skunk watch app (github.com/unlobito/skunk), in place of its JavaScript and server.
 * <p>
 * The exchange follows the Skunk JavaScript: the phone sends pushing_data, the watch answers with fetch_data and shows
 * a progress screen, then the phone sends the number of cards and one message per card, each after the watch
 * acknowledged the previous one. The watch reloads the cards one second after the last message.
 */
class AppMessageHandlerSkunk extends AppMessageHandler {
    private static final Logger LOG = LoggerFactory.getLogger(AppMessageHandlerSkunk.class);

    private static final int KEY_FETCH_DATA = 0;
    private static final int KEY_PUSHING_DATA = 1;
    private static final int KEY_NUMBER_OF_CARDS = 10;
    private static final int KEY_CARD_INDEX = 20;
    private static final int KEY_CARD_VALUE = 21;
    private static final int KEY_CARD_BARCODE_DATA = 22;
    private static final int KEY_CARD_NAME = 23;

    /** Hash of the cards that Skunk received last, to skip a watch-initiated sync of unchanged cards. */
    private static final String PREF_SKUNK_CARDS_HASH = "pebble_skunk_cards_hash";

    /** Cards of a sync started from the phone, kept until Skunk runs and received them. */
    @Nullable
    private List<LoyaltyCard> requestedCards;
    /** Cards waiting for the fetch_data of the watch. */
    @Nullable
    private SkunkCardEncoder.Result preparedCards;
    private final Deque<ArrayList<Pair<Integer, Object>>> outgoing = new ArrayDeque<>();
    @Nullable
    private Byte awaitedAckId;
    @Nullable
    private SkunkCardEncoder.Result sendingCards;

    AppMessageHandlerSkunk(final UUID uuid, final PebbleProtocol pebbleProtocol) {
        super(uuid, pebbleProtocol);
    }

    /**
     * Enabled when a loyalty cards app (Catima or FossWallet) is installed. Otherwise Skunk keeps its own JavaScript
     * and server.
     */
    @Override
    public boolean isEnabled() {
        return !new CatimaManager(getContext()).findInstalledCatimaPackages().isEmpty();
    }

    @Override
    public boolean forwardsToJavaScriptWhenDisabled() {
        return true;
    }

    /**
     * @return the bytes to send to the watch, or null if the transfer starts when Skunk starts.
     */
    @Nullable
    synchronized byte[] setLoyaltyCards(final List<LoyaltyCard> cards, final boolean running) {
        requestedCards = new ArrayList<>(cards);
        if (!running) {
            LOG.info("Skunk is not running, sending {} loyalty cards when it starts", cards.size());
            return null;
        }
        return startTransfer(encode(requestedCards));
    }

    @Override
    public synchronized GBDeviceEvent[] onAppStart() {
        resetTransfer();
        final SkunkCardEncoder.Result cards = getCardsForAppStart();
        if (cards == null) {
            return new GBDeviceEvent[]{null};
        }
        return new GBDeviceEvent[]{sendBytes(startTransfer(cards))};
    }

    @Override
    public synchronized GBDeviceEvent[] handleMessage(final ArrayList<Pair<Integer, Object>> pairs) {
        final GBDeviceEventSendBytes ack = new GBDeviceEventSendBytes();
        ack.encodedBytes = mPebbleProtocol.encodeApplicationMessageAck(mUUID, mPebbleProtocol.last_id);

        boolean fetchData = false;
        for (final Pair<Integer, Object> pair : pairs) {
            if (pair.first == KEY_FETCH_DATA) {
                fetchData = true;
                break;
            }
        }
        if (!fetchData || preparedCards == null) {
            return new GBDeviceEvent[]{ack};
        }

        final SkunkCardEncoder.Result cards = preparedCards;
        preparedCards = null;
        sendingCards = cards;
        outgoing.clear();
        final ArrayList<Pair<Integer, Object>> header = new ArrayList<>();
        header.add(new Pair<>(KEY_NUMBER_OF_CARDS, cards.cards().size()));
        outgoing.add(header);
        for (int i = 0; i < cards.cards().size(); i++) {
            final SkunkCardEncoder.Card card = cards.cards().get(i);
            final ArrayList<Pair<Integer, Object>> message = new ArrayList<>();
            message.add(new Pair<>(KEY_CARD_INDEX, i));
            message.add(new Pair<>(KEY_CARD_NAME, card.name()));
            message.add(new Pair<>(KEY_CARD_VALUE, card.value()));
            message.add(new Pair<>(KEY_CARD_BARCODE_DATA, card.barcode()));
            outgoing.add(message);
        }
        LOG.debug("Sending {} loyalty cards to Skunk", cards.cards().size());
        return new GBDeviceEvent[]{ack, sendBytes(sendNext())};
    }

    @Override
    public synchronized GBDeviceEvent[] onAck(final byte id, final boolean success) {
        if (awaitedAckId == null || awaitedAckId != id) {
            return null;
        }
        awaitedAckId = null;
        if (!success) {
            LOG.warn("Skunk rejected a message, stopping the loyalty cards transfer");
            finishTransfer(false);
            return null;
        }
        if (sendingCards == null) {
            // pushing_data was acknowledged, the cards follow the fetch_data of the watch
            return null;
        }
        if (outgoing.isEmpty()) {
            finishTransfer(true);
            return null;
        }
        return new GBDeviceEvent[]{sendBytes(sendNext())};
    }

    @Nullable
    private SkunkCardEncoder.Result getCardsForAppStart() {
        if (requestedCards != null) {
            return encode(requestedCards);
        }
        if (!devicePrefs.getBoolean(LOYALTY_CARDS_SYNC_WATCH_REQUEST, false)) {
            return null;
        }
        final List<LoyaltyCard> cards = new CatimaManager(getContext()).getCardsToSync(getDevice());
        if (cards == null) {
            return null;
        }
        final SkunkCardEncoder.Result encoded = encode(cards);
        if (encoded.hash().equals(devicePrefs.getString(PREF_SKUNK_CARDS_HASH, null))) {
            LOG.debug("Skunk already has the latest loyalty cards");
            return null;
        }
        return encoded;
    }

    private SkunkCardEncoder.Result encode(final List<LoyaltyCard> cards) {
        final PebbleHardware.HardwareRevision hardware = PebbleHardware.getByModelString(getDevice().getModel());
        final SkunkCardEncoder.Screen screen = hardware != null
                ? SkunkCardEncoder.Screen.forPlatform(hardware.getPlatformName())
                : SkunkCardEncoder.Screen.UNLIMITED;
        return SkunkCardEncoder.encode(cards, screen);
    }

    private byte[] startTransfer(final SkunkCardEncoder.Result cards) {
        resetTransfer();
        preparedCards = cards;
        final ArrayList<Pair<Integer, Object>> pushingData = new ArrayList<>();
        pushingData.add(new Pair<>(KEY_PUSHING_DATA, 1));
        return push(pushingData);
    }

    private byte[] sendNext() {
        return push(outgoing.removeFirst());
    }

    private byte[] push(final ArrayList<Pair<Integer, Object>> pairs) {
        final byte[] bytes = mPebbleProtocol.encodeApplicationMessagePush(PebbleProtocol.ENDPOINT_APPLICATIONMESSAGE, mUUID, pairs, null);
        awaitedAckId = PebbleProtocol.getApplicationMessageId(bytes);
        return bytes;
    }

    private void finishTransfer(final boolean success) {
        final SkunkCardEncoder.Result cards = sendingCards;
        resetTransfer();
        if (success && cards != null) {
            LOG.info("Sent {} loyalty cards to Skunk", cards.cards().size());
            requestedCards = null;
            GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()).edit()
                    .putString(PREF_SKUNK_CARDS_HASH, cards.hash())
                    .apply();
            if (cards.skipped() > 0) {
                GB.toast(
                        getContext(),
                        getContext().getResources().getQuantityString(R.plurals.loyalty_cards_skunk_skipped, cards.skipped(), cards.skipped()),
                        Toast.LENGTH_LONG,
                        GB.WARN
                );
            }
        }
        CatimaManager.notifySynced(getContext(), getDevice(), success);
    }

    private void resetTransfer() {
        preparedCards = null;
        sendingCards = null;
        outgoing.clear();
        awaitedAckId = null;
    }

    private static GBDeviceEventSendBytes sendBytes(final byte[] bytes) {
        final GBDeviceEventSendBytes event = new GBDeviceEventSendBytes();
        event.encodedBytes = bytes;
        return event;
    }

    private static Context getContext() {
        return GBApplication.getContext();
    }
}
