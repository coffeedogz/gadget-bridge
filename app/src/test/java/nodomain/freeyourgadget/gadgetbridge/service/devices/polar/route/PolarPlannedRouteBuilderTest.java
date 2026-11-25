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

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRouteProto;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxFile;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxTrack;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxTrackPoint;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxTrackSegment;

/**
 * Tests for the GPX to {@code PROUTE2.BPB} conversion.
 *
 * <p>The expectations encode what a real Polar Flow route file looked like on the wire (see
 * {@code polar/route.proto}): longitude in position field 1, no distance or index on the first
 * waypoint, index counting in steps of 1000, name capped at 46 bytes of UTF-8.
 */
public class PolarPlannedRouteBuilderTest extends TestBase {

    /** 2026-08-03T08:59:43.399Z — the instant stamped on the captured route. */
    private static final long CAPTURE_MILLIS = 1785747583_399L;

    private static GpxTrackPoint point(final double lon, final double lat, final double alt) {
        return new GpxTrackPoint(lon, lat, alt, new Date(CAPTURE_MILLIS));
    }

    private static GpxFile gpxOf(final String name, final GpxTrackPoint... points) {
        final GpxTrackSegment segment = new GpxTrackSegment(new ArrayList<>(Arrays.asList(points)), new ArrayList<>());
        final GpxTrack track = new GpxTrack(name, null, List.of(segment));
        return new GpxFile.Builder().withName(name).withTrack(track).build();
    }

    /** The first two points of the captured GR5 route, plus a third to give it length. */
    private static GpxFile alpineGpx() {
        return gpxOf("GR5",
                point(6.804675, 46.394219, 376.25965),
                point(6.801096, 46.390599, 431.92471),
                point(6.800920, 46.386074, 523.68264));
    }

    private static PolarRouteProto.PbPlannedRoute parse(final byte[] bytes) throws Exception {
        return PolarRouteProto.PbPlannedRoute.parseFrom(bytes);
    }

    @Test
    public void cumulativeDistanceMatchesTheCapturedRoute() throws Exception {
        // In the captured file the second waypoint sat at 487.204 m from the start. Our own
        // great-circle computation should land on the same figure within a metre.
        final PolarRouteProto.PbPlannedRoute route = parse(
                PolarPlannedRouteBuilder.build(alpineGpx(), "GR5", CAPTURE_MILLIS));

        Assert.assertEquals(487.204, route.getRoute().getWaypoints(1).getDistance(), 1.0);
    }
}
