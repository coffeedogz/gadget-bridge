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

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * Deferred deletions that could not be sent once the device is back are kept for its next
 * connection, as the device still shows their notifications.
 */
public class DeviceCommunicationServicePendingDeletionsTest extends TestBase {
    private static final String ADDRESS = "00:11:22:33:AA:BB";
    private static final String NAME = "Test";

    private PendingNotificationDeletions deletions;
    private List<Integer> attempted;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        deletions = new PendingNotificationDeletions();
        attempted = new ArrayList<>();
        defer(1, 2, 3);
    }

    @Test
    public void sentDeletionsAreForgotten() {
        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, attempted::add);

        assertEquals(Arrays.asList(1, 2, 3), attempted);
        assertEquals(Collections.emptyList(), deletions.take(ADDRESS));
    }

    @Test
    public void failedDeletionIsKeptAndTheOthersAreSent() {
        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, notifId -> {
            attempted.add(notifId);
            if (notifId == 2) {
                throw new IllegalStateException("test");
            }
        });

        assertEquals(Arrays.asList(1, 2, 3), attempted);
        assertEquals(Collections.singletonList(2), deletions.take(ADDRESS));
    }

    @Test
    public void deletionsNotAttemptedAnymoreAreKeptIfTheDeviceIsGone() {
        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, notifId -> {
            attempted.add(notifId);
            if (notifId == 2) {
                throw new DeviceCommunicationService.DeviceNotFoundException(ADDRESS);
            }
        });

        assertEquals(Arrays.asList(1, 2), attempted);
        assertEquals(Arrays.asList(2, 3), deletions.take(ADDRESS));
    }

    @Test
    public void failedDeletionAndThoseNotAttemptedAnymoreAreAllKept() {
        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, notifId -> {
            attempted.add(notifId);
            if (notifId == 1) {
                throw new IllegalStateException("test");
            }
            throw new DeviceCommunicationService.DeviceNotFoundException(ADDRESS);
        });

        assertEquals(Arrays.asList(1, 2), attempted);
        assertEquals(Arrays.asList(1, 2, 3), deletions.take(ADDRESS));
    }

    @Test
    public void keptDeletionsAreSentOnTheNextConnection() {
        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, notifId -> {
            throw new DeviceCommunicationService.DeviceNotFoundException(ADDRESS);
        });

        DeviceCommunicationService.sendPendingNotificationDeletions(deletions, ADDRESS, NAME, attempted::add);

        assertEquals(Arrays.asList(1, 2, 3), attempted);
        assertEquals(Collections.emptyList(), deletions.take(ADDRESS));
    }

    private void defer(final int... ids) {
        for (final int id : ids) {
            deletions.onDelivered(ADDRESS, id);
            deletions.deferIfDelivered(ADDRESS, id);
        }
    }
}
