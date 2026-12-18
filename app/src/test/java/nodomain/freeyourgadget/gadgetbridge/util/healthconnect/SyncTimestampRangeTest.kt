package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.XiaomiDailySummarySampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiManualSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.watches.MiBand8Coordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState
import nodomain.freeyourgadget.gadgetbridge.entities.XiaomiDailySummarySample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.util.Date

/**
 * The orchestrator skips a data type whose range does not satisfy start < end. These tests pin the
 * ranges resolved by [HealthConnectSyncRange] for resting heart rate and metrics.
 */
class SyncTimestampRangeTest : TestBase() {
    private val coordinator = MiBand8Coordinator()
    private val dataType = HealthConnectDataType.RESTING_HEART_RATE
    private val sampleMillis = 1_780_000_000_000L

    private lateinit var device: GBDevice

    @Before
    fun setUpDevice() {
        device = createDummyGDevice("00:00:00:00:00:41")
        DBHelper.getDevice(device, daoSession)
        XiaomiDailySummarySampleProvider(device, daoSession).persistSamples(
            listOf(XiaomiDailySummarySample().apply {
                timestamp = sampleMillis
                steps = 1000
                hrResting = 58
            }),
            context
        )
    }

    private fun range(): SyncRange = runBlocking {
        val resolution = resolve(device, dataType)
        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        (resolution as SyncRangeResolution.Available).range
    }

