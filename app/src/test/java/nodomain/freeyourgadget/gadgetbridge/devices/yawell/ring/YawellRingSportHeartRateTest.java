package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Packets captured from an H59 (firmware H59_2.00.15_260318) during a QWatch training session.
 */
public class YawellRingSportHeartRateTest {
    private static byte[] p(final String hex) {
        return GB.hexStringToByteArray(hex.replace(" ", ""));
    }

    @Test
    public void activeSessionReturnsBpm() {
        assertEquals(92, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00 0E 5C 00 00 00 00 00 00 00 00 4B 46")));
        assertEquals(91, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00 3B 5B 00 00 00 00 00 00 00 0D 0E 42")));
        assertEquals(77, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00 19 4D 00 00 00 00 00 00 00 01 A2 9A")));
    }

    @Test
    public void warmupReturnsZero() {
        assertEquals(0, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00 00 00 00 00 00 00 00 00 00 00 00 91")));
    }

    @Test
    public void pausedSessionIsIgnored() {
        assertEquals(-1, YawellRingPacketHandler.parseSportHeartRate(p("78 18 02 00 3E 5B 00 00 00 00 00 00 00 0D EF 27")));
    }

    @Test
    public void badChecksumIsIgnored() {
        assertEquals(-1, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00 0E 5C 00 00 00 00 00 00 00 00 4B 47")));
    }

    @Test
    public void otherPacketsAreIgnored() {
        assertEquals(-1, YawellRingPacketHandler.parseSportHeartRate(p("77 01 00 A5 07 0B 6B 00 00 00 00 00 00 00 00 9A")));
        assertEquals(-1, YawellRingPacketHandler.parseSportHeartRate(p("78 18 01 00")));
    }
}
