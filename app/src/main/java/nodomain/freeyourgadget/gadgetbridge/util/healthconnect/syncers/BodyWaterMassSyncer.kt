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
import androidx.health.connect.client.records.BodyWaterMassRecord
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

internal object BodyWaterMassSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(BodyWaterMassSyncer::class.java)

    // Keep this identity aligned with BodyCompositionSyncer so a measured value upserts its estimate.
    private const val RECORD_TYPE = "BodyWaterMassRecord"
    private const val MAX_BODY_WATER_KG = 1000.0

    internal data class ConversionResult(
        val records: List<BodyWaterMassRecord>,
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
        if (HealthPermission.getWritePermission(BodyWaterMassRecord::class) !in grantedPermissions) {
            logger.info("Skipping $RECORD_TYPE sync for device '$deviceName'; $RECORD_TYPE permission not granted.")
            return SyncerStatistics(recordType = RECORD_TYPE)
        }

        val bodyWaterSamples = try {
            GBApplication.acquireDbReadOnly().use { db ->
                val metricProvider = gbDevice.deviceCoordinator.getMetricsSampleProvider(gbDevice, db.daoSession)
                if (metricProvider == null) {
                    logger.info("$RECORD_TYPE sample provider not available for device '$deviceName'.")
                    return SyncerStatistics(recordType = RECORD_TYPE)
                }

                metricProvider.getAllSamples(
                    MetricSample.Metric.GENERIC_BODY_WATER_MASS,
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

        val now = System.currentTimeMillis()
        val conversion = convertSamples(
            samples = bodyWaterSamples,
            metadata = metadata,
            offset = offset,
            sliceStartBoundary = sliceStartBoundary,
            sliceEndBoundary = sliceEndBoundary,
            version = now,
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
        val records = mutableListOf<BodyWaterMassRecord>()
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
    ): BodyWaterMassRecord? {
        if (sample.metric != MetricSample.Metric.GENERIC_BODY_WATER_MASS) {
            return null
        }

        val bodyWaterMassKg = sample.metricScore
        if (bodyWaterMassKg <= 0.0 || bodyWaterMassKg > MAX_BODY_WATER_KG || !bodyWaterMassKg.isFinite()) {
            logger.skipOutOfRange(deviceName, "BodyWaterMass", bodyWaterMassKg, ">0..$MAX_BODY_WATER_KG kg")
            return null
        }

        return BodyWaterMassRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            mass = Mass.kilograms(bodyWaterMassKg),
            metadata = clientRecordMetadata(metadata, RECORD_TYPE, sample.timestamp, version)
        )
    }
}