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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.GlucoseSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.*

internal sealed interface SampleSourceDefinition {
    data object ActivitySamples : SampleSourceDefinition
    data object SleepSessions : SampleSourceDefinition
    data class TimeSamples(
        val recordType: RecordType,
        val providerId: TimeSampleProviderId
    ) : SampleSourceDefinition

    data class GenericMetric(val metric: MetricSample.Metric) : SampleSourceDefinition
    data object Workouts : SampleSourceDefinition
}

internal enum class TimeSampleProviderId {
    VO2_MAX,
    HRV,
    WEIGHT,
    SPO2,
    TEMPERATURE,
    RESPIRATORY_RATE,
    RESTING_HEART_RATE,
    BLOOD_GLUCOSE,
    BLOOD_PRESSURE,
    HYDRATION
}

internal typealias TimeSampleProviderResolver =
        (DeviceCoordinator, GBDevice, DaoSession) -> TimeSampleProvider<out TimeSample>?

internal fun unambiguousTimeSampleProviderId(
    recordType: RecordType,
    sources: List<SampleSourceDefinition.TimeSamples>
): TimeSampleProviderId {
    val providerIds = sources.map { it.providerId }.distinct()
    check(providerIds.size == 1) {
        "Record type $recordType must have one unambiguous time-sample provider"
    }
    return providerIds.single()
}

internal data class HealthConnectDataTypeDefinition(
    val requiredPermissions: Set<String>,
    val recordingMethod: RecordingMethod,
    val supportsDevice: (DeviceCoordinator, GBDevice) -> Boolean,
    val sampleSource: SampleSourceDefinition,
    val handler: HealthConnectDataTypeHandler
)

/** Declarative category policies shared by permission checks, range resolution, and dispatch. */
internal object HealthConnectDataTypeRegistry {
    private val alwaysSupported: (DeviceCoordinator, GBDevice) -> Boolean = { _, _ -> true }
    private val weightProvider: TimeSampleProviderResolver = { coordinator, device, session ->
        coordinator.getWeightSampleProvider(device, session)
    }

    private fun definition(
        recordingMethod: RecordingMethod,
        supportsDevice: (DeviceCoordinator, GBDevice) -> Boolean,
        sampleSource: SampleSourceDefinition,
        handler: HealthConnectDataTypeHandler,
        vararg recordTypes: RecordType
    ) = HealthConnectDataTypeDefinition(
        recordTypes.flatMapTo(mutableSetOf()) { it.writePermissions },
        recordingMethod,
        supportsDevice,
        sampleSource,
        handler
    )