    private fun resolveWithBounds(
        bounds: SampleTimestampBounds?,
        initialSyncStartEpochSecond: Long? = null,
        cursor: Instant? = null,
        now: Instant = Instant.ofEpochMilli(sampleMillis + 1_000)
    ): SyncRangeResolution = runBlocking {
        val settings = TestHealthConnectSettings().apply {
            initialSyncStart = initialSyncStartEpochSecond
        }
        val stateRepository = TestHealthConnectSyncStateRepository()
        if (cursor != null) {
            stateRepository.commitProgress(device, dataType, cursor)
        }
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun timestampBounds(
                coordinator: nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator,
                device: GBDevice,
                dataType: HealthConnectDataType,
                now: Instant
            ): SampleTimestampBounds? = bounds
        }
        HealthConnectSyncRange.getSyncTimestampRange(
            device,
            coordinator,
            dataType,
            sampleReader,
            stateRepository,
            settings,
            now
        )
    }

    private fun resolve(
        targetDevice: GBDevice,
        targetDataType: HealthConnectDataType
    ): SyncRangeResolution = runBlocking {
        dbHandler?.close()
        dbHandler = null
        val services = androidHealthConnectSyncServices(context)
        HealthConnectSyncRange.getSyncTimestampRange(
            targetDevice,
            coordinator,
            targetDataType,
            services.sampleReader,
            DatabaseHealthConnectSyncStateRepository(),
            services.userSettings,
            Instant.ofEpochMilli(sampleMillis + 1_000)
        )
    }

    @Test
    fun missingSampleStartIsDistinguishedFromMissingEnd() {
        val now = Instant.ofEpochMilli(sampleMillis)

        assertEquals(SyncRangeResolution.MissingStart, resolveWithBounds(SampleTimestampBounds(null, now)))
        assertEquals(SyncRangeResolution.MissingEnd, resolveWithBounds(SampleTimestampBounds(now, null)))
    }

    @Test
    fun unavailableSampleBoundsHaveAnExplicitResolution() {
        assertEquals(SyncRangeResolution.DataUnavailable, resolveWithBounds(null))
    }

    @Test
    fun `given ancient custom start when resolving sync range then start is clamped to supported sample floor`() {
        val earliestSupportedSample = Instant.ofEpochSecond(HealthConnectSyncRange.MIN_VALID_SAMPLE_SECONDS)
        val latestSample = Instant.ofEpochMilli(sampleMillis)
        val resolution = resolveWithBounds(
            SampleTimestampBounds(earliestSupportedSample.plusSeconds(1), latestSample),
            Instant.parse("1900-01-01T00:00:00Z").epochSecond
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        assertEquals(earliestSupportedSample, (resolution as SyncRangeResolution.Available).range.startExclusive)
    }

    @Test
    fun singleSampleWithoutSyncState_givesANonEmptyRange() {
        val start = range().startExclusive
        val end = range().endInclusive
        assertEquals(Instant.ofEpochMilli(sampleMillis), end)
        assertTrue("start $start must precede end $end", start.isBefore(end))
    }

    @Test
    fun workoutBoundsIgnorePre2015Timestamps() = runBlocking {
        val deviceId = DBHelper.getDevice(device, daoSession).id!!
        val invalidTimestamp = Date(1_000_000L)
        daoSession.baseActivitySummaryDao.insert(BaseActivitySummary().apply {
            this.deviceId = deviceId
            startTime = invalidTimestamp
            endTime = invalidTimestamp
        })
        dbHandler?.close()
        dbHandler = null

        val bounds = androidHealthConnectSyncServices(context).sampleReader.timestampBounds(
            coordinator,
            device,
            HealthConnectDataType.WORKOUTS,
            Instant.now()
        )

        assertEquals(SampleTimestampBounds(null, null), bounds)
    }

    @Test
    fun legacySecondsCursor_convertsToMillis() {
        assertEquals(sampleMillis, SyncCursorCodec.toEpochMillis(sampleMillis / 1000))
    }

    @Test
    fun millisecondCursor_isUnchanged() {
        assertEquals(sampleMillis, SyncCursorCodec.toEpochMillis(sampleMillis))
    }

    @Test
    fun cursorRoundTrip_keepsMilliseconds() {
        val cursor = Instant.ofEpochMilli(sampleMillis + 700L)
        val roundTripped = Instant.ofEpochMilli(
            SyncCursorCodec.toEpochMillis(SyncCursorCodec.toStored(cursor))
        )
        assertEquals(cursor, roundTripped)
    }

    @Test
    fun legacyCursorThreshold_classifiesSecondsAndMillis() {
        assertEquals(99_999_999_999L * 1000L, SyncCursorCodec.toEpochMillis(99_999_999_999L))
        assertEquals(100_000_000_000L, SyncCursorCodec.toEpochMillis(100_000_000_000L))
    }

    @Test
    fun millisecondCursorRow_isReadAsMilliseconds() {
        val deviceId = DBHelper.getDevice(device, daoSession).id!!
        val cursor = Instant.ofEpochMilli(sampleMillis + 700L)
        daoSession.healthConnectSyncStateDao.insertOrReplace(
            HealthConnectSyncState(deviceId, dataType.name, cursor.toEpochMilli())
        )
        assertEquals(cursor, range().startExclusive)
    }

    @Test
    fun singleSampleAlreadySynced_givesALookBackReplayRange() {
        val cursor = Instant.ofEpochMilli(sampleMillis)
        val deviceId = DBHelper.getDevice(device, daoSession).id!!
        daoSession.healthConnectSyncStateDao.insertOrReplace(
            HealthConnectSyncState(deviceId, dataType.name, sampleMillis / 1000)
        )

        val range = range()
        assertEquals(cursor, range.startExclusive)
        assertEquals(cursor.plusNanos(1), range.endInclusive)
        assertTrue(range.replayLookback)
        assertTrue(range.isLookBackOnly)
    }

    @Test
    fun `given late sample within look-back and no newer data when resolving range then a replay slice is available`() {
        val cursor = Instant.ofEpochMilli(sampleMillis)
        val latestSample = cursor.minusSeconds(30 * 60L)
        val resolution = resolveWithBounds(
            bounds = SampleTimestampBounds(latestSample, latestSample),
            cursor = cursor
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        val range = (resolution as SyncRangeResolution.Available).range
        assertEquals(cursor, range.startExclusive)
        assertEquals(cursor.plusNanos(1), range.endInclusive)
        assertTrue(range.replayLookback)
        assertTrue(range.isLookBackOnly)
    }

    @Test
    fun `given latest sample at cursor and late sample within look-back when resolving range then a replay slice is available`() {
        val cursor = Instant.ofEpochMilli(sampleMillis)
        val resolution = resolveWithBounds(
            bounds = SampleTimestampBounds(cursor.minusSeconds(30 * 60L), cursor),
            cursor = cursor
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        val range = (resolution as SyncRangeResolution.Available).range
        assertEquals(cursor, range.startExclusive)
        assertEquals(cursor.plusNanos(1), range.endInclusive)
        assertTrue(range.replayLookback)
        assertTrue(range.isLookBackOnly)
    }

    @Test
    fun `cursor older than the look-back window does not replay stale data`() {
        val cursor = Instant.ofEpochMilli(sampleMillis)
        val resolution = resolveWithBounds(
            bounds = SampleTimestampBounds(cursor, cursor),
            cursor = cursor,
            now = cursor.plusSeconds(HealthConnectSyncRange.DEFAULT_QUERY_LOOK_BACK_SECONDS)
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        val range = (resolution as SyncRangeResolution.Available).range
        assertEquals(cursor, range.startExclusive)
        assertEquals(cursor, range.endInclusive)
        assertFalse(range.isLookBackOnly)
    }

    @Test
    fun `given configured initial start without a cursor when resolving range then look-back replay is disabled`() {
        val selectedStart = Instant.ofEpochSecond(sampleMillis / 1000 - 60)
        val latestSample = Instant.ofEpochMilli(sampleMillis)
        val resolution = resolveWithBounds(
            bounds = SampleTimestampBounds(selectedStart, latestSample),
            initialSyncStartEpochSecond = selectedStart.epochSecond + 1
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        val range = (resolution as SyncRangeResolution.Available).range
        assertEquals(selectedStart, range.startExclusive)
        assertFalse(range.replayLookback)
        assertFalse(range.isLookBackOnly)
    }

    @Test
    fun movingCursorDoesNotChangeInitialStartExclusive() {
        val firstSample = Instant.ofEpochMilli(sampleMillis - 24 * 60 * 60 * 1000L)
        val cursor = Instant.ofEpochMilli(sampleMillis)
        val resolution = resolveWithBounds(
            bounds = SampleTimestampBounds(firstSample, cursor),
            cursor = cursor
        )

        assertTrue("Expected available range, got $resolution", resolution is SyncRangeResolution.Available)
        val range = (resolution as SyncRangeResolution.Available).range
        assertEquals(cursor, range.startExclusive)
        assertEquals(firstSample.minusSeconds(1), range.initialStartExclusive)
    }

    @Test
    fun boneMassRange_usesOnlyBoneMassMetrics() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_BONE_MASS, 3.2)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis + 5_000
                        setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
                    }
                ),
                context
            )
        )

        val boneMassRange = resolve(
            device,
            HealthConnectDataType.BONE_MASS
        )

        assertTrue(boneMassRange is SyncRangeResolution.Available)
        val resolvedBoneMassRange = (boneMassRange as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), resolvedBoneMassRange.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), resolvedBoneMassRange.endInclusive)
    }

    @Test
    fun bodyFatRange_usesOnlyBodyFatMetrics() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_BODY_FAT, 21.5)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis + 5_000
                        setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
                    }
                ),
                context
            )
        )

        val bodyFatRange = resolve(
            device,
            HealthConnectDataType.BODY_FAT
        )

        assertTrue(bodyFatRange is SyncRangeResolution.Available)
        val resolvedBodyFatRange = (bodyFatRange as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), resolvedBodyFatRange.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), resolvedBodyFatRange.endInclusive)
    }

    @Test
    fun leanBodyMassRange_usesOnlyLeanBodyMassMetrics() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, 62.4)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis + 5_000
                        setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
                    }
                ),
                context
            )
        )

        val leanBodyMassRange = resolve(
            device,
            HealthConnectDataType.LEAN_BODY_MASS
        )

        assertTrue(leanBodyMassRange is SyncRangeResolution.Available)
        val resolvedLeanBodyMassRange = (leanBodyMassRange as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), resolvedLeanBodyMassRange.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), resolvedLeanBodyMassRange.endInclusive)
    }

    @Test
    fun genericMetricRange_ignoresSamplesBeforeMinimumValidTimestamp() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = 1_000L
                        setMetric(MetricSample.Metric.GENERIC_BONE_MASS, 3.2)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_BONE_MASS, 3.3)
                    }
                ),
                context
            )
        )

        val result = resolve(device, HealthConnectDataType.BONE_MASS)

        assertTrue("Expected available range, got $result", result is SyncRangeResolution.Available)
        val range = (result as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), range.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), range.endInclusive)
    }

    @Test
    fun timeSampleRange_ignoresSamplesBeforeMinimumValidTimestamp() {
        val provider = XiaomiManualSampleProvider(device, daoSession)
        assertTrue(
            provider.persistSamples(
                listOf(1_000L, sampleMillis).map { timestamp ->
                    provider.createSample().apply {
                        this.timestamp = timestamp
                        type = XiaomiManualSampleProvider.TYPE_SPO2
                        value = 97
                    }
                },
                context
            )
        )

        val result = resolve(device, HealthConnectDataType.SPO2)

        assertTrue("Expected available range, got $result", result is SyncRangeResolution.Available)
        val range = (result as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), range.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), range.endInclusive)
    }

    @Test
    fun activityBackedTimeSampleRange_ignoresSamplesBeforeMinimumValidTimestamp() {
        val provider = XiaomiSampleProvider(device, daoSession)
        assertTrue(
            provider.persistSamples(
                listOf(1_000L, sampleMillis).map { timestamp ->
                    provider.createActivitySample().apply {
                        this.timestamp = (timestamp / 1000L).toInt()
                        spo2 = 97
                    }
                },
                context
            )
        )

        val result = resolve(device, HealthConnectDataType.SPO2)

        assertTrue("Expected available range, got $result", result is SyncRangeResolution.Available)
        val range = (result as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), range.startExclusive)
        assertEquals(Instant.ofEpochMilli(sampleMillis), range.endInclusive)
    }
}
