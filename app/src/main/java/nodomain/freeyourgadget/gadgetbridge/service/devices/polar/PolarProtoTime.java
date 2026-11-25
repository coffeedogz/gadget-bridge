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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;


/**
 * Converts between instants and Polar's {@code PbSystemDateTime}.
 *
 * <p>A {@code PbSystemDateTime} is in UTC. Polar's SDK reads and writes it that way
 * ({@code PolarTimeUtils}), and the watch's own files agree: a workout starting at 11:23:26 local
 * time (UTC+2, as its {@code PbLocalDateTime} states) has its first GPS fix stamped 09:24:14. Read
 * in the phone's zone, every track came out two hours early in summer. Polar Flow's favourites are
 * UTC too.
 *
 * <p>The one exception found is the weather: Flow writes {@code forecast_time} as the phone's wall
 * clock (23:13 in a capture taken at 23:13 local time). {@link #wallClockDateTime} is for that.
 */
public final class PolarProtoTime {

    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private PolarProtoTime() {
    }

    public static PolarTypesProto.PbSystemDateTime systemDateTime(final long millis) {
        return systemDateTime(millis, false);
    }

    public static PolarTypesProto.PbSystemDateTime systemDateTime(final long millis, final boolean trusted) {
        return build(Calendar.getInstance(UTC, Locale.ROOT), millis, trusted);
    }

    public static PolarTypesProto.PbSystemDateTime wallClockDateTime(final long millis, final boolean trusted) {
        return build(Calendar.getInstance(Locale.ROOT), millis, trusted);
    }

    private static PolarTypesProto.PbSystemDateTime build(final Calendar cal, final long millis,
                                                final boolean trusted) {
        cal.setTimeInMillis(millis);
        return PolarTypesProto.PbSystemDateTime.newBuilder()
                .setDate(PolarTypesProto.PbDate.newBuilder()
                        .setYear(cal.get(Calendar.YEAR))
                        .setMonth(cal.get(Calendar.MONTH) + 1)
                        .setDay(cal.get(Calendar.DAY_OF_MONTH)))
                .setTime(PolarTypesProto.PbTime.newBuilder()
                        .setHour(cal.get(Calendar.HOUR_OF_DAY))
                        .setMinute(cal.get(Calendar.MINUTE))
                        .setSeconds(cal.get(Calendar.SECOND))
                        .setMillis(cal.get(Calendar.MILLISECOND)))
                .setTrusted(trusted)
                .build();
    }

    public static long toMillis(final PolarTypesProto.PbSystemDateTime dateTime) {
        final Calendar cal = Calendar.getInstance(UTC, Locale.ROOT);
        cal.clear();
        cal.set(dateTime.getDate().getYear(),
                dateTime.getDate().getMonth() - 1,
                dateTime.getDate().getDay(),
                dateTime.getTime().getHour(),
                dateTime.getTime().getMinute(),
                dateTime.getTime().getSeconds());
        cal.set(Calendar.MILLISECOND, dateTime.getTime().getMillis());
        return cal.getTimeInMillis();
    }
}
