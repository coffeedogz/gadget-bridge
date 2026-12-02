package nodomain.freeyourgadget.gadgetbridge.service.devices.pebble;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;

import org.junit.Before;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.BarcodeFormat;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.LoyaltyCard;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventAppManagement;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventAppMessage;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventSendBytes;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class AppMessageHandlerSkunkTest extends TestBase {
    private static final UUID SKUNK = PebbleProtocol.UUID_SKUNK;
    private static final short ENDPOINT_APPRUNSTATE = 52;
    private static final String CATIMA = "me.hackerchick.catima";
    private static final String FOSSWALLET = "nz.eloque.foss_wallet";

    private static final List<LoyaltyCard> CARDS = List.of(
            new LoyaltyCard(1, "Grocer", "", null, null, null, "4006381333931", null, BarcodeFormat.EAN_13, null, null, false, false, 0),
            new LoyaltyCard(2, "Library", "", null, null, null, "1234567890123", null, BarcodeFormat.QR_CODE, null, null, false, false, 0)
    );

    private PebbleProtocol protocol;

    @Before
    public void setUp() {
        installApp(CATIMA);
        protocol = new PebbleProtocol(new GBDevice("00:11:22:33:44:55", "Pebble Time", null, null, DeviceType.PEBBLE));
    }

    @Test
    public void syncsWithFossWallet() {
        shadowOf(app.getPackageManager()).removePackage(CATIMA);
        installApp(FOSSWALLET);

        assertTrue(protocol.hasAppMessageHandler(SKUNK));
        assertNull(protocol.encodeSetLoyaltyCards(CARDS));
        final List<byte[]> onStart = sentMessages(protocol.decodeResponse(appStarted(SKUNK)));
        assertEquals(1, onStart.size());
        assertTrue(decodePush(onStart.get(0)).containsKey(1));
    }

    @Test
    public void forwardsToJavaScriptWithoutLoyaltyCardsApp() {
        shadowOf(app.getPackageManager()).removePackage(CATIMA);

        assertFalse(protocol.hasAppMessageHandler(SKUNK));

        final GBDeviceEvent[] onStart = protocol.decodeResponse(appStarted(SKUNK));
        assertTrue(sentMessages(onStart).isEmpty());
        assertTrue(Arrays.stream(onStart).anyMatch(e -> e instanceof GBDeviceEventAppManagement m
                && m.type == GBDeviceEventAppManagement.EventType.START && SKUNK.equals(m.uuid)));

        final GBDeviceEvent[] onFetch = protocol.decodeResponse(fetchData());
        assertTrue(Arrays.stream(onFetch).anyMatch(e -> e instanceof GBDeviceEventAppMessage m && SKUNK.equals(m.appUUID)));
    }

    private void installApp(final String packageName) {
        final PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = packageName;
        info.applicationInfo.enabled = true;
        shadowOf(app.getPackageManager()).installPackage(info);
    }

    @Test
    public void sendsCardsOneByOneAfterFetchData() {
        assertTrue(sentMessages(protocol.decodeResponse(appStarted(SKUNK))).isEmpty());

        final byte[] pushingData = protocol.encodeSetLoyaltyCards(CARDS);
        assertNotNull(pushingData);
        assertTrue(decodePush(pushingData).containsKey(1));

        // The ACK of pushing_data sends nothing; the cards wait for fetch_data
        assertTrue(sentMessages(protocol.decodeResponse(ack(pushingData, true))).isEmpty());

        final List<byte[]> afterFetch = sentMessages(protocol.decodeResponse(fetchData()));
        assertEquals(2, afterFetch.size()); // ACK of fetch_data, number of cards
        final byte[] header = afterFetch.get(1);
        assertEquals(2, decodePush(header).get(10));

        final List<byte[]> first = sentMessages(protocol.decodeResponse(ack(header, true)));
        assertEquals(1, first.size());
        final Map<Integer, Object> card0 = decodePush(first.get(0));
        assertEquals(0, card0.get(20));
        assertEquals("Grocer", card0.get(23));
        assertEquals("4006381333931", card0.get(21));
        assertArrayEquals(
                SkunkCardEncoder.encodeBarcode(CARDS.get(0), SkunkCardEncoder.Screen.forPlatform("aplite")),
                (byte[]) card0.get(22)
        );

        // An ACK of an older message is ignored
        assertTrue(sentMessages(protocol.decodeResponse(ack(header, true))).isEmpty());

        final List<byte[]> second = sentMessages(protocol.decodeResponse(ack(first.get(0), true)));
        assertEquals(1, second.size());
        assertEquals(1, decodePush(second.get(0)).get(20));

        assertTrue(sentMessages(protocol.decodeResponse(ack(second.get(0), true))).isEmpty());
    }

    @Test
    public void waitsUntilSkunkStarts() {
        assertNull(protocol.encodeSetLoyaltyCards(CARDS));

        final List<byte[]> onStart = sentMessages(protocol.decodeResponse(appStarted(SKUNK)));
        assertEquals(1, onStart.size());
        assertTrue(decodePush(onStart.get(0)).containsKey(1));
    }

    @Test
    public void stopsOnNack() {
        protocol.decodeResponse(appStarted(SKUNK));
        final byte[] pushingData = protocol.encodeSetLoyaltyCards(CARDS);
        protocol.decodeResponse(ack(pushingData, true));
        final byte[] header = sentMessages(protocol.decodeResponse(fetchData())).get(1);

        assertTrue(sentMessages(protocol.decodeResponse(ack(header, false))).isEmpty());

        // The cards stay pending and are sent again on the next start
        final List<byte[]> onStart = sentMessages(protocol.decodeResponse(appStarted(SKUNK)));
        assertEquals(1, onStart.size());
    }

    private static List<byte[]> sentMessages(final GBDeviceEvent[] events) {
        final List<byte[]> messages = new ArrayList<>();
        if (events == null) {
            return messages;
        }
        for (final GBDeviceEvent event : events) {
            if (event instanceof GBDeviceEventSendBytes sendBytes && sendBytes.encodedBytes != null) {
                messages.add(sendBytes.encodedBytes);
            }
        }
        return messages;
    }

    private static byte[] appStarted(final UUID uuid) {
        final ByteBuffer buf = ByteBuffer.allocate(4 + 17).order(ByteOrder.BIG_ENDIAN);
        buf.putShort((short) 17);
        buf.putShort(ENDPOINT_APPRUNSTATE);
        buf.put((byte) 1);
        buf.putLong(uuid.getMostSignificantBits());
        buf.putLong(uuid.getLeastSignificantBits());
        return buf.array();
    }

    private static byte[] ack(final byte[] message, final boolean success) {
        final ByteBuffer buf = ByteBuffer.allocate(4 + 18).order(ByteOrder.BIG_ENDIAN);
        buf.putShort((short) 18);
        buf.putShort(PebbleProtocol.ENDPOINT_APPLICATIONMESSAGE);
        buf.put(success ? (byte) 0xff : (byte) 0x7f);
        buf.put(PebbleProtocol.getApplicationMessageId(message));
        buf.putLong(SKUNK.getMostSignificantBits());
        buf.putLong(SKUNK.getLeastSignificantBits());
        return buf.array();
    }

    private static byte[] fetchData() {
        final ByteBuffer buf = ByteBuffer.allocate(4 + 19 + 8).order(ByteOrder.BIG_ENDIAN);
        buf.putShort((short) (19 + 8));
        buf.putShort(PebbleProtocol.ENDPOINT_APPLICATIONMESSAGE);
        buf.put((byte) 1); // push
        buf.put((byte) 42);
        buf.putLong(SKUNK.getMostSignificantBits());
        buf.putLong(SKUNK.getLeastSignificantBits());
        buf.put((byte) 1);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0); // fetch_data
        buf.put(PebbleProtocol.TYPE_UINT);
        buf.putShort((short) 1);
        buf.put((byte) 1);
        return buf.array();
    }

    /**
     * Decodes a push encoded by {@link PebbleProtocol#encodeApplicationMessagePush}.
     */
    private static Map<Integer, Object> decodePush(final byte[] message) {
        final ByteBuffer buf = ByteBuffer.wrap(message).order(ByteOrder.BIG_ENDIAN);
        buf.position(4 + 2); // length, endpoint, command, id
        assertEquals(SKUNK, new UUID(buf.getLong(), buf.getLong()));
        final int count = buf.get();
        buf.order(ByteOrder.LITTLE_ENDIAN);
        final Map<Integer, Object> dict = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            final int key = buf.getInt();
            final byte type = buf.get();
            final int length = buf.getShort();
            final byte[] value = new byte[length];
            buf.get(value);
            if (type == PebbleProtocol.TYPE_BYTEARRAY) {
                dict.put(key, value);
            } else if (type == PebbleProtocol.TYPE_INT && length == 4) {
                dict.put(key, ByteBuffer.wrap(value).order(ByteOrder.LITTLE_ENDIAN).getInt());
            } else {
                dict.put(key, new String(value, 0, length - 1));
            }
        }
        return dict;
    }
}
