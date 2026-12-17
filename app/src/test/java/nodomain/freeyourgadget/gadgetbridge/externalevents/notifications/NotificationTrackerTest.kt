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
package nodomain.freeyourgadget.gadgetbridge.externalevents.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTrackerTest {
    private val tracker = NotificationTracker()

    @Test
    fun forwardedNotificationHasItsId() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)

        assertEquals(1, tracker.idFor(KEY_A))
        assertEquals(KEY_A, tracker.keyFor(1))
        assertEquals(PACKAGE, tracker.packageFor(1))
    }

    @Test
    fun knownNotificationHasNoId() {
        tracker.markKnown(KEY_A, 100)

        assertNull(tracker.idFor(KEY_A))
        assertNull(tracker.onRemoved(KEY_A))
    }

    @Test
    fun unknownNotificationIsNotUnchanged() {
        assertFalse(tracker.isUnchanged(KEY_A, 100))
        assertNull(tracker.idFor(KEY_A))
    }

    @Test
    fun unchangedComparesWithTheContentLastSeen() {
        tracker.markKnown(KEY_A, 100)
        tracker.onForwarded(KEY_B, 2, PACKAGE, 200)

        assertTrue(tracker.isUnchanged(KEY_A, 100))
        assertFalse(tracker.isUnchanged(KEY_A, 101))
        assertTrue(tracker.isUnchanged(KEY_B, 200))
        assertFalse(tracker.isUnchanged(KEY_B, 201))
    }

    @Test
    fun updateKeepsTheIdAndTheContentSent() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.onForwarded(KEY_A, 1, PACKAGE, 101)

        assertEquals(1, tracker.idFor(KEY_A))
        assertTrue(tracker.isUnchanged(KEY_A, 101))
        assertFalse(tracker.isUnchanged(KEY_A, 100))
    }

    @Test
    fun forwardingUnderAnotherIdForgetsTheOldOne() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.onForwarded(KEY_A, 2, PACKAGE, 101)

        assertEquals(2, tracker.idFor(KEY_A))
        assertNull(tracker.keyFor(1))
        assertEquals(KEY_A, tracker.keyFor(2))
        assertEquals(2, tracker.onRemoved(KEY_A))
    }

    @Test
    fun packageOfANotificationForwardedAgainIsKeptLongest() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        for (id in 2..NotificationTracker.PACKAGE_HISTORY) {
            tracker.onForwarded("key$id", id, "package$id", id)
        }
        tracker.onForwarded(KEY_A, 1, PACKAGE, 101) // an update
        tracker.onForwarded("key0", 0, "package0", 0)

        assertEquals(PACKAGE, tracker.packageFor(1))
        assertNull(tracker.packageFor(2))
    }

    @Test
    fun filteredUpdateIsComparedWithTheVersionSent() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        // an update with content 101 is filtered, so not forwarded, and the tracker not told

        assertFalse(tracker.isUnchanged(KEY_A, 101))
        assertTrue(tracker.isUnchanged(KEY_A, 100))
    }

    @Test
    fun markKnownDoesNotOverwriteAForwardedNotification() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.markKnown(KEY_A, 999)

        assertEquals(1, tracker.idFor(KEY_A))
        assertTrue(tracker.isUnchanged(KEY_A, 100))
        assertEquals(1, tracker.onRemoved(KEY_A))
    }

    @Test
    fun knownNotificationThatIsForwardedLaterGetsTheIdItIsForwardedUnder() {
        tracker.markKnown(KEY_A, 100)
        tracker.onForwarded(KEY_A, 7, PACKAGE, 101)

        assertEquals(7, tracker.idFor(KEY_A))
        assertEquals(7, tracker.onRemoved(KEY_A))
    }

    @Test
    fun removalReturnsTheIdAndForgetsTheNotification() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)

        assertEquals(1, tracker.onRemoved(KEY_A))
        assertNull(tracker.idFor(KEY_A))
        assertNull(tracker.keyFor(1))
        assertFalse(tracker.isUnchanged(KEY_A, 100))
        assertNull(tracker.onRemoved(KEY_A))
        assertTrue(tracker.isEmpty())
    }

    @Test
    fun removalOfAnUnknownNotificationReturnsNothing() {
        assertNull(tracker.onRemoved(KEY_A))
    }

    @Test
    fun packageIsKeptAfterTheRemoval() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.onRemoved(KEY_A)

        assertEquals(PACKAGE, tracker.packageFor(1))
    }

    @Test
    fun packageHistoryIsLimited() {
        for (id in 1..NotificationTracker.PACKAGE_HISTORY + 1) {
            tracker.onForwarded("key$id", id, "package$id", id)
            tracker.onRemoved("key$id")
        }

        assertNull(tracker.packageFor(1))
        assertEquals("package2", tracker.packageFor(2))
    }

    @Test
    fun reconcileReturnsTheForwardedNotificationsThatAreNotActiveAnymore() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.onForwarded(KEY_B, 2, PACKAGE, 200)
        tracker.markKnown(KEY_C, 300)
        tracker.markKnown(KEY_D, 400)

        assertEquals(listOf(2), tracker.reconcile(setOf(KEY_A, KEY_C)))

        assertEquals(1, tracker.idFor(KEY_A))
        assertNull(tracker.idFor(KEY_B))
        assertNull(tracker.keyFor(2))
        assertTrue(tracker.isUnchanged(KEY_C, 300))
        assertFalse("the known one that is gone is forgotten", tracker.isUnchanged(KEY_D, 400))
    }

    @Test
    fun manyNotificationsDoNotPushOutTheFirstOne() {
        for (id in 1..500) {
            tracker.onForwarded("key$id", id, PACKAGE, id)
        }

        assertEquals(1, tracker.idFor("key1"))
        assertEquals("key1", tracker.keyFor(1))
        assertEquals(1, tracker.onRemoved("key1"))
    }

    @Test
    fun forwardedIdsAreTheActiveForwardedNotifications() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.onForwarded(KEY_B, 2, PACKAGE, 200)
        tracker.markKnown(KEY_C, 300)
        tracker.onRemoved(KEY_B)

        assertEquals(setOf(1), tracker.forwardedIds())
    }

    @Test
    fun resetForgetsEverything() {
        tracker.onForwarded(KEY_A, 1, PACKAGE, 100)
        tracker.markKnown(KEY_B, 200)

        tracker.reset()

        assertTrue(tracker.isEmpty())
        assertNull(tracker.packageFor(1))
    }

    private companion object {
        const val PACKAGE = "com.example.chat"
        const val KEY_A = "0|com.example.chat|1|null|10123"
        const val KEY_B = "0|com.example.chat|2|null|10123"
        const val KEY_C = "0|com.example.chat|3|null|10123"
        const val KEY_D = "0|com.example.chat|4|null|10123"
    }
}
