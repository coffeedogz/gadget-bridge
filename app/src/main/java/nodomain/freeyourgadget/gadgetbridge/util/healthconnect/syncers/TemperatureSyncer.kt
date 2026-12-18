/*  Copyright (C) 2025 Gideon Zenz, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.*
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private val LOG = LoggerFactory.getLogger(TemperatureSyncer::class.java)

private const val MIN_PLAUSIBLE_BODY_TEMP_C = 25.0
private const val MAX_PLAUSIBLE_BODY_TEMP_C = 45.0
private const val MIN_PLAUSIBLE_SKIN_TEMP_C = 15.0
private const val MAX_PLAUSIBLE_SKIN_TEMP_C = 45.0

internal object TemperatureSyncer {
    internal fun bodyTemperatureRecordMetadata(base: Metadata, timestamp: Long, version: Long): Metadata =
        clientRecordMetadata(
            metadataWithRecordingMethod(base, Metadata.RECORDING_METHOD_ACTIVELY_RECORDED),
            RecordType.BODY_TEMPERATURE,
            timestamp,
            version
        )

    internal fun skinTemperatureRecordMetadata(base: Metadata, utcDateStartTimestamp: Long, version: Long): Metadata =
        clientRecordMetadata(base, RecordType.SKIN_TEMPERATURE, utcDateStartTimestamp, version)

    internal suspend fun sync(
        slice: SyncSliceContext,
        sampleReader: HealthConnectSampleReader
    ): SyncerStatistics = syncWithRunContext(
        slice.healthConnectClient,
        slice.gbDevice,
        slice.metadata,
        slice.runContext.zoneId,
        slice.sliceStartBoundary,
        slice.sliceEndBoundary,
        slice.grantedPermissions,
        slice.runContext,
        sampleReader
    )

    private suspend fun syncWithRunContext(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        sampleReader: HealthConnectSampleReader
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName
        val deviceAddress = gbDevice.address

        val canWriteBodyTemp = RecordType.BODY_TEMPERATURE.writePermissions.any { it in grantedPermissions }
        val canWriteSkinTempPermission =
            RecordType.SKIN_TEMPERATURE.writePermissions.any { it in grantedPermissions }
        val isSkinTemperatureFeatureAvailable =
            healthConnectClient.features.getFeatureStatus(
                HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE
            ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        val canWriteSkinTemp = canWriteSkinTempPermission && isSkinTemperatureFeatureAvailable

        if (!canWriteBodyTemp && !canWriteSkinTemp) {
            LOG.info(
                "Skipping Temperature sync for device '$deviceName': body permission={}, skin permission={}, skin feature available={}.",
                canWriteBodyTemp,
                canWriteSkinTempPermission,
                isSkinTemperatureFeatureAvailable
            )
            return SyncerStatistics(
                recordKind = if (canWriteSkinTempPermission) {
                    RecordType.SKIN_TEMPERATURE
                } else {
                    RecordType.BODY_TEMPERATURE
                },
                skippedReason = if (!canWriteBodyTemp && !canWriteSkinTempPermission) {
                    "Missing write permission for body or skin temperature"
                } else {
                    null
                }
            )
        }

        val samples: List<TemperatureSample> = try {
            sampleReader.temperatureSamples(
                gbDevice,
                sliceStartBoundary.toEpochMilli(),
                sliceEndBoundary.toEpochMilli()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error fetching temperature samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                cause = e
            )
        }

        if (samples.isEmpty()) {
            LOG.info("No temperature samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(
                recordsSynced = 0,
                recordsSkipped = 0,
                recordKind = if (canWriteBodyTemp) {
                    RecordType.BODY_TEMPERATURE
                } else {
                    RecordType.SKIN_TEMPERATURE
                }
            )
        }

        val bodySamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_BODY }
        val skinSamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_SKIN }
        LOG.info("Found ${samples.size} temperature samples for '$deviceName': ${bodySamples.size} body, ${skinSamples.size} skin, in slice $sliceStartBoundary to $sliceEndBoundary.")

        val recordsToInsert = mutableListOf<Record>()
        var totalRecordsSkipped = 0
        val baselineFailures = mutableListOf<Throwable>()
        val recordVersion = runContext.nextRecordVersion()

        if (canWriteBodyTemp && bodySamples.isNotEmpty()) {
            LOG.info("Processing ${bodySamples.size} body temperature samples for '$deviceName'.")
            for (sample in bodySamples) {
                val timestamp = Instant.ofEpochMilli(sample.timestamp)
                if (!isWithinSliceWriteRange(timestamp, sliceStartBoundary, sliceEndBoundary)) {
                    LOG.trace(
                        "Skipping Body Temperature sample for device '{}' at {} (value: {}°C) as it's outside the write range ({} - {}].",
                        deviceName,
                        timestamp,
                        sample.temperature,
                        sliceStartBoundary,
                        sliceEndBoundary
                    )
                    continue
                }

                val sampleTemp = sample.temperature.toDouble()
                if (sampleTemp !in MIN_PLAUSIBLE_BODY_TEMP_C..MAX_PLAUSIBLE_BODY_TEMP_C || !sampleTemp.isFinite()) {
                    LOG.skipOutOfRange(
                        deviceName,
                        "BodyTemperature",
                        "${sample.temperature}°C",
                        "$MIN_PLAUSIBLE_BODY_TEMP_C..$MAX_PLAUSIBLE_BODY_TEMP_C °C"
                    )
                    totalRecordsSkipped++
                    continue
                }
                val measurementLocation = sample.temperatureLocation.takeIf {
                    it in TemperatureSample.LOCATION_UNKNOWN..TemperatureSample.LOCATION_WRIST
                } ?: TemperatureSample.LOCATION_UNKNOWN
                recordsToInsert.add(
                    BodyTemperatureRecord(
                        time = timestamp,
                        zoneOffset = offset.rules.getOffset(timestamp),
                        temperature = Temperature.celsius(sampleTemp),
                        measurementLocation = measurementLocation,
                        metadata = bodyTemperatureRecordMetadata(metadata, sample.timestamp, recordVersion)
                    )
                )
            }
        } else if (bodySamples.isNotEmpty()) {
            LOG.info("Skipping BodyTemperatureRecord sync for ${bodySamples.size} samples for '$deviceName'; specific permission not granted.")
        }

        var totalRecordsSynced = 0

        if (canWriteSkinTemp && skinSamples.isNotEmpty()) {
            LOG.info("Processing ${skinSamples.size} skin temperature samples for '$deviceName'.")

            val skinSamplesInSlice = skinSamples.filter {
                val ts = Instant.ofEpochMilli(it.timestamp)
                isWithinSliceWriteRange(ts, sliceStartBoundary, sliceEndBoundary)
            }
            val validSkinSamplesInSlice = skinSamplesInSlice.filter {
                val tempC = it.temperature.toDouble()
                tempC.isFinite() && tempC in MIN_PLAUSIBLE_SKIN_TEMP_C..MAX_PLAUSIBLE_SKIN_TEMP_C
            }.sortedBy { it.timestamp }
            totalRecordsSkipped += skinSamplesInSlice.size - validSkinSamplesInSlice.size

            if (validSkinSamplesInSlice.isNotEmpty()) {
                val baselineCalculator = SkinBaselineCalculator(deviceAddress)
                val samplesByUtcDate = validSkinSamplesInSlice.groupBy {
                    Instant.ofEpochMilli(it.timestamp).truncatedTo(ChronoUnit.DAYS)
                }.toSortedMap()

                for ((utcDateStart, _) in samplesByUtcDate) {
                    val nextUtcDateStart = utcDateStart.plus(1, ChronoUnit.DAYS)
                    val fullDateSkinSamples = try {
                        sampleReader.temperatureSamples(
                            gbDevice,
                            utcDateStart.toEpochMilli(),
                            nextUtcDateStart.toEpochMilli()
                        ).filter { sample ->
                            val timestamp = Instant.ofEpochMilli(sample.timestamp)
                            sample.temperatureType == TemperatureSample.TYPE_SKIN &&
                                !timestamp.isBefore(utcDateStart) && timestamp.isBefore(nextUtcDateStart) &&
                                sample.temperature.toDouble().let { temperature ->
                                    temperature.isFinite() &&
                                        temperature in MIN_PLAUSIBLE_SKIN_TEMP_C..MAX_PLAUSIBLE_SKIN_TEMP_C
                                }
                        }.sortedBy { it.timestamp }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LOG.warn(
                            "Failed to load full-day skin temperature samples for device '{}' on {}; skipping skin record for this date.",
                            deviceName,
                            utcDateStart,
                            e
                        )
                        baselineFailures += e
                        continue
                    }
                    if (fullDateSkinSamples.isEmpty()) continue

                    val baseline = try {
                        baselineCalculator.baselineForDay(
                            utcDateStart,
                            gbDevice,
                            sampleReader
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LOG.warn(
                            "Failed to calculate skin temperature baseline for device '{}' on {}; skipping skin records for this date.",
                            deviceName,
                            utcDateStart,
                            e
                        )
                        baselineFailures += e
                        continue
                    }
                    val recordStartTime = Instant.ofEpochMilli(fullDateSkinSamples.first().timestamp)
                    val lastSampleTime = Instant.ofEpochMilli(fullDateSkinSamples.last().timestamp)
                    val recordEndTime = minOf(
                        lastSampleTime.plusSeconds(1),
                        nextUtcDateStart
                    )
                    val deltas = skinDeltas(fullDateSkinSamples, baseline, deviceName)
                    totalRecordsSkipped += fullDateSkinSamples.size - deltas.size

                    if (deltas.isNotEmpty()) {
                        recordsToInsert.add(
                            SkinTemperatureRecord(
                                startTime = recordStartTime,
                                startZoneOffset = offset.rules.getOffset(recordStartTime),
                                endTime = recordEndTime,
                                endZoneOffset = offset.rules.getOffset(recordEndTime),
                                deltas = deltas,
                                baseline = Temperature.celsius(baseline),
                                metadata = skinTemperatureRecordMetadata(
                                    metadata,
                                    utcDateStart.toEpochMilli(),
                                    recordVersion
                                )
                            )
                        )
                    }
                }
            } else {
                LOG.info("No valid skin temperature samples (plausible and within slice) found for '$deviceName' in slice $sliceStartBoundary - $sliceEndBoundary.")
            }
        } else if (skinSamples.isNotEmpty()) {
            LOG.info(
                "Skipping SkinTemperatureRecord sync for ${skinSamples.size} samples for '$deviceName'; permission granted={}, feature available={}.",
                canWriteSkinTempPermission,
                isSkinTemperatureFeatureAvailable
            )
        }

        if (recordsToInsert.isEmpty()) {
            LOG.info("No temperature records (Body/Skin) to insert for '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after filtering and permission checks.")
            return SyncerStatistics(
                recordsSynced = 0,
                recordsSkipped = totalRecordsSkipped,
                recordKind = if (canWriteBodyTemp && bodySamples.isNotEmpty()) {
                    RecordType.BODY_TEMPERATURE
                } else {
                    RecordType.SKIN_TEMPERATURE
                },
                failures = baselineFailures
            )
        }

        LOG.info("Attempting to insert ${recordsToInsert.size} TemperatureRecord(s) (Body/Skin) for '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        val invalidRecords = runContext.recordWriter.insertRecords(recordsToInsert, healthConnectClient)

        totalRecordsSynced += recordsToInsert.size - invalidRecords

        LOG.info("Successfully inserted TemperatureRecord(s) (Body/Skin) for '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        LOG.info("Temperature sync completed for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Total synced: $totalRecordsSynced")
        return buildStatistics(
            recordsToInsert,
            totalRecordsSkipped + invalidRecords,
            baselineFailures,
            latestAllowedCheckpoint = sliceEndBoundary,
            invalidRecords = invalidRecords
        )
    }

    // Builds the slice result, including the checkpoint. The orchestrator only advances the
    // persisted sync cursor from that field; omitting it freezes the cursor and re-inserts the whole
    // span every run. Body records are point-in-time, skin records are intervals, so the cursor takes
    // the furthest forward edge of either kind.
    internal fun buildStatistics(
        insertedRecords: List<Record>,
        recordsSkipped: Int,
        failures: List<Throwable> = emptyList(),
        latestAllowedCheckpoint: Instant? = null,
        invalidRecords: Int = 0
    ): SyncerStatistics {
        val latestRecordTime = insertedRecords.mapNotNull {
            when (it) {
                is BodyTemperatureRecord -> it.time
                is SkinTemperatureRecord -> it.deltas.lastOrNull()?.time
                else -> null
            }
        }.maxOrNull()
        val latest = latestRecordTime?.let { recordTime ->
            latestAllowedCheckpoint?.let { minOf(recordTime, it) } ?: recordTime
        }
        return SyncerStatistics(
            recordsSynced = insertedRecords.size - invalidRecords,
            recordsSkipped = recordsSkipped,
            recordKind = if (insertedRecords.isNotEmpty() &&
                insertedRecords.all { it is SkinTemperatureRecord }
            ) {
                RecordType.SKIN_TEMPERATURE
            } else {
                RecordType.BODY_TEMPERATURE
            },
            checkpoint = latest,
            failures = failures
        )
    }

    /**
     * Health Connect stores each skin temperature as its difference from the record's baseline,
     * so readers get the temperature back as baseline + delta.
     */
    internal fun skinDeltas(
        samples: List<TemperatureSample>,
        baselineC: Double,
        deviceName: String
    ): List<SkinTemperatureRecord.Delta> {
        val deltas = mutableListOf<SkinTemperatureRecord.Delta>()
        for (sample in samples) {
            val deltaValue = sample.temperature.toDouble() - baselineC
            if (deltaValue !in -30.0..30.0 || !deltaValue.isFinite()) {
                LOG.skipOutOfRange(deviceName, "SkinTemperatureDelta", deltaValue, "-30..30 °C")
                continue
            }
            deltas.add(
                SkinTemperatureRecord.Delta(
                    time = Instant.ofEpochMilli(sample.timestamp),
                    delta = TemperatureDelta.celsius(deltaValue)
                )
            )
        }
        return deltas
    }


}
