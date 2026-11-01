package nodomain.freeyourgadget.gadgetbridge.devices.polar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Optional;

import de.greenrobot.dao.AbstractDao;
import de.greenrobot.dao.Property;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.PolarPftpActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.PolarPftpActivitySampleDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;

public class PolarPftpActivitySampleProvider extends AbstractSampleProvider<PolarPftpActivitySample> {
    private static final float FULL_INTENSITY_STEPS_PER_MINUTE = 100f;

    public PolarPftpActivitySampleProvider(GBDevice device, DaoSession session) {
        super(device, session);
    }

    @Override
    public AbstractDao<PolarPftpActivitySample, ?> getSampleDao() {
        return getSession().getPolarPftpActivitySampleDao();
    }

    @Nullable
    @Override
    protected Property getRawKindSampleProperty() {
        return PolarPftpActivitySampleDao.Properties.RawKind;
    }

    @NonNull
    @Override
    protected Property getTimestampSampleProperty() {
        return PolarPftpActivitySampleDao.Properties.Timestamp;
    }

    @NonNull
    @Override
    protected Property getDeviceIdentifierSampleProperty() {
        return PolarPftpActivitySampleDao.Properties.DeviceId;
    }

    @Override
    public ActivityKind normalizeType(int rawType) {
        return ActivityKind.fromCode(rawType);
    }

    @Override
    public int toRawActivityKind(ActivityKind activityKind) {
        return activityKind.getCode();
    }

    @Override
    public float normalizeIntensity(int rawIntensity) {
        // Steps per minute; brisk walking is about 100, so that fills the bar
        return Math.max(0f, Math.min(rawIntensity / FULL_INTENSITY_STEPS_PER_MINUTE, 1f));
    }

    /**
     * Factory method to creates an empty sample of the correct type for this sample provider
     *
     * @return the newly created "empty" sample
     */
    @Override
    public PolarPftpActivitySample createActivitySample() {
        return new PolarPftpActivitySample();
    }

    @Override
    protected List<PolarPftpActivitySample> getGBActivitySamples(final int timestamp_from, final int timestamp_to) {
        final List<PolarPftpActivitySample> samples = super.getGBActivitySamples(timestamp_from, timestamp_to);
        overlaySleep(new PolarPftpSleepSessionProvider(getDevice(), getSession()), samples, timestamp_from, timestamp_to);
        return samples;
    }

    public Optional<PolarPftpActivitySample> getSampleForTimestamp(int timestamp) {
        List<PolarPftpActivitySample> foundSamples = this.getGBActivitySamples(timestamp, timestamp);
        if (foundSamples.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(foundSamples.get(0));
    }
}
