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

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.permission.HealthPermission.Companion.PERMISSION_WRITE_EXERCISE_ROUTE
import androidx.health.connect.client.records.*
import kotlin.reflect.KClass

/** A concrete Health Connect record identity used for permission and client-record metadata. */
internal enum class RecordType(
    val idPrefix: String,
    val displayName: String,
    val recordClass: KClass<out Record>,
    val reportCategory: ReportCategory,
    private val additionalWritePermissions: Set<String> = emptySet()
) {
    STEPS("steps", "Steps", StepsRecord::class, ReportCategory.STEPS),
    HEART_RATE("heart-rate", "HeartRate", HeartRateRecord::class, ReportCategory.HEART_RATE),
    ACTIVE_CALORIES("calories", "ActiveCaloriesBurned", ActiveCaloriesBurnedRecord::class, ReportCategory.ACTIVE_CALORIES),
    DISTANCE("distance", "Distance", DistanceRecord::class, ReportCategory.DISTANCE),
    FLOORS_CLIMBED("floors", "FloorsClimbed", FloorsClimbedRecord::class, ReportCategory.FLOORS_CLIMBED),
    SLEEP("sleep", "SleepSession", SleepSessionRecord::class, ReportCategory.SLEEP),
    VO2_MAX("vo2-max", "Vo2Max", Vo2MaxRecord::class, ReportCategory.VO2_MAX),
    HEART_RATE_VARIABILITY("heart-rate-variability", "HeartRateVariabilityRmssd", HeartRateVariabilityRmssdRecord::class, ReportCategory.HEART_RATE_VARIABILITY),
    WEIGHT("weight", "Weight", WeightRecord::class, ReportCategory.WEIGHT),
    HEIGHT("height", "Height", HeightRecord::class, ReportCategory.HEIGHT),
    BODY_FAT("BodyFatRecord", "BodyFat", BodyFatRecord::class, ReportCategory.BODY_FAT),
    BONE_MASS("BoneMassRecord", "BoneMass", BoneMassRecord::class, ReportCategory.BONE_MASS),
    BODY_WATER_MASS("BodyWaterMassRecord", "BodyWaterMass", BodyWaterMassRecord::class, ReportCategory.BODY_WATER_MASS),
    LEAN_BODY_MASS("LeanBodyMassRecord", "LeanBodyMass", LeanBodyMassRecord::class, ReportCategory.LEAN_BODY_MASS),
    OXYGEN_SATURATION("oxygen-saturation", "OxygenSaturation", OxygenSaturationRecord::class, ReportCategory.OXYGEN_SATURATION),
    BODY_TEMPERATURE("body-temperature", "BodyTemperature", BodyTemperatureRecord::class, ReportCategory.TEMPERATURE),
    SKIN_TEMPERATURE("skin-temperature", "SkinTemperature", SkinTemperatureRecord::class, ReportCategory.TEMPERATURE),
    RESPIRATORY_RATE("respiratory-rate", "RespiratoryRate", RespiratoryRateRecord::class, ReportCategory.RESPIRATORY_RATE),
    RESTING_HEART_RATE("resting-heart-rate", "RestingHeartRate", RestingHeartRateRecord::class, ReportCategory.RESTING_HEART_RATE),
    BASAL_METABOLIC_RATE("BasalMetabolicRateRecord", "BasalMetabolicRate", BasalMetabolicRateRecord::class, ReportCategory.BASAL_METABOLIC_RATE),
    BLOOD_GLUCOSE("blood-glucose", "BloodGlucose", BloodGlucoseRecord::class, ReportCategory.BLOOD_GLUCOSE),
    BLOOD_PRESSURE("bp", "BloodPressure", BloodPressureRecord::class, ReportCategory.BLOOD_PRESSURE),
    HYDRATION("hydration", "Hydration", HydrationRecord::class, ReportCategory.HYDRATION),
    WORKOUT_SESSION("workout-session", "ExerciseSession", ExerciseSessionRecord::class, ReportCategory.WORKOUT, setOf(PERMISSION_WRITE_EXERCISE_ROUTE)),
    WORKOUT_HEART_RATE("workout-heart-rate", "HeartRate", HeartRateRecord::class, ReportCategory.WORKOUT),
    WORKOUT_SPEED("workout-speed", "Speed", SpeedRecord::class, ReportCategory.WORKOUT),
    WORKOUT_POWER("workout-power", "Power", PowerRecord::class, ReportCategory.WORKOUT),
    WORKOUT_DISTANCE("workout-distance", "Distance", DistanceRecord::class, ReportCategory.WORKOUT),
    WORKOUT_ACTIVE_CALORIES("workout-active-calories", "ActiveCalories", ActiveCaloriesBurnedRecord::class, ReportCategory.WORKOUT),
    WORKOUT_TOTAL_CALORIES("workout-total-calories", "TotalCaloriesBurned", TotalCaloriesBurnedRecord::class, ReportCategory.WORKOUT),
    WORKOUT_ELEVATION("workout-elevation", "ElevationGained", ElevationGainedRecord::class, ReportCategory.WORKOUT),
    WORKOUT_STEPS_CADENCE("workout-steps-cadence", "StepsCadence", StepsCadenceRecord::class, ReportCategory.WORKOUT),
    WORKOUT_CYCLING_CADENCE("workout-cycling-cadence", "CyclingPedalingCadence", CyclingPedalingCadenceRecord::class, ReportCategory.WORKOUT);

    val writePermissions: Set<String> by lazy { setOf(HealthPermission.getWritePermission(recordClass)) + additionalWritePermissions }

    companion object {
        fun forGenericRecordClass(recordClass: KClass<out Record>): RecordType =
            entries.singleOrNull { it.recordClass == recordClass && it.reportCategory != ReportCategory.WORKOUT }
                ?: error("No generic Health Connect record type registered for ${recordClass.qualifiedName}")

        fun forWorkoutRecordClass(recordClass: KClass<out Record>): RecordType =
            entries.singleOrNull { it.recordClass == recordClass && it.reportCategory == ReportCategory.WORKOUT }
                ?: error("No workout Health Connect record type registered for ${recordClass.qualifiedName}")
    }
}

internal enum class ReportCategory {
    STEPS,
    HEART_RATE,
    ACTIVE_CALORIES,
    DISTANCE,
    FLOORS_CLIMBED,
    SLEEP,
    VO2_MAX,
    HEART_RATE_VARIABILITY,
    WEIGHT,
    HEIGHT,
    BODY_FAT,
    BONE_MASS,
    BODY_WATER_MASS,
    LEAN_BODY_MASS,
    OXYGEN_SATURATION,
    TEMPERATURE,
    RESPIRATORY_RATE,
    RESTING_HEART_RATE,
    BASAL_METABOLIC_RATE,
    BLOOD_GLUCOSE,
    BLOOD_PRESSURE,
    HYDRATION,
    BODY_COMPOSITION,
    WORKOUT
}
