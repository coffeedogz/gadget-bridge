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
package nodomain.freeyourgadget.gadgetbridge.service.devices.withingssteelhr.communication.datastructures;

import java.nio.ByteBuffer;

/**
 * Vasistas body temperature data structure (TLV type 0x09C6 = 2502).
 *
 * <p>The watch never sends this unless vasistas type 10 is requested.
 *
 * <p>Wire format, as far as it is known: one padding byte, one attribute byte, then a 32-bit
 * signed temperature scaled by 1000. Attribute {@link #ATTRIBUTE_BASELINE} marks the baseline
 * record the watch derives rather than a measurement, so it must be skipped.
 *
 * <p>The attribute byte takes the value 1 or 2 in practice; what distinguishes them is unknown, and
 * both are treated as measurements. Attribute 5 marks the baseline record.
 */
public class VasistasTemperature extends WithingsStructure {
    /** Attribute byte value marking a baseline record rather than a measurement. */
    public static final int ATTRIBUTE_BASELINE = 5;

    /** This is just to catch a broken decode, not to filter out a potentially valid human temp reading. */
    private static final double MIN_VALID_CELSIUS = 10.0;
    /** Above this, in degrees Celsius, the decoded value is treated as garbage. */
    private static final double MAX_VALID_CELSIUS = 45.0;

    private int attribute;
    private int millisCelsius;

    public int getAttribute() {
        return attribute;
    }

    /**
     * Returns the temperature in degrees Celsius.
     */
    public float getCelsius() {
        return millisCelsius / 1000f;
    }

    /**
     * Returns true if this record is a measurement rather than a baseline record, and the value
     * falls inside the physiological range a wrist sensor can plausibly report.
     */
    public boolean isValid() {
        if (attribute == ATTRIBUTE_BASELINE) {
            return false;
        }
        final float celsius = getCelsius();
        return celsius >= MIN_VALID_CELSIUS && celsius <= MAX_VALID_CELSIUS;
    }

    @Override
    public short getLength() {
        return 10; // 4 byte TLV header + 1 padding + 1 attribute + 4 byte value
    }

    @Override
    protected void fillinTypeSpecificData(final ByteBuffer buffer) {
        buffer.put((byte) 0);
        buffer.put((byte) attribute);
        buffer.putInt(millisCelsius);
    }

    @Override
    protected void fillFromRawDataAsBuffer(final ByteBuffer rawDataBuffer) {
        if (rawDataBuffer.remaining() >= 2) {
            rawDataBuffer.get(); // padding
            attribute = rawDataBuffer.get() & 0xff;
        }
        if (rawDataBuffer.remaining() >= 4) {
            millisCelsius = rawDataBuffer.getInt();
        } else if (rawDataBuffer.remaining() >= 2) {
            millisCelsius = rawDataBuffer.getShort();
        }
    }

    @Override
    public short getType() {
        return WithingsStructureType.VASISTAS_TEMPERATURE;
    }
}
