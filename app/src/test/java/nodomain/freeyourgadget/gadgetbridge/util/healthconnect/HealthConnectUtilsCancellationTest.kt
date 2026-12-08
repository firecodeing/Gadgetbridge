package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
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
import androidx.health.connect.client.units.Volume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.HydrationSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHydrationSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.HydrationSyncer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

class HealthConnectUtilsCancellationTest : TestBase() {
    @Test
    fun `given an insert cancellation when inserting records then it is rethrown without retrying`() = runBlocking {
        val cancellation = CancellationException("Worker stopped")
        val client = CancellationClient(cancellation)

        val thrown = try {
            HealthConnectUtils.insertRecords(listOf(hydrationRecord()), client)
            null
        } catch (e: CancellationException) {
            e
        }

        assertSame(cancellation, thrown)
        assertEquals(1, client.insertAttempts)
    }

    @Test
    fun `given a delete cancellation when syncing hydration then it is rethrown`() = runBlocking {
        val cancellation = CancellationException("Worker stopped")
        val client = CancellationClient(deleteCancellation = cancellation)
        val sampleTimestamp = Instant.parse("2024-01-01T12:00:00Z").toEpochMilli()
        val day = 20240101
        val sample = Mockito.mock(GenericHydrationSample::class.java)
        Mockito.`when`(sample.timestamp).thenReturn(sampleTimestamp)
        Mockito.`when`(sample.day).thenReturn(day)

        val deviceCoordinator = Mockito.mock(DeviceCoordinator::class.java)
        val provider = Mockito.mock(HydrationSampleProvider::class.java)
        val device = object : GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST) {
            override fun getDeviceCoordinator(): DeviceCoordinator = deviceCoordinator
        }
        val sliceStart = Instant.parse("2024-01-01T00:00:00Z")
        val sliceEnd = Instant.parse("2024-01-02T00:00:00Z")
        Mockito.`when`(
            deviceCoordinator.getHydrationSampleProvider(Mockito.eq(device), Mockito.any(DaoSession::class.java))
        ).thenReturn(provider)
        Mockito.`when`(provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli()))
            .thenReturn(listOf(sample))
        Mockito.`when`(provider.getLastEntry(day)).thenReturn(sample)
        Mockito.`when`(provider.getDayTotal(day)).thenReturn(0.0)

        val thrown = try {
            HydrationSyncer.sync(
                healthConnectClient = client,
                gbDevice = device,
                metadata = Metadata.manualEntry(
                    Device(manufacturer = "Test", model = "Test", type = Device.TYPE_WATCH)
                ),
                offset = ZoneId.of("UTC"),
                sliceStartBoundary = sliceStart,
                sliceEndBoundary = sliceEnd,
                grantedPermissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
            )
            null
        } catch (e: CancellationException) {
            e
        }

        assertSame(cancellation, thrown)
        assertEquals(1, client.deleteAttempts)
    }

    private fun hydrationRecord() = HydrationRecord(
        startTime = Instant.ofEpochSecond(1),
        startZoneOffset = ZoneOffset.UTC,
        endTime = Instant.ofEpochSecond(2),
        endZoneOffset = ZoneOffset.UTC,
        volume = Volume.milliliters(100.0),
        metadata = Metadata.manualEntry(
            Device(manufacturer = "Test", model = "Test", type = Device.TYPE_WATCH)
        )
    )

    private class CancellationClient(
        private var insertCancellation: CancellationException? = null,
        private var deleteCancellation: CancellationException? = null
    ) : HealthConnectClient {
        var insertAttempts = 0
            private set
        var deleteAttempts = 0
            private set

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            insertAttempts++
            insertCancellation?.let {
                insertCancellation = null
                throw it
            }
            return InsertRecordsResponse(records.map { "id" })
        }

        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) {
            deleteAttempts++
            deleteCancellation?.let {
                deleteCancellation = null
                throw it
            }
        }

        override val permissionController: PermissionController get() = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) = throw NotImplementedError()
        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> = throw NotImplementedError()
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> = throw NotImplementedError()
        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest): List<AggregationResultGroupedByDuration> = throw NotImplementedError()
        override suspend fun aggregateGroupByPeriod(request: AggregateGroupByPeriodRequest): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()
        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}