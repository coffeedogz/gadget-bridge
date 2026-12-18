package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminActivitySampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GlucoseSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHrvValueSample
import nodomain.freeyourgadget.gadgetbridge.entities.GlucoseSample
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.FileType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitImporter
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitRecordDataBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.Event
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.EventType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.SleepLevel
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitHrvValue
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncSliceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import kotlin.reflect.KClass

class HealthConnectCapabilityTest : TestBase() {
    @Test
    fun `Garmin Vivomove inherited sensor providers respect declared capabilities`() {
        val device = device("00:00:00:00:35", DeviceType.GARMIN_VIVOMOVE)
        val coordinator = device.deviceCoordinator

        assertNotNull(coordinator.getSpo2SampleProvider(device, daoSession))
        assertFalse(coordinator.supportsSpo2(device))
        assertFalse(
            HealthConnectDataTypeRegistry.definition(HealthConnectDataType.SPO2)
                .supportsDevice(coordinator, device)
        )

        assertNotNull(coordinator.getRespiratoryRateSampleProvider(device, daoSession))
        assertFalse(coordinator.supportsRespiratoryRate(device))
        assertFalse(
            HealthConnectDataTypeRegistry.definition(HealthConnectDataType.RESPIRATORY_RATE)
                .supportsDevice(coordinator, device)
        )

        assertNotNull(coordinator.getHeartRateRestingSampleProvider(device, daoSession))
        assertFalse(coordinator.supportsHeartRateRestingMeasurement(device))
        assertFalse(
            HealthConnectDataTypeRegistry.definition(HealthConnectDataType.RESTING_HEART_RATE)
                .supportsDevice(coordinator, device)
        )
    }

    @Test
    fun `default false glucose capability skips data and preserves cursor`() = runBlocking {
        val timestamp = System.currentTimeMillis() - 120_000L
        val device = device("00:00:00:00:31", DeviceType.GARMIN_EDGE_25)
        assertFalse(device.deviceCoordinator.supportsGlucoseMeasurement(device))

        val sample = GlucoseSample().apply {
            this.timestamp = timestamp
            valueMgDl = 100.0
        }
        val provider = GlucoseSampleProvider(device, daoSession)
        assertTrue(provider.persistSamples(listOf(sample), context))
        assertNotNull(provider.firstSample)

        assertUnsupportedCategoryDoesNotSyncOrAdvanceCursor(
            device,
            HealthConnectDataType.BLOOD_GLUCOSE,
            HealthPermission.getWritePermission(BloodGlucoseRecord::class),
            timestamp
        )
    }

