package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.activity.impl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.XiaomiSleepStageSample;
import nodomain.freeyourgadget.gadgetbridge.entities.XiaomiSleepTimeSample;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.activity.XiaomiActivityFileId;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.activity.XiaomiActivityParser;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/** Full parser entry and persistence tests. All fixture bytes below are synthetic. */
public class SleepDetailsParserTest extends TestBase {
    private GBDevice device;
    private long deviceId;
    private long userId;

    @Before
    public void setUpDevice() {
        device = createDummyGDevice("00:00:00:00:00:66");
        deviceId = DBHelper.getDevice(device, daoSession).getId();
        userId = DBHelper.getUser(daoSession).getId();
    }

    @Test
    public void version6PersistsSummaryAndStageTransitions() {
        assertTrue(parse(SyntheticSleepV6.build(false)));
        assertSleepData();
        assertNoUnverifiedAncillarySamples();
    }

    @Test
    public void version6EmptyArraysDoNotConsumeFirstRecordTimestamps() {
        assertTrue(parse(SyntheticSleepV6.build(true)));
        assertSleepData();
    }

    @Test
    public void version6UnknownBitmapIsRejectedWithoutSleepWrites() {
        final byte[] bytes = SyntheticSleepV6.build(false);
        bytes[10] = (byte) 0xF8;
        SyntheticSleepV6.rewriteCrc(bytes);
        assertRejectedWithoutSleepWrites(bytes);
    }

    @Test
    public void version6TruncatedMetadataIsRejectedWithoutSleepWrites() {
        // 21 common bytes + 17 v5 metadata bytes + only 12 of the 24 v6 metadata bytes.
        final byte[] bytes = Arrays.copyOf(SyntheticSleepV6.build(false), 50 + 4);
        SyntheticSleepV6.rewriteCrc(bytes);
        assertRejectedWithoutSleepWrites(bytes);
    }

    @Test
    public void version6OversizedArrayIsRejectedWithoutSleepWrites() {
        final byte[] bytes = SyntheticSleepV6.build(false);
        // First array is at offset 62; count is a little-endian unsigned short at 64.
        bytes[64] = (byte) 0xFF;
        bytes[65] = (byte) 0xFF;
        SyntheticSleepV6.rewriteCrc(bytes);
        assertRejectedWithoutSleepWrites(bytes);
    }

    @Test
    public void version6OversizedPacketIsRejectedWithoutSleepWrites() {
        final byte[] bytes = SyntheticSleepV6.build(false);
        // Corrupt the final stage packet's length after the parser has read the summary.
        final int stageLengthOffset = bytes.length - Integer.BYTES - 5 * Short.BYTES - Short.BYTES;
        bytes[stageLengthOffset] = (byte) 0xFF;
        bytes[stageLengthOffset + 1] = (byte) 0xFF;
        SyntheticSleepV6.rewriteCrc(bytes);
        assertRejectedWithoutSleepWrites(bytes);
    }

    @Test
    public void version6BadCrcIsRejectedWithoutSleepWrites() {
        final byte[] bytes = SyntheticSleepV6.build(false);
        bytes[bytes.length - 1] ^= 1;
        assertRejectedWithoutSleepWrites(bytes);
    }

    private boolean parse(final byte[] bytes) {
        final XiaomiActivityFileId fileId = XiaomiActivityFileId.from(Arrays.copyOf(bytes, 7));
        assertEquals(6, fileId.getVersion());
        assertEquals(XiaomiActivityFileId.Type.ACTIVITY, fileId.getType());
        assertEquals(XiaomiActivityFileId.Subtype.ACTIVITY_SLEEP, fileId.getSubtype());
        assertEquals(XiaomiActivityFileId.DetailType.SUMMARY, fileId.getDetailType());
        final XiaomiActivityParser parser = XiaomiActivityParser.create(fileId, getContext());
        assertNotNull(parser);
        assertTrue(parser instanceof SleepDetailsParser);
        return parser.parse(getContext(), device, fileId, bytes);
    }

    private void assertRejectedWithoutSleepWrites(final byte[] bytes) {
        assertFalse(parse(bytes));
        assertEquals(0, daoSession.getXiaomiSleepTimeSampleDao().count());
        assertEquals(0, daoSession.getXiaomiSleepStageSampleDao().count());
        assertNoUnverifiedAncillarySamples();
    }

    private void assertNoUnverifiedAncillarySamples() {
        // Deliberate type 1 / 0x0A records must not be interpreted using unverified v5 units.
        assertEquals(0, daoSession.getHeartPulseSampleDao().count());
        assertEquals(0, daoSession.getGenericRespiratoryRateSampleDao().count());
    }

