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
package nodomain.freeyourgadget.gadgetbridge.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.ACTION_NOTIFICATION;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.EXTRA_NOTIFICATION_SPEC;

import android.content.Intent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * The notifications cached while a device is not connected must not include notifications deleted
 * in the meantime, or they would still be sent once the device is connected.
 */
public class DeviceCommunicationServiceNotificationCacheTest extends TestBase {
    private static final String ADDRESS = "00:11:22:33:AA:BB";
    private static final String OTHER_ADDRESS = "CC:DD:EE:FF:00:11";

    @Test
    public void deletedNotificationIsRemovedFromTheCacheOfTheDevice() {
        final Map<String, ArrayList<Intent>> cache = new HashMap<>();
        cache.put(ADDRESS, intents(1, 2, 1));

        DeviceCommunicationService.removeCachedNotification(cache, 1, ADDRESS.toLowerCase(Locale.ROOT));

        assertEquals(Arrays.asList(2), ids(cache.get(ADDRESS)));
    }

    @Test
    public void deletionForADeviceKeepsTheCacheOfOtherDevices() {
        final Map<String, ArrayList<Intent>> cache = new HashMap<>();
        cache.put(ADDRESS, intents(1));
        cache.put(OTHER_ADDRESS, intents(1));

        DeviceCommunicationService.removeCachedNotification(cache, 1, ADDRESS);

        assertEquals(Collections.emptyList(), ids(cache.get(ADDRESS)));
        assertEquals(Arrays.asList(1), ids(cache.get(OTHER_ADDRESS)));
    }

    @Test
    public void deletionForNoDeviceRemovesTheNotificationFromAllCaches() {
        final Map<String, ArrayList<Intent>> cache = new HashMap<>();
        cache.put(ADDRESS, intents(1, 2));
        cache.put(OTHER_ADDRESS, intents(3, 1));

        DeviceCommunicationService.removeCachedNotification(cache, 1, null);

        assertEquals(Arrays.asList(2), ids(cache.get(ADDRESS)));
        assertEquals(Arrays.asList(3), ids(cache.get(OTHER_ADDRESS)));
    }

    @Test
    public void cachedIntentWithoutNotificationIsKept() {
        final Map<String, ArrayList<Intent>> cache = new HashMap<>();
        final ArrayList<Intent> intents = intents(1);
        final Intent withoutSpec = new Intent(ACTION_NOTIFICATION);
        intents.add(0, withoutSpec);
        cache.put(ADDRESS, intents);

        DeviceCommunicationService.removeCachedNotification(cache, 1, ADDRESS);

        assertEquals(1, cache.get(ADDRESS).size());
        assertSame(withoutSpec, cache.get(ADDRESS).get(0));
    }

    private static ArrayList<Intent> intents(final int... ids) {
        final ArrayList<Intent> intents = new ArrayList<>();
        for (final int id : ids) {
            intents.add(new Intent(ACTION_NOTIFICATION).putExtra(EXTRA_NOTIFICATION_SPEC, new NotificationSpec(id)));
        }
        return intents;
    }

    private static List<Integer> ids(final List<Intent> intents) {
        final List<Integer> ids = new ArrayList<>();
        for (final Intent intent : intents) {
            final NotificationSpec spec = intent.getParcelableExtra(EXTRA_NOTIFICATION_SPEC);
            ids.add(spec.getId());
        }
        return ids;
    }
}