    @Test
    fun `OneTouch glucose capability still syncs samples and advances cursor`() = runBlocking {
        val timestamp = System.currentTimeMillis() - 120_000L
        val device = device("00:00:00:00:32", DeviceType.ONETOUCH)
        assertTrue(device.deviceCoordinator.supportsGlucoseMeasurement(device))

        val sample = GlucoseSample().apply {
            this.timestamp = timestamp
            valueMgDl = 110.0
        }
        assertTrue(GlucoseSampleProvider(device, daoSession).persistSamples(listOf(sample), context))
        val priorCursor = storeCursor(
            device,
            HealthConnectDataType.BLOOD_GLUCOSE,
            timestamp - 60_000L
        )
        configureSync(
            device,
            HealthPermission.getWritePermission(BloodGlucoseRecord::class)
        )
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val services = androidHealthConnectSyncServices(context)
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = services,
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        assertEquals(1, client.inserted.filterIsInstance<BloodGlucoseRecord>().size)
        val storedCursor = GBApplication.acquireDbReadOnly().use { db ->
            val deviceId = requireNotNull(DBHelper.getDevice(device, db.daoSession).id)
            db.daoSession.healthConnectSyncStateDao.queryBuilder()
                .where(
                    HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceId),
                    HealthConnectSyncStateDao.Properties.DataType.eq(
                        HealthConnectDataType.BLOOD_GLUCOSE.name
                    )
                )
                .unique()
                ?.lastSyncTimestamp
        }
        assertNotNull(storedCursor)
        assertTrue(requireNotNull(storedCursor) > priorCursor)
    }

    @Test
    fun `Garmin FIT HRV sample is synced to Health Connect with its value and timestamp`() = runBlocking {
        val timestampSeconds = System.currentTimeMillis() / 1000L - 120L
        val hrvMillis = 54f
        val device = device("00:00:00:00:36", DeviceType.GARMIN_FENIX_9_PRO_SOLAR)
        assertTrue(device.deviceCoordinator.supportsHrvMeasurement(device))

        val records = listOf<RecordData>(
            FitFileId.Builder()
                .setType(FileType.FILETYPE.METRICS)
                .setManufacturer(1)
                .setProduct(2)
                .setSerialNumber(3L)
                .setTimeCreated(timestampSeconds)
                .build(0),
            FitHrvValue.Builder()
                .setTimestamp(timestampSeconds)
                .setValue(hrvMillis)
                .build(1)
        )
        val file = File(app.cacheDir, "hrv-${System.nanoTime()}.fit")
        file.writeBytes(FitFile(records).outgoingMessage)
        FitImporter(app, device).importFile(file, false)

        configureSync(
            device,
            HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)
        )
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = androidHealthConnectSyncServices(context),
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        val writtenRecord = client.inserted.filterIsInstance<HeartRateVariabilityRmssdRecord>().single()
        assertEquals(Instant.ofEpochSecond(timestampSeconds), writtenRecord.time)
        assertEquals(hrvMillis.toDouble(), writtenRecord.heartRateVariabilityMillis, 0.0)
    }

    @Test
    fun `Garmin FIT health samples are synced to their Health Connect records`() = runBlocking {
        val nowSeconds = System.currentTimeMillis() / 1000L
        val activityTimestamp = ((nowSeconds - 20 * 60L) / 60L) * 60L
        val metricsTimestamp = activityTimestamp + 120L
        val sleepStart = activityTimestamp - 7 * 60 * 60L
        val sleepEnd = sleepStart + 6 * 60 * 60L
        val device = device("00:00:00:00:37", DeviceType.GARMIN_FENIX_9_PRO_SOLAR)

        importFitFile(
            device,
            FileType.FILETYPE.METRICS,
            metricsTimestamp,
            listOf(
                fitMessage(79, 1, "timestamp" to metricsTimestamp, "vo2_max" to 51.5f, "height" to 1.75f),
                fitMessage(
                    30,
                    2,
                    "timestamp" to metricsTimestamp + 60L,
                    "weight" to 70.5f,
                    "percent_fat" to 21.5f,
                    "percent_hydration" to 55.0f,
                    "bone_mass" to 3.0f
                ),
                fitMessage(103, 3, "timestamp" to metricsTimestamp + 120L, "resting_metabolic_rate" to 1_700),
                fitMessage(
                    211,
                    4,
                    "timestamp" to metricsTimestamp + 180L,
                    "current_day_resting_heart_rate" to 52
                ),
                fitMessage(269, 5, "timestamp" to metricsTimestamp + 240L, "reading_spo2" to 97),
                fitMessage(297, 6, "timestamp" to metricsTimestamp + 300L, "respiration_rate" to 16.0f)
            )
        )
        importFitFile(
            device,
            FileType.FILETYPE.MONITOR,
            activityTimestamp,
            listOf(
                fitMessage(
                    55,
                    1,
                    "timestamp" to activityTimestamp,
                    "cycles" to 60.0,
                    "distance" to 120.0,
                    "active_calories" to 42,
                    "total_ascent" to 12.0
                )
            )
        )
        importFitFile(
            device,
            FileType.FILETYPE.SLEEP,
            sleepStart,
            listOf(
                fitMessage(
                    21,
                    1,
                    "timestamp" to sleepStart,
                    "event" to Event.DETECT_SLEEP,
                    "event_type" to EventType.START
                ),
                fitMessage(
                    275,
                    2,
                    "timestamp" to sleepStart + 3 * 60 * 60L,
                    "sleep_level" to SleepLevel.LIGHT
                ),
                fitMessage(275, 2, "timestamp" to sleepEnd, "sleep_level" to SleepLevel.DEEP),
                fitMessage(
                    21,
                    1,
                    "timestamp" to sleepEnd,
                    "event" to Event.DETECT_SLEEP,
                    "event_type" to EventType.STOP
                )
            )
        )

        assertEquals(
            120,
            requireNotNull(GarminActivitySampleProvider(device, daoSession).latestActivitySample).steps
        )
        configureSync(device, *HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions().toTypedArray())
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = androidHealthConnectSyncServices(context),
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)

        val activityRecordEnd = Instant.ofEpochSecond(activityTimestamp - 60L)
        val steps = client.inserted.filterIsInstance<StepsRecord>().single()
        assertEquals(120L, steps.count)
        assertEquals(activityRecordEnd, steps.endTime)

        val activeCalories = client.inserted.filterIsInstance<ActiveCaloriesBurnedRecord>().single()
        assertEquals(42_000.0, activeCalories.energy.inCalories, 0.0)
        assertEquals(activityRecordEnd, activeCalories.endTime)

        val distance = client.inserted.filterIsInstance<DistanceRecord>().single()
        assertEquals(120.0, distance.distance.inMeters, 0.0)
        assertEquals(activityRecordEnd, distance.endTime)

        val floors = client.inserted.filterIsInstance<FloorsClimbedRecord>().single()
        assertEquals(4.0, floors.floors, 0.0)
        assertEquals(Instant.ofEpochSecond(activityTimestamp), floors.endTime)

        val sleep = client.inserted.filterIsInstance<SleepSessionRecord>().single()
        assertEquals(Instant.ofEpochSecond(sleepStart), sleep.startTime)
        assertEquals(Instant.ofEpochSecond(sleepEnd), sleep.endTime)

        val vo2Max = client.inserted.filterIsInstance<Vo2MaxRecord>().single()
        assertEquals(51.5, vo2Max.vo2MillilitersPerMinuteKilogram, 0.01)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp), vo2Max.time)

        val weight = client.inserted.filterIsInstance<WeightRecord>().single()
        assertEquals(70.5, weight.weight.inKilograms, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 60L), weight.time)

        val height = client.inserted.filterIsInstance<HeightRecord>().single()
        assertEquals(1.75, height.height.inMeters, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp), height.time)

        val bodyFat = client.inserted.filterIsInstance<BodyFatRecord>().single()
        assertEquals(21.5, bodyFat.percentage.value, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 60L), bodyFat.time)

        val bodyWaterMass = client.inserted.filterIsInstance<BodyWaterMassRecord>().single()
        assertEquals(70.5 * 0.55, bodyWaterMass.mass.inKilograms, 0.001)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 60L), bodyWaterMass.time)

        val boneMass = client.inserted.filterIsInstance<BoneMassRecord>().single()
        assertEquals(3.0, boneMass.mass.inKilograms, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 60L), boneMass.time)

        val leanBodyMass = client.inserted.filterIsInstance<LeanBodyMassRecord>().single()
        assertEquals(70.5 * (1.0 - 0.215), leanBodyMass.mass.inKilograms, 0.001)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 60L), leanBodyMass.time)

        val basalMetabolicRate = client.inserted.filterIsInstance<BasalMetabolicRateRecord>().single()
        assertEquals(1_700.0, basalMetabolicRate.basalMetabolicRate.inKilocaloriesPerDay, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 120L), basalMetabolicRate.time)

        val restingHeartRate = client.inserted.filterIsInstance<RestingHeartRateRecord>().single()
        assertEquals(52, restingHeartRate.beatsPerMinute)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 180L), restingHeartRate.time)

        val oxygenSaturation = client.inserted.filterIsInstance<OxygenSaturationRecord>().single()
        assertEquals(97.0, oxygenSaturation.percentage.value, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 240L), oxygenSaturation.time)

        val respiratoryRate = client.inserted.filterIsInstance<RespiratoryRateRecord>().single()
        assertEquals(16.0, respiratoryRate.rate, 0.0)
        assertEquals(Instant.ofEpochSecond(metricsTimestamp + 300L), respiratoryRate.time)
    }

    @Test
    fun `Garmin activity FIT track is synced to Health Connect workout records`() = runBlocking {
        val start = ((System.currentTimeMillis() / 1000L - 20 * 60L) / 60L) * 60L
        val end = start + 60L
        val device = device("00:00:00:00:38", DeviceType.GARMIN_FENIX_9_PRO_SOLAR)

        importFitFile(
            device,
            FileType.FILETYPE.ACTIVITY,
            start,
            listOf(
                fitMessage(
                    18,
                    1,
                    "message_index" to 0,
                    "timestamp" to end,
                    "start_time" to start,
                    "sport" to 1,
                    "total_elapsed_time" to 60.0,
                    "total_timer_time" to 60.0,
                    "total_distance" to 150.0,
                    "total_calories" to 80,
                    "metabolic_calories" to 20,
                    "total_ascent" to 12
                ),
                fitMessage(
                    20,
                    2,
                    "timestamp" to start + 15L,
                    "position_lat" to 40.0,
                    "position_long" to -70.0
                ),
                fitMessage(
                    20,
                    3,
                    "timestamp" to start + 30L,
                    "heart_rate" to 150,
                    "speed" to 2.5f,
                    "power" to 220,
                    "cadence" to 85,
                    "distance" to 75.0,
                    "position_lat" to 40.01,
                    "position_long" to -70.01
                ),
                fitMessage(
                    20,
                    4,
                    "timestamp" to start + 45L,
                    "position_lat" to 40.02,
                    "position_long" to -70.02
                )
            )
        )

        configureSync(device, *HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions().toTypedArray())
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = androidHealthConnectSyncServices(context),
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)

        val workout = client.inserted.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(Instant.ofEpochSecond(start), workout.startTime)
        assertEquals(Instant.ofEpochSecond(end), workout.endTime)
        val routeResult = workout.exerciseRouteResult
        assertTrue("Expected route from FIT GPS points", routeResult is ExerciseRouteResult.Data)
        val route = (routeResult as ExerciseRouteResult.Data).exerciseRoute
        assertEquals(3, route.route.size)

        val distance = client.inserted.filterIsInstance<DistanceRecord>().single()
        assertEquals(75.0, distance.distance.inMeters, 0.0)
        assertEquals(Instant.ofEpochSecond(start + 30L), distance.endTime)

        val totalCalories = client.inserted.filterIsInstance<TotalCaloriesBurnedRecord>().single()
        assertEquals(80_000.0, totalCalories.energy.inCalories, 0.0)
        assertEquals(Instant.ofEpochSecond(start), totalCalories.startTime)
        assertEquals(Instant.ofEpochSecond(end), totalCalories.endTime)

        val elevation = client.inserted.filterIsInstance<ElevationGainedRecord>().single()
        assertEquals(12.0, elevation.elevation.inMeters, 0.0)
        assertEquals(Instant.ofEpochSecond(start), elevation.startTime)
        assertEquals(Instant.ofEpochSecond(end), elevation.endTime)

        val heartRate = client.inserted.filterIsInstance<HeartRateRecord>().single()
        assertEquals(Instant.ofEpochSecond(start + 30L), heartRate.samples.single().time)
        assertEquals(150L, heartRate.samples.single().beatsPerMinute)

        val speed = client.inserted.filterIsInstance<SpeedRecord>().single()
        assertEquals(2.5, speed.samples.single().speed.inMetersPerSecond, 0.0)
        assertEquals(Instant.ofEpochSecond(start + 30L), speed.samples.single().time)

        val power = client.inserted.filterIsInstance<PowerRecord>().single()
        assertEquals(220.0, power.samples.single().power.inWatts, 0.0)
        assertEquals(Instant.ofEpochSecond(start + 30L), power.samples.single().time)

        val cadence = client.inserted.filterIsInstance<StepsCadenceRecord>().single()
        assertEquals(170.0, cadence.samples.single().rate, 0.0)
        assertEquals(Instant.ofEpochSecond(start + 30L), cadence.samples.single().time)
    }

    @Test
    fun `Garmin FIT workout exports active calories when daily active calories are unsupported`() = runBlocking {
        val start = ((System.currentTimeMillis() / 1000L - 20 * 60L) / 60L) * 60L
        val end = start + 60L
        val device = device("00:00:00:00:40", DeviceType.GARMIN_ETREX_SE)
        assertFalse(device.deviceCoordinator.supportsActiveCalories(device))

        importFitFile(
            device,
            FileType.FILETYPE.ACTIVITY,
            start,
            listOf(
                fitMessage(
                    18,
                    1,
                    "message_index" to 0,
                    "timestamp" to end,
                    "start_time" to start,
                    "sport" to 1,
                    "total_elapsed_time" to 60.0,
                    "total_timer_time" to 60.0,
                    "total_calories" to 80,
                    "metabolic_calories" to 20
                )
            )
        )

        configureSync(device, *HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions().toTypedArray())
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = androidHealthConnectSyncServices(context),
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        val workoutActiveCalories = client.inserted
            .filterIsInstance<ActiveCaloriesBurnedRecord>()
            .single()
        assertEquals(60_000.0, workoutActiveCalories.energy.inCalories, 0.0)
        assertEquals(Instant.ofEpochSecond(start), workoutActiveCalories.startTime)
        assertEquals(Instant.ofEpochSecond(end), workoutActiveCalories.endTime)
    }

    @Test
    fun `Garmin cycling FIT track is synced to Health Connect cycling cadence`() = runBlocking {
        val start = ((System.currentTimeMillis() / 1000L - 20 * 60L) / 60L) * 60L
        val end = start + 60L
        val device = device("00:00:00:00:39", DeviceType.GARMIN_FENIX_9_PRO_SOLAR)

        importFitFile(
            device,
            FileType.FILETYPE.ACTIVITY,
            start,
            listOf(
                fitMessage(
                    18,
                    1,
                    "message_index" to 0,
                    "timestamp" to end,
                    "start_time" to start,
                    "sport" to 2,
                    "total_elapsed_time" to 60.0,
                    "total_timer_time" to 60.0
                ),
                fitMessage(20, 2, "timestamp" to start + 30L, "cadence" to 90)
            )
        )

        configureSync(device, *HealthConnectPermissionPolicy.getRequiredHealthConnectPermissions().toTypedArray())
        dbHandler.close()
        dbHandler = null

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = androidHealthConnectSyncServices(context),
            stateRepository = DatabaseHealthConnectSyncStateRepository()
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        val cadence = client.inserted.filterIsInstance<CyclingPedalingCadenceRecord>().single()
        assertEquals(90.0, cadence.samples.single().revolutionsPerMinute, 0.0)
        assertEquals(Instant.ofEpochSecond(start + 30L), cadence.samples.single().time)
    }

    @Test
    fun `Stratos 4 Pro HRV provider is gated by its false measurement capability`() = runBlocking {
        val timestamp = System.currentTimeMillis() - 120_000L
        val device = device("00:00:00:00:33", DeviceType.ZEBLAZE_STRATOS_4_PRO)
        assertFalse(device.deviceCoordinator.supportsHrvMeasurement(device))

        val sample = GenericHrvValueSample().apply {
            this.timestamp = timestamp
            value = 75
        }
        val provider = GenericHrvValueSampleProvider(device, daoSession)
        assertTrue(provider.persistSamples(listOf(sample), context))
        assertNotNull(provider.firstSample)

        assertUnsupportedCategoryDoesNotSyncOrAdvanceCursor(
            device,
            HealthConnectDataType.HRV,
            HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
            timestamp
        )
    }

    @Test
    fun `Edge 25 workout derived VO2 is gated by its false capability`() = runBlocking {
        val timestamp = System.currentTimeMillis() - 120_000L
        val device = device("00:00:00:00:34", DeviceType.GARMIN_EDGE_25)
        assertFalse(device.deviceCoordinator.supportsVO2Max(device))
        insertWorkoutSummary(device, timestamp, 45.0)
        val vo2Provider = requireNotNull(device.deviceCoordinator.getVo2MaxSampleProvider(device, daoSession))
        assertFalse(vo2Provider.getAllSamples(timestamp - 1_000L, timestamp + 60_000L).isEmpty())

        assertUnsupportedCategoryDoesNotSyncOrAdvanceCursor(
            device,
            HealthConnectDataType.VO2MAX,
            HealthPermission.getWritePermission(Vo2MaxRecord::class),
            timestamp
        )
    }

    private suspend fun assertUnsupportedCategoryDoesNotSyncOrAdvanceCursor(
        device: GBDevice,
        dataType: HealthConnectDataType,
        permission: String,
        sampleTimestamp: Long
    ) {
        val priorCursor = storeCursor(device, dataType, sampleTimestamp - 60_000L)
        configureSync(device, permission)
        registerDeviceWithManager(device)

        dbHandler?.close()
        dbHandler = null

        val services = androidHealthConnectSyncServices(context)
        val stateRepository = DatabaseHealthConnectSyncStateRepository()
        assertEquals(
            SyncRangeResolution.UnsupportedDevice,
            HealthConnectSyncRange.getSyncTimestampRange(
                device,
                device.deviceCoordinator,
                dataType,
                services.sampleReader,
                stateRepository,
                services.userSettings,
                Instant.now()
            )
        )
        assertFalse(HealthConnectDataTypeRegistry.definition(dataType).supportsDevice(device.deviceCoordinator, device))

        val client = CapturingClient()
        val outcome = testHealthConnectSyncRunner(
            client = client,
            services = services,
            stateRepository = stateRepository
        ).sync(
            summaryCallback = null,
            deviceAddress = device.address
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        assertTrue(client.inserted.isEmpty())
        val persistedCursor = GBApplication.acquireDbReadOnly().use { db ->
            val deviceId = requireNotNull(DBHelper.getDevice(device, db.daoSession).id)
            db.daoSession.healthConnectSyncStateDao.queryBuilder()
                .where(
                    HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceId),
                    HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
                )
                .unique()
                ?.lastSyncTimestamp
        }
        assertEquals(priorCursor, persistedCursor)
    }

    private fun device(address: String, type: DeviceType): GBDevice = GBDevice(
        address,
        "Test device",
        "Test device",
        "Test Folder",
        type
    ).also {
        DBHelper.getDevice(it, daoSession)
        registerDeviceWithManager(it)
    }

    private fun configureSync(device: GBDevice, vararg permissions: String) {
        GBApplication.getPrefs().preferences.edit(commit = true) {
            putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, setOf(device.address.uppercase()))
            putStringSet(HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, permissions.toSet())
        }
    }

    private fun importFitFile(
        device: GBDevice,
        fileType: FileType.FILETYPE,
        timeCreated: Long,
        payload: List<RecordData>
    ) {
        val records = buildList<RecordData> {
            add(
                FitFileId.Builder()
                    .setType(fileType)
                    .setManufacturer(1)
                    .setProduct(2)
                    .setSerialNumber(3L)
                    .setTimeCreated(timeCreated)
                    .build(0)
            )
            addAll(payload)
        }
        val file = File(app.cacheDir, "health-connect-${System.nanoTime()}.fit")
        file.writeBytes(FitFile(records).outgoingMessage)
        FitImporter(app, device).importFile(file, false)
    }

    private fun fitMessage(messageNumber: Int, localMessageType: Int, vararg fields: Pair<String, Any>): RecordData {
        val builder = FitRecordDataBuilder(messageNumber)
        fields.forEach { (name, value) -> builder.setFieldByName(name, value) }
        return builder.build(localMessageType)
    }

    private fun storeCursor(
        device: GBDevice,
        dataType: HealthConnectDataType,
        timestamp: Long
    ): Long {
        val deviceId = requireNotNull(DBHelper.getDevice(device, daoSession).id)
        daoSession.healthConnectSyncStateDao.insertOrReplace(
            HealthConnectSyncState(deviceId, dataType.name, timestamp)
        )
        return timestamp
    }

    private fun syncState(
        device: GBDevice,
        dataType: HealthConnectDataType
    ): HealthConnectSyncState? {
        val deviceId = requireNotNull(DBHelper.getDevice(device, daoSession).id)
        return daoSession.healthConnectSyncStateDao.queryBuilder()
            .where(
                HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceId),
                HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
            )
            .unique()
    }

    private fun insertWorkoutSummary(device: GBDevice, timestamp: Long, value: Double) {
        val vo2SummaryData = ActivitySummaryData().apply {
            add(ActivitySummaryEntries.MAXIMUM_OXYGEN_UPTAKE, value, ActivitySummaryEntries.UNIT_ML_KG_MIN)
        }
        val summary = BaseActivitySummary().apply {
            this.device = DBHelper.getDevice(device, daoSession)
            user = DBHelper.getUser(daoSession)
            startTime = Date(timestamp)
            endTime = Date(timestamp + 60_000L)
            activityKind = ActivityKind.RUNNING.code
            this.summaryData = vo2SummaryData.toJson()
        }
        daoSession.baseActivitySummaryDao.insert(summary)
    }

    private class CapturingClient : HealthConnectClient {
        val inserted = mutableListOf<Record>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            inserted.addAll(records)
            return InsertRecordsResponse(records.map { "id" })
        }

        override val permissionController: PermissionController
            get() = throw NotImplementedError()

        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) = Unit

        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) =
            Unit

        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> =
            throw NotImplementedError()

        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> =
            throw NotImplementedError()

        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(
            request: AggregateGroupByDurationRequest
        ): List<AggregationResultGroupedByDuration> = throw NotImplementedError()

        override suspend fun aggregateGroupByPeriod(
            request: AggregateGroupByPeriodRequest
        ): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()

        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}
