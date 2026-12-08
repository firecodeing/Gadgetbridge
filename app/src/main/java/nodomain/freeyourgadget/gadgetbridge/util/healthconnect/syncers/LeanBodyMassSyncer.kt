/*  Copyright (C) 2026 Thomas Kuehne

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
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal object LeanBodyMassSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(LeanBodyMassSyncer::class.java)

    // Keep this identity aligned with BodyCompositionSyncer so a measured value upserts its estimate.
    private const val RECORD_TYPE = "LeanBodyMassRecord"
    private const val MAX_LEAN_BODY_MASS_KG = 1000.0

    internal data class ConversionResult(
        val records: List<LeanBodyMassRecord>,
        val skippedCount: Int
    )

    override suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName
        if (HealthPermission.getWritePermission(LeanBodyMassRecord::class) !in grantedPermissions) {
            logger.info("Skipping $RECORD_TYPE sync for device '$deviceName'; $RECORD_TYPE permission not granted.")
            return SyncerStatistics(recordType = RECORD_TYPE)
        }

        val leanBodyMassSamples = try {
            GBApplication.acquireDbReadOnly().use { db ->
                val metricProvider = gbDevice.deviceCoordinator.getMetricsSampleProvider(gbDevice, db.daoSession)
                if (metricProvider == null) {
                    logger.info("$RECORD_TYPE sample provider not available for device '$deviceName'.")
                    return SyncerStatistics(recordType = RECORD_TYPE)
                }

                metricProvider.getAllSamples(
                    MetricSample.Metric.GENERIC_LEAN_BODY_MASS,
                    sliceStartBoundary.toEpochMilli(),
                    sliceEndBoundary.toEpochMilli()
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                "Error fetching $RECORD_TYPE samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                e
            )
        }

        val conversion = convertSamples(
            samples = leanBodyMassSamples,
            metadata = metadata,
            offset = offset,
            sliceStartBoundary = sliceStartBoundary,
            sliceEndBoundary = sliceEndBoundary,
            version = System.currentTimeMillis(),
            deviceName = deviceName
        )

        if (conversion.records.isEmpty()) {
            return SyncerStatistics(recordsSkipped = conversion.skippedCount, recordType = RECORD_TYPE)
        }

        HealthConnectUtils.insertRecords(conversion.records, healthConnectClient)
        return SyncerStatistics(
            recordsSynced = conversion.records.size,
            recordsSkipped = conversion.skippedCount,
            recordType = RECORD_TYPE,
            latestRecordTimestamp = conversion.records.maxOfOrNull { it.time }
        )
    }

    internal fun convertSamples(
        samples: List<GenericMetricSample>,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        version: Long,
        deviceName: String
    ): ConversionResult {
        val records = mutableListOf<LeanBodyMassRecord>()
        var skippedCount = 0

        samplesWithinWriteRange(samples, sliceStartBoundary, sliceEndBoundary).forEach { sample ->
            val record = convertSample(
                sample = sample,
                offset = offset.rules.getOffset(Instant.ofEpochMilli(sample.timestamp)),
                metadata = metadata,
                deviceName = deviceName,
                version = version
            )
            if (record == null) {
                skippedCount++
            } else {
                records.add(record)
            }
        }

        return ConversionResult(records, skippedCount)
    }

    internal fun convertSample(
        sample: GenericMetricSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        version: Long = System.currentTimeMillis()
    ): LeanBodyMassRecord? {
        if (sample.metric != MetricSample.Metric.GENERIC_LEAN_BODY_MASS) {
            return null
        }

        val leanBodyMassKg = sample.metricScore
        if (leanBodyMassKg <= 0.0 || leanBodyMassKg > MAX_LEAN_BODY_MASS_KG || !leanBodyMassKg.isFinite()) {
            logger.skipOutOfRange(deviceName, "LeanBodyMass", leanBodyMassKg, ">0..$MAX_LEAN_BODY_MASS_KG kg")
            return null
        }

        return LeanBodyMassRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            mass = Mass.kilograms(leanBodyMassKg),
            metadata = clientRecordMetadata(metadata, RECORD_TYPE, sample.timestamp, version)
        )
    }
}