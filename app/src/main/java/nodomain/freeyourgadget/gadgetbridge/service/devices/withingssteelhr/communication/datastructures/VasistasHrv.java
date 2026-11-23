package nodomain.freeyourgadget.gadgetbridge.service.devices.withingssteelhr.communication.datastructures;

import java.nio.ByteBuffer;

/**
 * Vasistas heart-rate-variability data structure (TLV type 0x09D8 = 2520).
 *
 * <p>The watch never sends this unless vasistas type 11 is requested. On the ScanWatch 2 the
 * feature is documented as overnight-only, so records appear in the morning sync rather than
 * during the day.
 *
 * <p>Wire format: six payload bytes, one record per minute.
 *
 * <pre>
 *   u8   heart rate in bpm
 *   u16  SDNN in milliseconds
 *   u16  RMSSD in milliseconds
 *   u8   unknown, commonly 100 and 0, other values seen
 * </pre>
 *
 * <p>The first byte is the heart rate the variability was measured at. This is inferred rather
 * than documented: the values track the per-minute heart rate and move inversely with SDNN and
 * RMSSD, as a rate should. The last byte has no known meaning and is only preserved for logging.
 *
 * <p>A zero RMSSD means "no usable measurement" and occurs often enough to be worth filtering.
 */
public class VasistasHrv extends WithingsStructure {
    private int heartRate;
    private int sdnn;
    private int rmssd;
    private int unknownTrailingByte;

    /**
     * Returns the heart rate in bpm the variability was measured at, or 0 if absent.
     */
    public int getHeartRate() {
        return heartRate;
    }

    /**
     * Returns SDNN, the standard deviation of beat-to-beat intervals, in milliseconds.
     */
    public int getSdnn() {
        return sdnn;
    }

    /**
     * Returns RMSSD, the root mean square of successive differences, in milliseconds.
     */
    public int getRmssd() {
        return rmssd;
    }

    /**
     * Returns the trailing byte, whose meaning is unknown. Kept so it is available for logging and
     * for anyone investigating it later.
     */
    public int getUnknownTrailingByte() {
        return unknownTrailingByte;
    }

    /**
     * Returns true if the record carries a usable measurement.
     */
    public boolean isValid() {
        return rmssd > 0;
    }

    @Override
    public short getLength() {
        return 10; // 4 byte TLV header + 1 heart rate + 2 SDNN + 2 RMSSD + 1 unknown
    }

    @Override
    protected void fillinTypeSpecificData(final ByteBuffer buffer) {
        buffer.put((byte) heartRate);
        buffer.putShort((short) sdnn);
        buffer.putShort((short) rmssd);
        buffer.put((byte) unknownTrailingByte);
    }

    @Override
    protected void fillFromRawDataAsBuffer(final ByteBuffer rawDataBuffer) {
        if (rawDataBuffer.remaining() >= 1) {
            heartRate = rawDataBuffer.get() & 0xff;
        }
        if (rawDataBuffer.remaining() >= 2) {
            sdnn = rawDataBuffer.getShort() & 0xFFFF;
        }
        if (rawDataBuffer.remaining() >= 2) {
            rmssd = rawDataBuffer.getShort() & 0xFFFF;
        }
        if (rawDataBuffer.remaining() >= 1) {
            unknownTrailingByte = rawDataBuffer.get() & 0xff;
        }
    }

    @Override
    public short getType() {
        return WithingsStructureType.VASISTAS_HRV;
    }
}
