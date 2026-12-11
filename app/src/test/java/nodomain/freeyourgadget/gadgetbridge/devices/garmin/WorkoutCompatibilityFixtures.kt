/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.devices.garmin

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.workout.Workout
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.FileType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitDeviceInfo
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileCreator
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitLap
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSet
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitTimeInZone
import java.util.Date

/** Generated FIT activities, not recordings captured from any particular device. */
internal object WorkoutCompatibilityFixtures {
    val gson = GsonBuilder().setPrettyPrinting().create()

    data class Fixture(val name: String, val deviceType: DeviceType, val start: Long, val bytes: ByteArray) {
        fun summary() = BaseActivitySummary().apply {
            startTime = Date(start * 1000)
            endTime = startTime
            activityKind = ActivityKind.ACTIVITY.code
        }
    }

    fun all(): List<Fixture> = listOf(
        activity("running", 1, 0, 0),
        activity("cycling", 2, 0, 1),
        activity("strength", 10, 20, 2),
        activity("igpsport-cycling-shaped", 2, 0, 3, DeviceType.IGPSPORT_IGS630),
    )

    private fun activity(
        name: String, sport: Int, subSport: Int, index: Int,
        deviceType: DeviceType = DeviceType.GARMIN_FENIX_6X_PRO,
    ): Fixture {
        val start = 1777747544L + index * 3600
        val manufacturer = if (deviceType == DeviceType.IGPSPORT_IGS630) 115 else 1
        val messages = mutableListOf<RecordData>(
            FitFileId.Builder().setType(FileType.FILETYPE.ACTIVITY)
                .setManufacturer(manufacturer).setProduct(0).setSerialNumber(1L).setTimeCreated(start).build(),
            FitFileCreator.Builder().setSoftwareVersion(100).build(),
            FitDeviceInfo.Builder().setTimestamp(start).setDeviceIndex(0).setManufacturer(manufacturer)
                .setProduct(0).setBatteryLevel(90).setSoftwareVersion(1.0f).build(),
        )
        for (i in 0..9) {
            val builder = AbstractFitRecord.Builder().setTimestamp(start + i * 6)
                .setHeartRate(130 + i * 2).setCadence(80 + i)
            if (sport != 10) {
                builder.setPositionLat(45.5 + i * 0.0001).setPositionLong(7.5 + i * 0.0001)
                    .setDistance(i * 30.0).setEnhancedSpeed(5.0 + i * 0.1).setEnhancedAltitude(100.0 + i)
            }
            if (sport == 2) builder.setPower(180 + i * 5)
            messages.add(builder.build())
        }
        if (sport == 10) {
            messages.add(FitSet.Builder().setTimestamp(start + 20).setStartTime(start + 10)
                .setDuration(10.0).setSetType(1).setRepetitions(8).setWeight(20.0f).build())
            messages.add(FitSet.Builder().setTimestamp(start + 45).setStartTime(start + 30)
                .setDuration(15.0).setSetType(1).setRepetitions(6).setWeight(25.0f).build())
        } else {
            for (i in 0..1) {
                messages.add(FitLap.Builder().setMessageIndex(i).setTimestamp(start + (i + 1) * 30)
                    .setStartTime(start + i * 30).setTotalElapsedTime(30.0).setTotalTimerTime(27.5)
                    .setTotalDistance(150.0).setAvgSpeed(5.0f).setAvgHeartRate(140 + i * 5).build())
            }
        }
        messages.add(FitTimeInZone.Builder().setTimestamp(start + 60).setReferenceMesg(18).setReferenceIndex(0)
            .setTimeInHrZone(arrayOf(0.0, 10.0, 20.0, 20.0, 5.0, 0.0))
            .setHrZoneHighBoundary(arrayOf(100, 120, 140, 160, 180, 200)).build())
        val session = AbstractFitSession.Builder().setMessageIndex(0).setTimestamp(start + 60).setStartTime(start)
            .setSport(sport).setSubSport(subSport).setSportProfileName("Fixture $name")
            .setTotalElapsedTime(60.0).setTotalTimerTime(55.0).setTotalDistance(if (sport == 10) 0.0 else 300.0)
            .setAvgHeartRate(140).setMaxHeartRate(170).setAvgCadence(84).setMaxCadence(100)
            .setTotalCalories(123).setTotalAscent(9).setTotalDescent(2)
        if (sport != 10) session.setAvgSpeed(5.0f).setMaxSpeed(6.0f)
        if (sport == 2) session.setAvgPower(200).setMaxPower(300).setNormalizedPower(220)
        messages.add(session.build())
        return Fixture(name, deviceType, start, FitFile(messages).outgoingMessage)
    }

    fun snapshot(workout: Workout): JsonObject = gson.toJsonTree(linkedMapOf(
        "start" to workout.summary.startTime.time,
        "end" to workout.summary.endTime.time,
        "kind" to workout.summary.activityKind,
        "name" to workout.summary.name,
        "data" to JsonParser.parseString(workout.summary.summaryData),
        "charts" to workout.charts.map { chart -> linkedMapOf(
            "id" to chart.id, "title" to chart.title, "group" to chart.group,
            "unit" to chart.unitString, "minimum" to chart.minimum, "maximum" to chart.maximum,
            "series" to chart.series, "secondsInZone" to chart.secondsInZone,
            "zoneThresholds" to chart.zoneThresholds,
            "labels" to listOf(0.0, 1.0, 12.34, 400.0).map { chart.labeler?.invoke(it) },
        ) },
    )).asJsonObject
}