    private val definitions = mapOf(
        HealthConnectDataType.ACTIVITY to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> activityRecordTypes(coordinator, device).isNotEmpty() },
            SampleSourceDefinition.ActivitySamples,
            HealthConnectDataTypeHandler.Activity,
            RecordType.STEPS,
            RecordType.HEART_RATE,
            RecordType.ACTIVE_CALORIES,
            RecordType.DISTANCE
        ),
        HealthConnectDataType.FLOORS_CLIMBED to definition(
            RecordingMethod.AUTOMATIC, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.FLOORS_CLIMBED, FloorsClimbedSyncer),
            RecordType.FLOORS_CLIMBED
        ),
        HealthConnectDataType.SLEEP to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsSleepMeasurement(device) },
            SampleSourceDefinition.SleepSessions,
            HealthConnectDataTypeHandler.Sleep,
            RecordType.SLEEP
        ),
        HealthConnectDataType.VO2MAX to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsVO2Max(device) },
            SampleSourceDefinition.TimeSamples(RecordType.VO2_MAX, TimeSampleProviderId.VO2_MAX),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.VO2MAX, Vo2MaxSyncer),
            RecordType.VO2_MAX
        ),
        HealthConnectDataType.HRV to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsHrvMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.HEART_RATE_VARIABILITY, TimeSampleProviderId.HRV),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.HRV, HrvSyncer),
            RecordType.HEART_RATE_VARIABILITY
        ),
        HealthConnectDataType.WEIGHT to definition(
            RecordingMethod.ACTIVELY_RECORDED,
            { coordinator, device -> coordinator.supportsWeightMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.WEIGHT, TimeSampleProviderId.WEIGHT),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.WEIGHT, WeightSyncer),
            RecordType.WEIGHT
        ),
        HealthConnectDataType.HEIGHT to definition(
            RecordingMethod.ACTIVELY_RECORDED, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_USER_HEIGHT),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.HEIGHT, HeightSyncer),
            RecordType.HEIGHT
        ),
        HealthConnectDataType.BODY_COMPOSITION to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsWeightMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.WEIGHT, TimeSampleProviderId.WEIGHT),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BODY_COMPOSITION, BodyCompositionSyncer),
            RecordType.BODY_FAT,
            RecordType.BODY_WATER_MASS,
            RecordType.BONE_MASS,
            RecordType.LEAN_BODY_MASS,
            RecordType.BASAL_METABOLIC_RATE
        ),
        HealthConnectDataType.BODY_FAT to definition(
            RecordingMethod.ACTIVELY_RECORDED, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_BODY_FAT),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BODY_FAT, BodyFatSyncer),
            RecordType.BODY_FAT
        ),
        HealthConnectDataType.BONE_MASS to definition(
            RecordingMethod.ACTIVELY_RECORDED, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_BONE_MASS),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BONE_MASS, BoneMassSyncer),
            RecordType.BONE_MASS
        ),
        HealthConnectDataType.BODY_WATER_MASS to definition(
            RecordingMethod.ACTIVELY_RECORDED, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_BODY_WATER_MASS),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BODY_WATER_MASS, BodyWaterMassSyncer),
            RecordType.BODY_WATER_MASS
        ),
        HealthConnectDataType.LEAN_BODY_MASS to definition(
            RecordingMethod.ACTIVELY_RECORDED, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_LEAN_BODY_MASS),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.LEAN_BODY_MASS, LeanBodyMassSyncer),
            RecordType.LEAN_BODY_MASS
        ),
        HealthConnectDataType.SPO2 to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsSpo2(device) },
            SampleSourceDefinition.TimeSamples(RecordType.OXYGEN_SATURATION, TimeSampleProviderId.SPO2),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.SPO2, Spo2Syncer),
            RecordType.OXYGEN_SATURATION
        ),
        HealthConnectDataType.TEMPERATURE to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsTemperatureMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.BODY_TEMPERATURE, TimeSampleProviderId.TEMPERATURE),
            HealthConnectDataTypeHandler.Temperature,
            RecordType.BODY_TEMPERATURE,
            RecordType.SKIN_TEMPERATURE
        ),
        HealthConnectDataType.RESPIRATORY_RATE to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsRespiratoryRate(device) },
            SampleSourceDefinition.TimeSamples(RecordType.RESPIRATORY_RATE, TimeSampleProviderId.RESPIRATORY_RATE),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.RESPIRATORY_RATE, RespiratoryRateSyncer),
            RecordType.RESPIRATORY_RATE
        ),
        HealthConnectDataType.RESTING_HEART_RATE to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsHeartRateRestingMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.RESTING_HEART_RATE, TimeSampleProviderId.RESTING_HEART_RATE),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.RESTING_HEART_RATE, RestingHeartRateSyncer),
            RecordType.RESTING_HEART_RATE
        ),
        HealthConnectDataType.BASAL_METABOLIC_RATE to definition(
            RecordingMethod.AUTOMATIC, alwaysSupported,
            SampleSourceDefinition.GenericMetric(MetricSample.Metric.GENERIC_RESTING_METABOLIC_RATE),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BASAL_METABOLIC_RATE, BasalMetabolicRateSyncer),
            RecordType.BASAL_METABOLIC_RATE
        ),
        HealthConnectDataType.BLOOD_GLUCOSE to definition(
            RecordingMethod.ACTIVELY_RECORDED,
            { coordinator, device -> coordinator.supportsGlucoseMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.BLOOD_GLUCOSE, TimeSampleProviderId.BLOOD_GLUCOSE),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BLOOD_GLUCOSE, BloodGlucoseSyncer),
            RecordType.BLOOD_GLUCOSE
        ),
        HealthConnectDataType.BLOOD_PRESSURE to definition(
            RecordingMethod.ACTIVELY_RECORDED,
            { coordinator, device -> coordinator.supportsBloodPressureMeasurement(device) },
            SampleSourceDefinition.TimeSamples(RecordType.BLOOD_PRESSURE, TimeSampleProviderId.BLOOD_PRESSURE),
            HealthConnectDataTypeHandler.Standard(HealthConnectDataType.BLOOD_PRESSURE, BloodPressureSyncer),
            RecordType.BLOOD_PRESSURE
        ),
        HealthConnectDataType.HYDRATION to definition(
            RecordingMethod.MANUAL_ENTRY,
            { coordinator, device -> coordinator.supportsHydration(device) },
            SampleSourceDefinition.TimeSamples(RecordType.HYDRATION, TimeSampleProviderId.HYDRATION),
            HealthConnectDataTypeHandler.Hydration,
            RecordType.HYDRATION
        ),
        HealthConnectDataType.WORKOUTS to definition(
            RecordingMethod.AUTOMATIC,
            { coordinator, device -> coordinator.supportsRecordedActivities(device) },
            SampleSourceDefinition.Workouts,
            HealthConnectDataTypeHandler.Workouts,
            RecordType.WORKOUT_SESSION,
            RecordType.WORKOUT_HEART_RATE,
            RecordType.WORKOUT_SPEED,
            RecordType.WORKOUT_POWER,
            RecordType.WORKOUT_DISTANCE,
            RecordType.WORKOUT_ACTIVE_CALORIES,
            RecordType.WORKOUT_TOTAL_CALORIES,
            RecordType.WORKOUT_ELEVATION,
            RecordType.WORKOUT_STEPS_CADENCE,
            RecordType.WORKOUT_CYCLING_CADENCE
        )
    )

    init {
        check(definitions.keys == HealthConnectDataType.entries.toSet()) {
            "Every Health Connect data type must have a registry definition"
        }
    }

    private val providerResolvers: Map<TimeSampleProviderId, TimeSampleProviderResolver> = mapOf(
        TimeSampleProviderId.VO2_MAX to { _, device, session -> vo2MaxSampleProvider(device, session) },
        TimeSampleProviderId.HRV to { coordinator, device, session ->
            coordinator.getHrvValueSampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.WEIGHT to weightProvider,
        TimeSampleProviderId.SPO2 to { coordinator, device, session ->
            coordinator.getSpo2SampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.TEMPERATURE to { coordinator, device, session ->
            coordinator.getTemperatureSampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.RESPIRATORY_RATE to { coordinator, device, session ->
            coordinator.getRespiratoryRateSampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.RESTING_HEART_RATE to { coordinator, device, session ->
            coordinator.getHeartRateRestingSampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.BLOOD_GLUCOSE to { _, device, session -> GlucoseSampleProvider(device, session) },
        TimeSampleProviderId.BLOOD_PRESSURE to { coordinator, device, session ->
            coordinator.getBloodPressureSampleProvider(
                device,
                session
            )
        },
        TimeSampleProviderId.HYDRATION to { coordinator, device, session ->
            coordinator.getHydrationSampleProvider(
                device,
                session
            )
        }
    )

    private val timeSampleProviders: Map<RecordType, TimeSampleProviderResolver> = buildMap {
        val providerDefinitions = definitions.values
            .mapNotNull { it.sampleSource as? SampleSourceDefinition.TimeSamples }
            .groupBy { it.recordType }

        providerDefinitions.forEach { (recordType, sources) ->
            val providerId = unambiguousTimeSampleProviderId(recordType, sources)
            put(recordType, providerResolvers.getValue(providerId))
        }
    }

    internal fun definition(dataType: HealthConnectDataType): HealthConnectDataTypeDefinition =
        definitions.getValue(dataType)

    internal fun activityRecordTypes(coordinator: DeviceCoordinator, device: GBDevice): Set<RecordType> = buildSet {
        if (coordinator.supportsStepCounter(device)) add(RecordType.STEPS)
        if (coordinator.supportsHeartRateMeasurement(device)) add(RecordType.HEART_RATE)
        if (coordinator.supportsActiveCalories(device)) add(RecordType.ACTIVE_CALORIES)
        if (coordinator.supportsActivityDistance(device)) add(RecordType.DISTANCE)
    }

    internal fun timeSampleProvider(
        recordType: RecordType,
        coordinator: DeviceCoordinator,
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out TimeSample>? = timeSampleProviders[recordType]
        ?.invoke(coordinator, device, session)

    internal fun hasTimeSampleProvider(recordType: RecordType): Boolean = recordType in timeSampleProviders

    internal fun hasProviderResolver(providerId: TimeSampleProviderId): Boolean = providerId in providerResolvers
}
