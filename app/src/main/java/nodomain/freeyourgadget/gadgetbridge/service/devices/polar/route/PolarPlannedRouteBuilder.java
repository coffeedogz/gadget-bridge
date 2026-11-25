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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRouteProto;
import nodomain.freeyourgadget.gadgetbridge.model.GPSCoordinate;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxFile;
import nodomain.freeyourgadget.gadgetbridge.util.gpx.model.GpxTrackPoint;

/**
 * Converts a parsed GPX file into the {@code PROUTE2.BPB} payload a Polar watch expects under
 * {@code /U/0/ROUTES/<n>/}.
 *
 * <p>Modelled on a real route file captured off Polar Flow (see {@code polar/route.proto}), so
 * the output mirrors what the official app produces for a GPX import: same field set, same
 * {@code "FLOW_FILE_IMPORT"} origin tag, same 46-byte name truncation, same
 * first-waypoint-omits-distance pattern.
 */
public class PolarPlannedRouteBuilder {
    private static final Logger LOG = LoggerFactory.getLogger(PolarPlannedRouteBuilder.class);

    public static final String ORIGIN_FILE_IMPORT = "FLOW_FILE_IMPORT";
    public static final String FORMAT_VERSION = "1.0";
    public static final int MAX_NAME_BYTES = 46;

    public static final int MAX_WAYPOINTS = 10_000;

    private PolarPlannedRouteBuilder() {
    }

    /**
     * Build the {@code PROUTE2.BPB} contents for a GPX file.
     *
     * @param gpxFile     the parsed GPX
     * @param routeName   name to show on the watch; if blank, the GPX's own name is used
     * @param nowMillis   timestamp to stamp the route with (creation and modification)
     * @return serialized {@code PbPlannedRoute}
     * @throws IllegalArgumentException if the GPX carries no usable track point
     */
    public static byte[] build(final GpxFile gpxFile, final String routeName, final long nowMillis) {
        return build(gpxFile, routeName, nowMillis, UUID.randomUUID().toString());
    }

    public static byte[] build(final GpxFile gpxFile, final String routeName, final long nowMillis,
                               final String routeUuid) {
        final List<GpxTrackPoint> points = decimate(usablePoints(gpxFile));
        if (points.isEmpty()) {
            throw new IllegalArgumentException("GPX file contains no usable track points");
        }

        final String name = truncateUtf8(
                (routeName != null && !routeName.trim().isEmpty()) ? routeName : nameOf(gpxFile),
                MAX_NAME_BYTES);

        final PolarRouteProto.PbRoute.Builder route = PolarRouteProto.PbRoute.newBuilder()
                .setName(name)
                .setOrigin(ORIGIN_FILE_IMPORT)
                .setImportUuid(UUID.randomUUID().toString())
                .setVersion(FORMAT_VERSION);

        double cumulative = 0;
        GpxTrackPoint previous = null;
        for (int i = 0; i < points.size(); i++) {
            final GpxTrackPoint point = points.get(i);

            final PolarRouteProto.PbRoutePosition.Builder position =
                    PolarRouteProto.PbRoutePosition.newBuilder()
                            .setLongitude(point.getLongitude())
                            .setLatitude(point.getLatitude());
            if (point.hasAltitude()) {
                position.setAltitude(point.getAltitude());
            }

            final PolarRouteProto.PbRouteWaypoint.Builder waypoint =
                    PolarRouteProto.PbRouteWaypoint.newBuilder().setPosition(position);

            if (previous != null) {
                cumulative += haversineMetres(previous, point);
                waypoint.setDistance(cumulative);
                waypoint.setIndex(i * 1000);
            }

            route.addWaypoints(waypoint);
            previous = point;
        }
        route.setTotalDistance(cumulative);

        final PolarRouteProto.PbRouteTimestamp timestamp = PolarRouteProto.PbRouteTimestamp.newBuilder()
                .setSeconds(nowMillis / 1000L)
                .setNanos((int) ((nowMillis % 1000L) * 1_000_000L))
                .build();

        final PolarRouteProto.PbPlannedRoute planned = PolarRouteProto.PbPlannedRoute.newBuilder()
                .setRouteUuid(routeUuid)
                .setUnknown3("")
                .setRoute(route)
                .setCreated(timestamp)
                .setModified(timestamp)
                .setRouteId(routeIdFor(routeUuid))
                .build();

        final byte[] encoded = planned.toByteArray();
        LOG.info("Built Polar route \"{}\": {} waypoints, {} m, {} bytes",
                name, points.size(), Math.round(cumulative), encoded.length);
        describeShape(points, cumulative);
        return encoded;
    }

