/*  Copyright (C) 2024-2025 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route;

import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRouteProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.PolarProtoTime;

/**
 * Builds the favourite entry that makes an imported route visible on the watch.
 *
 * <p>Writing {@code PROUTE2.BPB} alone puts the route on the device but nothing refers to it, so it
 * appears nowhere. Polar Flow writes {@code /U/0/FAV/<n>/ID.BPB} and {@code TST.BPB} in the same
 * archive; the latter carries the display name and points at the route through the numeric id the
 * route file holds.
 *
 * <p>The field layout comes from a capture — re-encoding both captured files from these definitions
 * reproduces them byte for byte. The constant in {@link #CONTENT_KIND_ROUTE} is observed, not
 * understood.
 */
public final class PolarFavouriteBuilder {

    public static final int CONTENT_KIND_ROUTE = 3;

    private PolarFavouriteBuilder() {
    }

    public static byte[] buildId(final int favouriteId, final long nowMillis) {
        final PolarTypesProto.PbSystemDateTime now = PolarProtoTime.systemDateTime(nowMillis);
        return PolarRouteProto.PbFavouriteId.newBuilder()
                .setId(favouriteId)
                .setCreated(now)
                .setModified(now)
                .build()
                .toByteArray();
    }

    public static byte[] buildTarget(final String name, final int routeId) {
        final String shortName = PolarPlannedRouteBuilder.truncateUtf8(
                name, PolarPlannedRouteBuilder.MAX_NAME_BYTES);
        return PolarRouteProto.PbFavouriteTarget.newBuilder()
                .setName(PolarTypesProto.PbOneLineText.newBuilder().setText(shortName))
                .setContent(PolarRouteProto.PbFavouriteContent.newBuilder()
                        .setKind(CONTENT_KIND_ROUTE)
                        .setUnknown4("")
                        .setTarget(PolarTypesProto.PbTrainingSessionTargetId.newBuilder()
                                .setValue(routeId)))
                .setUnknown7(0)
                .build()
                .toByteArray();
    }

    public static int favouriteIdFor(final String routeUuid) {
        return ((routeUuid.hashCode() ^ 0x5A5A5A5A) & 0x7FFFFFFF) | 1;
    }
}
