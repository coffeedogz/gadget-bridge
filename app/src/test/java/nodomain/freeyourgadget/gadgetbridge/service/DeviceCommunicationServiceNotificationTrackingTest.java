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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.ACTION_DELETE_NOTIFICATION;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.ACTION_NOTIFICATION;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.EXTRA_NOTIFICATION_ID;
import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.EXTRA_NOTIFICATION_SPEC;

import android.content.Intent;

import org.junit.Before;
import org.junit.Test;

import java.util.Collections;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * While a device has no live link, only the deletions of notifications handed to it over one are
 * deferred: the phone gives every notification and every update of one a new id, so most deletions
 * are about notifications the device never got.
 */
public class DeviceCommunicationServiceNotificationTrackingTest extends TestBase {
    private static final String ADDRESS = "00:11:22:33:AA:BB";
    private static final int ID = 7;

    private PendingNotificationDeletions deletions;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        deletions = new PendingNotificationDeletions();
    }

    @Test
    public void deletionOfANotificationHandedOverALiveLinkIsDeferred() {
        DeviceCommunicationService.trackNotification(deletions, notification(ID), ACTION_NOTIFICATION, ADDRESS, true);

        assertTrue(deletions.deferIfDelivered(ADDRESS, ID));
        assertEquals(Collections.singletonList(ID), deletions.take(ADDRESS));
    }

    /**
     * E.g. while the device is {@link GBDevice.State#SCANNED}.
     */
    @Test
    public void deletionOfANotificationHandedOverNoLiveLinkIsNotDeferred() {
        DeviceCommunicationService.trackNotification(deletions, notification(ID), ACTION_NOTIFICATION, ADDRESS, false);

        assertFalse(deletions.deferIfDelivered(ADDRESS, ID));
    }

    @Test
    public void notificationDeletedOverALiveLinkIsForgotten() {
        DeviceCommunicationService.trackNotification(deletions, notification(ID), ACTION_NOTIFICATION, ADDRESS, true);
        DeviceCommunicationService.trackNotification(deletions,
                new Intent(ACTION_DELETE_NOTIFICATION).putExtra(EXTRA_NOTIFICATION_ID, ID), ACTION_DELETE_NOTIFICATION, ADDRESS, true);

        assertFalse(deletions.deferIfDelivered(ADDRESS, ID));
    }

    /**
     * {@link GBDevice#isInitialized()} accepts {@link GBDevice.State#SCANNED}, but there is no link
     * to hand a notification or its deletion over then.
     */
    @Test
    public void onlyAnInitializedDeviceHasALiveLink() {
        final GBDevice device = new GBDevice(ADDRESS, "Test", null, null, DeviceType.TEST);
        device.setState(GBDevice.State.SCANNED);
        assertTrue(device.isInitialized());

        for (final GBDevice.State state : GBDevice.State.values()) {
            assertEquals(state.name(), state == GBDevice.State.INITIALIZED, DeviceCommunicationService.hasLiveLink(state));
        }
    }

    private static Intent notification(final int id) {
        return new Intent(ACTION_NOTIFICATION).putExtra(EXTRA_NOTIFICATION_SPEC, new NotificationSpec(id));
    }
}
