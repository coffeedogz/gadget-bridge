package nodomain.freeyourgadget.gadgetbridge.entities;

/**
 * The watch records steps, not an intensity. The steps of a minute stand in for the intensity,
 * which is not stored. The kind is stored: activity for a minute with data, not worn when the
 * watch classed the minute as off the wrist; the sample provider lays the sleep the watch
 * detected over that.
 */
public abstract class AbstractPolarPftpActivitySample extends AbstractActivitySample {
    private int rawIntensity = NOT_MEASURED;
    private boolean intensityOverridden;

    @Override
    public abstract int getSteps();

    @Override
    public int getRawIntensity() {
        return intensityOverridden ? rawIntensity : getSteps();
    }

    @Override
    public void setRawIntensity(final int intensity) {
        rawIntensity = intensity;
        intensityOverridden = true;
    }
}
