/*  Copyright (C) 2026 ggrensteiner, Thomas Kuehne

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
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Synchronizes body composition estimates to Health Connect.
 *
 * Gadgetbridge stores the raw bio-impedance of weight measurements but derives the body
 * composition values on the fly whenever they are displayed; nothing is persisted. This
 * syncer recomputes the same estimates  for every weight
 * sample carrying an impedance and writes them to the Health Connect record types that
 * exist for the individual values:
 *
 * - [BodyFatRecord] from the body fat percentage
 * - [BodyWaterMassRecord] from the body water percentage and the sample's weight
 * - [BoneMassRecord] from the estimated bone mass
 * - [LeanBodyMassRecord] from the fat-free mass implied by the body fat percentage
 * - [BasalMetabolicRateRecord] from the estimated basal metabolic rate
 *
 * Samples without an impedance (plain weight scales) or with an implausible impedance
 * produce no records and are counted as skipped. The estimates are only as good as the
 * single-frequency BIA reading, so consumers should treat them as a trend, not a
 * medical measurement.
 */
internal object BodyCompositionSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(BodyCompositionSyncer::class.java)

    private val reportCategory = ReportCategory.BODY_COMPOSITION
    private const val MAX_BODY_COMPOSITION_MASS_KG = 1_000.0
    private const val MIN_BODY_FAT_PERCENT_EXCLUSIVE = 0.0
    private const val MAX_BODY_FAT_PERCENT_EXCLUSIVE = 100.0
    private const val MIN_BASAL_METABOLIC_RATE_KCAL_PER_DAY = 1
    private const val MAX_BASAL_METABOLIC_RATE_KCAL_PER_DAY = 10_000

    /**
     * A derivable Health Connect record type: the write permission guarding it and the
     * closure turning an estimate into a record. A closure returning null skips that
     * type for the sample (e.g. a value outside its plausible range).
     */
    private data class CompositionRecordDefinition(
        val recordType: RecordType,
        val build: (Instant, ZoneOffset, Metadata, BodyCompositionCalculator.BodyComposition, Float) -> Record?
    )

    private val recordTypes: List<CompositionRecordDefinition> = listOf(
        CompositionRecordDefinition(RecordType.BODY_FAT) { time, offset, metadata, composition, _ ->
            val bodyFatPercent = composition.bodyFatPercent.toDouble()
            if (bodyFatPercent.isFinite() &&
                bodyFatPercent > MIN_BODY_FAT_PERCENT_EXCLUSIVE &&
                bodyFatPercent < MAX_BODY_FAT_PERCENT_EXCLUSIVE
            ) {
                BodyFatRecord(time, offset, Percentage(bodyFatPercent), metadata)
            } else {
                null
            }
        },
        CompositionRecordDefinition(RecordType.BODY_WATER_MASS) { time, offset, metadata, composition, weightKg ->
            val waterKg = weightKg * composition.bodyWaterPercent / 100f
            if (waterKg.isFinite() && waterKg > 0f && waterKg <= weightKg && waterKg <= MAX_BODY_COMPOSITION_MASS_KG) {
                BodyWaterMassRecord(time, offset, Mass.kilograms(waterKg.toDouble()), metadata)
            } else {
                null
            }
        },
        CompositionRecordDefinition(RecordType.BONE_MASS) { time, offset, metadata, composition, _ ->
            val boneMassKg = composition.boneMassKg
            if (boneMassKg.isFinite() && boneMassKg > 0f && boneMassKg <= MAX_BODY_COMPOSITION_MASS_KG) {
                BoneMassRecord(time, offset, Mass.kilograms(boneMassKg.toDouble()), metadata)
            } else {
                null
            }
        },
        CompositionRecordDefinition(RecordType.LEAN_BODY_MASS) { time, offset, metadata, composition, weightKg ->
            val leanKg = weightKg * (100f - composition.bodyFatPercent) / 100f
            if (leanKg.isFinite() && leanKg > 0f && leanKg <= weightKg && leanKg <= MAX_BODY_COMPOSITION_MASS_KG) {
                LeanBodyMassRecord(time, offset, Mass.kilograms(leanKg.toDouble()), metadata)
            } else {
                null
            }
        },
        CompositionRecordDefinition(RecordType.BASAL_METABOLIC_RATE) { time, offset, metadata, composition, _ ->
            if (composition.basalMetabolicRate in MIN_BASAL_METABOLIC_RATE_KCAL_PER_DAY..MAX_BASAL_METABOLIC_RATE_KCAL_PER_DAY) {
                BasalMetabolicRateRecord(
                    time,
                    offset,
                    Power.kilocaloriesPerDay(composition.basalMetabolicRate.toDouble()),
                    metadata
                )
            } else {
                null
            }
        }
    )

    /**
     * Builds the Health Connect records derivable from a single impedance measurement.
     * Only the record types guarded by a permission in [grantedPermissions] are built,
     * and a record type is skipped for the sample when its value is not usable.
     *
     * Each record is stamped with a stable [clientRecordId] (per record type and sample
     * timestamp) so re-emitting the same sample upserts instead of duplicating; [version]
     * is the run's wall-clock so a later sync outranks the value it previously wrote.
     */
    internal fun buildRecords(
        timestamp: Instant,
        offset: ZoneOffset,
        metadata: Metadata,
        composition: BodyCompositionCalculator.BodyComposition,
        weightKg: Float,
        grantedPermissions: Set<String>,
        version: Long
    ): List<Record> = recordTypes
        .filter { type -> type.recordType.writePermissions.any { it in grantedPermissions } }
        .mapNotNull { type ->
            val stampedMetadata = clientRecordMetadata(metadata, type.recordType, timestamp.toEpochMilli(), version)
            type.build(timestamp, offset, stampedMetadata, composition, weightKg)
        }

    override suspend fun sync(slice: SyncSliceContext, sampleReader: HealthConnectSampleReader): SyncerStatistics =
        syncWithRunContext(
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

        // Only the record types the user has granted write permission for
        val enabledTypes =
            recordTypes.filter { type -> type.recordType.writePermissions.any { it in grantedPermissions } }
        if (enabledTypes.isEmpty()) {
            logger.info("Skipping BodyComposition sync for device '$deviceName'; no body composition permissions granted.")
            return SyncerStatistics(
                reportCategory = reportCategory,
                skippedReason = "Missing write permission for BodyComposition"
            )
        }

        // Fetch weight samples (the only source of impedance data)
        val samples = try {
            sampleReader.bodyCompositionSamples(
                gbDevice,
                sliceStartBoundary.toEpochMilli(),
                sliceEndBoundary.toEpochMilli()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error fetching weight samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                cause = e
            )
        }

        if (samples.isEmpty()) {
            logger.info("No weight samples found by provider for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(reportCategory = reportCategory)
        }

        logger.info("Processing ${samples.size} weight samples for BodyComposition for device '$deviceName'.")

        // clientRecordVersion: every record in this slice shares the run's wall-clock so a
        // later sync always outranks the value it previously wrote for a sample. HC keeps the
        // highest version on a clientRecordId collision, so the freshest re-read wins.
        val recordVersion = runContext.nextRecordVersion()

        var skippedCount = 0
        var latestSyncedTimestamp: Instant? = null
        val recordsToInsert = mutableListOf<Record>()

        samples.forEach { sampleInput ->
            val sample = sampleInput.weight
            val timestamp = Instant.ofEpochMilli(sample.timestamp)
            if (!isWithinSliceWriteRange(timestamp, sliceStartBoundary, sliceEndBoundary)) {
                logger.trace(
                    "Skipping weight sample at {} as it's outside the slice {} - {}.",
                    timestamp, sliceStartBoundary, sliceEndBoundary
                )
                return@forEach
            }

            val composition = sampleInput.composition
            if (composition == null) {
                // No impedance, or the estimate is implausible
                skippedCount++
                return@forEach
            }

            val sampleOffset = offset.rules.getOffset(timestamp)
            val records = buildRecords(
                timestamp,
                sampleOffset,
                metadata,
                composition,
                sample.getWeightKg(),
                grantedPermissions,
                recordVersion
            )
            if (records.isEmpty()) {
                skippedCount++
            } else {
                recordsToInsert.addAll(records)
                if (latestSyncedTimestamp == null || timestamp.isAfter(latestSyncedTimestamp)) {
                    latestSyncedTimestamp = timestamp
                }
            }
        }

        if (recordsToInsert.isEmpty()) {
            logger.info("No valid BodyComposition records to insert for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after processing samples.")
            return SyncerStatistics(recordsSkipped = skippedCount, reportCategory = reportCategory)
        }

        // Insert records
        logger.info("Attempting to insert ${recordsToInsert.size} BodyComposition record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        val invalidRecords = runContext.recordWriter.insertRecords(recordsToInsert, healthConnectClient)

        logger.info("Successfully inserted ${recordsToInsert.size - invalidRecords} BodyComposition record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary; skipped $invalidRecords invalid.")
        return SyncerStatistics(
            recordsSynced = recordsToInsert.size - invalidRecords,
            recordsSkipped = skippedCount + invalidRecords,
            reportCategory = reportCategory,
            checkpoint = latestSyncedTimestamp
        )
    }
}
