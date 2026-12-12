/*  Copyright (C) 2026 Cleo Menezes Jr.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi;

import org.junit.Assert;
import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WearCommon;

public class XiaomiPreferencesTest {

    private static String prefFromHourMin(final int hour, final int minute) {
        return XiaomiPreferences.prefFromHourMin(WearCommon.HourMinute.newBuilder()
                .setHour(hour)
                .setMinute(minute)
                .build());
    }

    @Test
    public void prefFromHourMinKeepsValidTimes() {
        Assert.assertEquals("00:00", prefFromHourMin(0, 0));
        Assert.assertEquals("06:30", prefFromHourMin(6, 30));
        Assert.assertEquals("23:59", prefFromHourMin(23, 59));
    }

    @Test
    public void prefFromHourMinWrapsOutOfRangeTimes() {
        Assert.assertEquals("02:00", prefFromHourMin(1, 60));
        Assert.assertEquals("00:30", prefFromHourMin(24, 30));
    }
}
