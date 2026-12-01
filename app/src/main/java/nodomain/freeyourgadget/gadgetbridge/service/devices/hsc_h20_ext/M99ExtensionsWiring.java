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

/**
 * [OSSERVAZIONE] Holder statico del wiring M99: installato esplicitamente, nessun client creato
 * a boot o a install-time. I callback del listener usano {@link #instance()}.
 */
public final class M99ExtensionsWiring {
    private static volatile M99ExtensionsWiringManager instance;

    private M99ExtensionsWiring() {
    }

    /** [OSSERVAZIONE] Installa il manager di wiring; non crea ne' connette alcun client. */
    public static void install(final M99ExtensionsWiringManager manager) {
        instance = manager;
    }

    /** [OSSERVAZIONE] @throws IllegalStateException se il wiring non e' stato installato. */
    public static M99ExtensionsWiringManager instance() {
        final M99ExtensionsWiringManager current = instance;
        if (current == null) {
            throw new IllegalStateException("M99 wiring not installed");
        }
        return current;
    }

    /** [OSSERVAZIONE] Usato solo dai test per azzerare lo stato statico. */
    static void clearForTest() {
        instance = null;
    }
}
