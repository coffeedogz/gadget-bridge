/*  Copyright (C) 2026 Freeyourgadget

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl.Event;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** [OSSERVAZIONE] Ordinale non valido => nessun evento e nessuna eccezione. */
public class M99ExtensionsMusicCommandHandlerTest {
    @Test
    public void invalidOrdinalDoesNotEmitEvent() {
        final List<Event> seen = new ArrayList<>();
        new M99ExtensionsMusicCommandHandler(seen::add).onCommand(new byte[]{99});
        assertTrue(seen.isEmpty());
        new M99ExtensionsMusicCommandHandler(seen::add).onCommand(new byte[]{3});
        assertEquals(Collections.singletonList(Event.PLAYPAUSE), seen);
    }
}
