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
package nodomain.freeyourgadget.gadgetbridge.service.devices.garmin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationUpdateMessage;

/**
 * Helpers for tests of Garmin notification updates.
 */
final class NotificationTestUtils {
    static final int UPDATE_TYPE_ADD = NotificationUpdateMessage.NotificationUpdateType.ADD.ordinal();
    static final int UPDATE_TYPE_MODIFY = NotificationUpdateMessage.NotificationUpdateType.MODIFY.ordinal();
    static final int UPDATE_TYPE_REMOVE = NotificationUpdateMessage.NotificationUpdateType.REMOVE.ordinal();

    // layout of an outgoing NotificationUpdateMessage: size (2), message id (2), update type (1),
    // category flags (1), category (1), count (1), notification id (4), phone flags (1)
    private static final int OFFSET_UPDATE_TYPE = 4;
    static final int OFFSET_CATEGORY = 6;
    private static final int OFFSET_COUNT = 7;
    private static final int OFFSET_NOTIFICATION_ID = 8;
    // NotificationUpdateMessage.NotificationCategory.OTHER, which NotificationType.UNKNOWN maps to
    private static final int CATEGORY_OTHER = 0;

    private NotificationTestUtils() {
    }

    static NotificationSpec notification(final int id) {
        final NotificationSpec notificationSpec = new NotificationSpec(id);
        notificationSpec.setType(NotificationType.GENERIC_SMS);
        notificationSpec.setTitle("Title " + id);
        notificationSpec.setBody("Body " + id);
        return notificationSpec;
    }

    static int updateType(final byte[] bytes) {
        return bytes[OFFSET_UPDATE_TYPE];
    }

    static void assertUpdate(final NotificationUpdateMessage update, final int expectedType, final int expectedId) {
        assertNotNull(update);
        assertUpdate(update.getOutgoingMessage(), expectedType, expectedId);
    }

    static void assertUpdate(final byte[] bytes, final int expectedType, final int expectedId) {
        assertEquals("update type", expectedType, updateType(bytes));
        assertEquals("notification id", expectedId, ByteBuffer.wrap(bytes, OFFSET_NOTIFICATION_ID, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
    }

    /**
     * Asserts a removal of a notification that is not known, e.g. because it was sent on a
     * previous connection: sent with {@link NotificationType#UNKNOWN} and a count of 0.
     */
    static void assertRemovalWithoutType(final NotificationUpdateMessage update, final int expectedId) {
        assertUpdate(update, UPDATE_TYPE_REMOVE, expectedId);
        final byte[] bytes = update.getOutgoingMessage();
        assertEquals("category", CATEGORY_OTHER, bytes[OFFSET_CATEGORY]);
        assertEquals("count", 0, bytes[OFFSET_COUNT]);
    }
}