    private static void describeShape(final List<GpxTrackPoint> points, final double cumulative) {
        final GpxTrackPoint first = points.get(0);
        final GpxTrackPoint last = points.get(points.size() - 1);
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        for (final GpxTrackPoint point : points) {
            minLat = Math.min(minLat, point.getLatitude());
            maxLat = Math.max(maxLat, point.getLatitude());
            minLon = Math.min(minLon, point.getLongitude());
            maxLon = Math.max(maxLon, point.getLongitude());
        }
        final double asTheCrowFlies = haversineMetres(first, last);
        final double straightness = straightness(points, cumulative);

        LOG.info("Route shape: {} m along the points, {} m from end to end (straightness {}), "
                        + "spacing {} m, bounds lat {}..{} lon {}..{}",
                Math.round(cumulative), Math.round(asTheCrowFlies),
                String.format(Locale.ROOT, "%.3f", straightness),
                Math.round(cumulative / Math.max(1, points.size() - 1)),
                String.format(Locale.ROOT, "%.5f", minLat),
                String.format(Locale.ROOT, "%.5f", maxLat),
                String.format(Locale.ROOT, "%.5f", minLon),
                String.format(Locale.ROOT, "%.5f", maxLon));
        if (straightness > 0.99) {
            LOG.warn("This GPX is itself a straight line end to end — the watch has nothing to bend. "
                    + "A route drawn straight is the file, not the import.");
        }
    }

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    static double haversineMetres(final GPSCoordinate from, final GPSCoordinate to) {
        final double lat1 = Math.toRadians(from.getLatitude());
        final double lat2 = Math.toRadians(to.getLatitude());
        final double dLat = lat2 - lat1;
        final double dLon = Math.toRadians(to.getLongitude() - from.getLongitude());

        final double sinLat = Math.sin(dLat / 2);
        final double sinLon = Math.sin(dLon / 2);
        final double a = sinLat * sinLat + Math.cos(lat1) * Math.cos(lat2) * sinLon * sinLon;
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    static double straightness(final List<GpxTrackPoint> points, final double cumulative) {
        if (points.size() < 2 || cumulative <= 0) {
            return 1;
        }
        return haversineMetres(points.get(0), points.get(points.size() - 1)) / cumulative;
    }

    private static List<GpxTrackPoint> usablePoints(final GpxFile gpxFile) {
        final List<GpxTrackPoint> out = new ArrayList<>();
        if (gpxFile == null) {
            return out;
        }
        for (final GpxTrackPoint point : gpxFile.getPoints()) {
            if (point.getLatitude() == 0d && point.getLongitude() == 0d) {
                continue;
            }
            out.add(point);
        }
        return out;
    }

    private static List<GpxTrackPoint> decimate(final List<GpxTrackPoint> points) {
        if (points.size() <= MAX_WAYPOINTS) {
            return points;
        }
        LOG.warn("GPX has {} points, decimating to {} — the route geometry will be simplified",
                points.size(), MAX_WAYPOINTS);

        final List<GpxTrackPoint> out = new ArrayList<>(MAX_WAYPOINTS);
        final double step = (points.size() - 1) / (double) (MAX_WAYPOINTS - 1);
        for (int i = 0; i < MAX_WAYPOINTS - 1; i++) {
            out.add(points.get((int) Math.round(i * step)));
        }
        out.add(points.get(points.size() - 1));
        return out;
    }

    private static String nameOf(final GpxFile gpxFile) {
        if (gpxFile == null) {
            return "Route";
        }
        if (gpxFile.getName() != null && !gpxFile.getName().trim().isEmpty()) {
            return gpxFile.getName();
        }
        return "Route";
    }

    static String truncateUtf8(final String value, final int maxBytes) {
        if (value == null) {
            return "";
        }
        final byte[] raw = value.getBytes(StandardCharsets.UTF_8);
        if (raw.length <= maxBytes) {
            return value;
        }

        final CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder();
        final ByteBuffer out = ByteBuffer.allocate(maxBytes);
        final CharBuffer in = CharBuffer.wrap(value);
        final CoderResult result = encoder.encode(in, out, true);
        if (result.isError()) {
            try {
                result.throwException();
            } catch (final CharacterCodingException e) {
                LOG.warn("Could not encode route name, falling back to a plain truncation", e);
                return value.substring(0, Math.min(value.length(), maxBytes));
            }
        }
        return value.substring(0, in.position());
    }

    public static int routeIdFor(final String routeUuid) {
        return routeUuid.hashCode() & 0x7FFFFFFF;
    }
}
