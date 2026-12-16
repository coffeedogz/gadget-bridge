package nodomain.freeyourgadget.gadgetbridge.devices;

import org.junit.Before;
import org.junit.Test;

import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HydrationSampleProviderTest extends TestBase {
    private static final int DAY = 20240101;
    private HydrationSampleProvider provider;

    @Before
    public void setUpProvider() {
        final GBDevice device = createDummyGDevice("00:00:00:00:00:31");
        DBHelper.getDevice(device, daoSession);
        provider = new HydrationSampleProvider(device, daoSession);
    }

    @Test
    public void daySummariesAggregateVolumeAndLatestTimestampForDeviceAndRange() {
        provider.addEntry(DAY, 1_700_000_000_000L, 100.5);
        provider.addEntry(DAY, 1_700_000_000_100L, 50.25);
        provider.addEntry(DAY + 1, 1_700_000_000_200L, 20.0);

        final GBDevice otherDevice = createDummyGDevice("00:00:00:00:00:32");
        DBHelper.getDevice(otherDevice, daoSession);
        new HydrationSampleProvider(otherDevice, daoSession).addEntry(DAY, 1_700_000_000_300L, 999.0);

        final Map<Integer, HydrationSampleProvider.DaySummary> summaries = provider.getDaySummaries(DAY, DAY);

        assertEquals(1, summaries.size());
        final HydrationSampleProvider.DaySummary summary = summaries.get(DAY);
        assertNotNull(summary);
        assertEquals(150.75, summary.getTotalMl(), 0.001);
        assertEquals(1_700_000_000_100L, summary.getLastEntryTimestamp());
        assertTrue(provider.getDaySummaries(DAY + 2, DAY + 1).isEmpty());
    }
}