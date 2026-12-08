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
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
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

internal object HeightSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(HeightSyncer::class.java)

    private const val RECORD_TYPE = "HeightRecord"
    private const val MAX_HEIGHT_METERS = 3.0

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
        if (HealthPermission.getWritePermission(HeightRecord::class) !in grantedPermissions) {
            logger.info("Skipping $RECORD_TYPE sync for device '$deviceName'; $RECORD_TYPE permission not granted.")
            return SyncerStatistics(recordType = RECORD_TYPE)
        }

        val samples = try {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = gbDevice.deviceCoordinator.getMetricsSampleProvider(gbDevice, db.daoSession)
                if (provider == null) {
                    logger.info("$RECORD_TYPE sample provider not available for device '$deviceName'.")
                    return SyncerStatistics(recordType = RECORD_TYPE)
                }
                provider.getAllSamples(
                    MetricSample.Metric.GENERIC_USER_HEIGHT,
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

        val relevantSamples = samplesWithinWriteRange(samples, sliceStartBoundary, sliceEndBoundary)
        if (relevantSamples.isEmpty()) {
            logger.info("No $RECORD_TYPE samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(recordType = RECORD_TYPE)
        }

        val version = System.currentTimeMillis()
        var skippedCount = 0
        val records = relevantSamples.mapNotNull { sample ->
            val sampleTime = Instant.ofEpochMilli(sample.timestamp)
            convertSample(
                sample = sample,
                offset = offset.rules.getOffset(sampleTime),
                metadata = metadata,
                deviceName = deviceName,
                version = version
            ) ?: run {
                skippedCount++
                null
            }
        }

        if (records.isEmpty()) {
            return SyncerStatistics(recordsSkipped = skippedCount, recordType = RECORD_TYPE)
        }

        HealthConnectUtils.insertRecords(records, healthConnectClient)
        return SyncerStatistics(
            recordsSynced = records.size,
            recordsSkipped = skippedCount,
            recordType = RECORD_TYPE,
            latestRecordTimestamp = records.maxOfOrNull { it.time }
        )
    }

    internal fun convertSample(
        sample: GenericMetricSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        version: Long = System.currentTimeMillis()
    ): HeightRecord? {
        if (sample.metric != MetricSample.Metric.GENERIC_USER_HEIGHT) {
            return null
        }

        val heightMeters = sample.metricScore
        if (heightMeters <= 0.0 || heightMeters > MAX_HEIGHT_METERS || !heightMeters.isFinite()) {
            logger.skipOutOfRange(deviceName, "Height", heightMeters, ">0..$MAX_HEIGHT_METERS m")
            return null
        }

        return HeightRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            height = Length.meters(heightMeters),
            metadata = clientRecordMetadata(metadata, "height", sample.timestamp, version)
        )
    }
}