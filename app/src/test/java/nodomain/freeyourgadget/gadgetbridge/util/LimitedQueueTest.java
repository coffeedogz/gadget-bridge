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
package nodomain.freeyourgadget.gadgetbridge.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/// On Robolectric, as the queue holds android.util.Pair, which is only a stub on the plain JVM
public class LimitedQueueTest extends TestBase {
    @Test
    public void putMovesAnIdHeldAlreadyToTheEnd() {
        final LimitedQueue<Integer, String> queue = new LimitedQueue<>(2);
        queue.put(1, "one");
        queue.put(2, "two");
        queue.put(1, "one again");
        queue.put(3, "three");

        assertEquals("one again", queue.lookup(1));
        assertNull(queue.lookup(2));
        assertEquals("three", queue.lookup(3));
    }

    @Test
    public void addKeepsTheOldestEntryForAnId() {
        final LimitedQueue<Integer, String> queue = new LimitedQueue<>(4);
        queue.add(1, "first");
        queue.add(1, "second");

        assertEquals("first", queue.lookup(1));
    }

    @Test
    public void putReplacesTheEntryForAnId() {
        final LimitedQueue<Integer, String> queue = new LimitedQueue<>(4);
        queue.put(1, "first");
        queue.put(1, "second");

        assertEquals("second", queue.lookup(1));

        queue.remove(1);
        assertNull("no older entry is left behind", queue.lookup(1));
    }

    @Test
    public void putOfAnIdHeldAlreadyDoesNotPushOutOthers() {
        final LimitedQueue<Integer, String> queue = new LimitedQueue<>(2);
        queue.put(1, "one");
        queue.put(2, "two");
        queue.put(2, "two again");

        assertEquals("one", queue.lookup(1));
        assertEquals("two again", queue.lookup(2));
    }

    @Test
    public void putKeepsTheLimit() {
        final LimitedQueue<Integer, String> queue = new LimitedQueue<>(2);
        queue.put(1, "one");
        queue.put(2, "two");
        queue.put(3, "three");

        assertNull(queue.lookup(1));
        assertEquals("two", queue.lookup(2));
        assertEquals("three", queue.lookup(3));
    }
}