    private void assertSleepData() {
        final List<XiaomiSleepTimeSample> summaries = daoSession.getXiaomiSleepTimeSampleDao().loadAll();
        assertEquals(1, summaries.size());
        final XiaomiSleepTimeSample summary = summaries.get(0);
        assertEquals(SyntheticSleepV6.START_SECONDS * 1000L, summary.getTimestamp());
        assertEquals(Long.valueOf(SyntheticSleepV6.END_SECONDS * 1000L), summary.getWakeupTime());
        assertEquals(Long.valueOf(SyntheticSleepV6.INTO_BED_SECONDS * 1000L), summary.getIntoBedTime());
        assertEquals(Boolean.FALSE, summary.getIsAwake());
        assertEquals(Integer.valueOf(38), summary.getTotalDuration());
        assertEquals(Integer.valueOf(2), summary.getAwakeDuration());
        assertEquals(Integer.valueOf(13), summary.getLightSleepDuration());
        assertEquals(Integer.valueOf(20), summary.getDeepSleepDuration());
        assertEquals(Integer.valueOf(5), summary.getRemSleepDuration());
        assertEquals(deviceId, summary.getDeviceId());
        assertEquals(userId, summary.getUserId());

        final List<XiaomiSleepStageSample> stages = daoSession.getXiaomiSleepStageSampleDao().loadAll();
        stages.sort(Comparator.comparingLong(XiaomiSleepStageSample::getTimestamp));
        assertEquals(5, stages.size());
        final int[] minuteOffsets = {0, 10, 30, 35, 37};
        final int[] expectedStages = {3, 2, 4, 5, 3}; // LIGHT, DEEP, REM, AWAKE, LIGHT
        for (int i = 0; i < expectedStages.length; i++) {
            final XiaomiSleepStageSample stage = stages.get(i);
            assertEquals((SyntheticSleepV6.START_SECONDS + minuteOffsets[i] * 60L) * 1000L,
                    stage.getTimestamp());
            assertEquals(Integer.valueOf(expectedStages[i]), stage.getStage());
            assertEquals(deviceId, stage.getDeviceId());
            assertEquals(userId, stage.getUserId());
        }
    }

    /** Standalone builder also usable to generate a shareable .bin without any personal data. */
    public static final class SyntheticSleepV6 {
        public static final int START_SECONDS = 1_600_000_020;
        public static final int INTO_BED_SECONDS = START_SECONDS - 300;
        public static final int END_SECONDS = START_SECONDS + 40 * 60;

        public static byte[] build(final boolean emptyArrays) {
            final ByteBuffer out = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN);
            out.putInt(START_SECONDS).put((byte) 32).put((byte) 6).put((byte) 0x21).put((byte) 0);
            out.put((byte) 0xDF).put((byte) 0xFF).put((byte) 0xFC); // observed v6 layout bitmap
            out.put((byte) 0); // completed sleep
            out.putInt(START_SECONDS).putInt(END_SECONDS).put((byte) 0);
            out.putInt(0).put((byte) 0).putInt(END_SECONDS - INTO_BED_SECONDS);
            out.putInt(INTO_BED_SECONDS).putInt(END_SECONDS);
            for (int i = 0; i < 24; i++) {
                out.put((byte) (0xA5 ^ i)); // opaque v6 metadata; intentionally not all zero
            }

            putArray(out, 60, emptyArrays ? new byte[0] : new byte[]{60, 61, 62}, 1);
            putArray(out, 60, emptyArrays ? new byte[0] : new byte[]{97, 98}, 1);
            putArray(out, 600, emptyArrays ? new byte[0]
                    : new byte[]{1, 0, 0, 1, (byte) 0xFF, (byte) 0xFF}, 2);

            putPacket(out, 0x65, START_SECONDS * 1000L, new byte[]{1, 2, 7, 4});
            // 0x13's declared '1' is a flag: it has no payload. The next packet is adjacent.
            putHeader(out, 0x13, START_SECONDS * 1000L, 1);
            putPacket(out, 0x14, START_SECONDS * 1000L, new byte[]{0x55, 0x66, 0x77});
            putPacket(out, 1, START_SECONDS * 1000L, new byte[]{70, 71});
            putPacket(out, 0x0A, START_SECONDS * 1_000_000_000L, new byte[]{100, 12, 90, 0});
            final ByteBuffer summary = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN);
            summary.put((byte) 0x11).putShort((short) 38).putShort((short) 2)
                    .putShort((short) 13).putShort((short) 5).putShort((short) 20)
                    .put((byte) 0x16).put((byte) 0);
            putPacket(out, 0x10, START_SECONDS, summary.array());
            final ByteBuffer stages = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN);
            stages.putShort((short) 0x100A).putShort((short) 0x2014).putShort((short) 0x3005)
                    .putShort((short) 0x0002).putShort((short) 0x1003);
            putPacket(out, 0x11, START_SECONDS, stages.array());

            final byte[] bytes = Arrays.copyOf(out.array(), out.position() + 4);
            rewriteCrc(bytes);
            return bytes;
        }

        private static void putArray(final ByteBuffer out, final int unit,
                                     final byte[] values, final int width) {
            out.putShort((short) unit).putShort((short) (values.length / width));
            if (values.length > 0) {
                out.putInt(START_SECONDS + 60).put(values);
            }
        }

        private static void putHeader(final ByteBuffer out, final int type,
                                      final long timestamp, final int declaredLength) {
            out.putInt(0xFFFCFAFB).put((byte) 17).putLong(timestamp).put((byte) 0).put((byte) type);
            out.put((byte) (declaredLength >> 8)).put((byte) declaredLength);
        }

        private static void putPacket(final ByteBuffer out, final int type,
                                      final long timestamp, final byte[] payload) {
            putHeader(out, type, timestamp, payload.length);
            out.put(payload);
        }

        public static void rewriteCrc(final byte[] bytes) {
            final CRC32 crc = new CRC32();
            crc.update(bytes, 0, bytes.length - 4);
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(bytes.length - 4, (int) crc.getValue());
        }
    }
}
