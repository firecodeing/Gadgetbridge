package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.XiaomiDailySummarySampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.watches.MiBand8Coordinator
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState
import nodomain.freeyourgadget.gadgetbridge.entities.XiaomiDailySummarySample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/**
 * The orchestrator skips a data type whose range does not satisfy start < end. These tests pin the
 * ranges resolved by [HealthConnectUtils.getSyncTimestampRange] for resting heart rate and metrics.
 */
class SyncTimestampRangeTest : TestBase() {
    private val coordinator = MiBand8Coordinator()
    private val dataType = HealthConnectPermissionManager.HealthConnectDataType.RESTING_HEART_RATE
    private val sampleMillis = 1_780_000_000_000L

    private lateinit var device: GBDevice

    @Before
    fun setUpDevice() {
        device = createDummyGDevice("00:00:00:00:00:41")
        DBHelper.getDevice(device, daoSession)
        XiaomiDailySummarySampleProvider(device, daoSession).persistSamples(
            listOf(XiaomiDailySummarySample().apply {
                timestamp = sampleMillis
                steps = 1000
                hrResting = 58
            }),
            context
        )
    }

    private fun range(): Pair<Instant, Instant> {
        val range = HealthConnectUtils.getSyncTimestampRange(context, device, coordinator, dataType)
        assertNotNull(range)
        return range!!
    }

    @Test
    fun singleSampleWithoutSyncState_givesANonEmptyRange() {
        val (start, end) = range()
        assertEquals(Instant.ofEpochMilli(sampleMillis), end)
        assertTrue("start $start must precede end $end", start.isBefore(end))
    }

    @Test
    fun legacySecondsCursor_convertsToMillis() {
        assertEquals(sampleMillis, HealthConnectUtils.storedSyncCursorToMillis(sampleMillis / 1000))
    }

    @Test
    fun millisecondCursor_isUnchanged() {
        assertEquals(sampleMillis, HealthConnectUtils.storedSyncCursorToMillis(sampleMillis))
    }

    @Test
    fun cursorRoundTrip_keepsMilliseconds() {
        val cursor = Instant.ofEpochMilli(sampleMillis + 700L)
        val roundTripped = Instant.ofEpochMilli(
            HealthConnectUtils.storedSyncCursorToMillis(HealthConnectUtils.syncCursorToStored(cursor))
        )
        assertEquals(cursor, roundTripped)
    }

    @Test
    fun legacyCursorThreshold_classifiesSecondsAndMillis() {
        assertEquals(99_999_999_999L * 1000L, HealthConnectUtils.storedSyncCursorToMillis(99_999_999_999L))
        assertEquals(100_000_000_000L, HealthConnectUtils.storedSyncCursorToMillis(100_000_000_000L))
    }

    @Test
    fun millisecondCursorRow_isReadAsMilliseconds() {
        val deviceId = DBHelper.getDevice(device, daoSession).id!!
        val cursor = Instant.ofEpochMilli(sampleMillis + 700L)
        daoSession.healthConnectSyncStateDao.insertOrReplace(
            HealthConnectSyncState(deviceId, dataType.name, cursor.toEpochMilli())
        )
        assertEquals(cursor, range().first)
    }

    @Test
    fun singleSampleAlreadySynced_givesAnEmptyRange() {
        val deviceId = DBHelper.getDevice(device, daoSession).id!!
        daoSession.healthConnectSyncStateDao.insertOrReplace(
            HealthConnectSyncState(deviceId, dataType.name, sampleMillis / 1000)
        )

        val (start, end) = range()
        assertEquals(start, end)
    }

    @Test
    fun boneMassRange_usesOnlyBoneMassMetrics() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_BONE_MASS, 3.2)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis + 5_000
                        setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
                    }
                ),
                context
            )
        )

        val boneMassRange = HealthConnectUtils.getSyncTimestampRange(
            context,
            device,
            coordinator,
            HealthConnectPermissionManager.HealthConnectDataType.BONE_MASS
        )

        assertNotNull(boneMassRange)
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), boneMassRange!!.first)
        assertEquals(Instant.ofEpochMilli(sampleMillis), boneMassRange.second)
    }

    @Test
    fun leanBodyMassRange_usesOnlyLeanBodyMassMetrics() {
        val metricProvider = GenericMetricSampleProvider(device, daoSession)
        assertTrue(
            metricProvider.persistSamples(
                listOf(
                    GenericMetricSample().apply {
                        timestamp = sampleMillis
                        setMetric(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, 62.4)
                    },
                    GenericMetricSample().apply {
                        timestamp = sampleMillis + 5_000
                        setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
                    }
                ),
                context
            )
        )

        val leanBodyMassRange = HealthConnectUtils.getSyncTimestampRange(
            context,
            device,
            coordinator,
            HealthConnectPermissionManager.HealthConnectDataType.LEAN_BODY_MASS
        )

        assertNotNull(leanBodyMassRange)
        assertEquals(Instant.ofEpochMilli(sampleMillis - 1_000), leanBodyMassRange!!.first)
        assertEquals(Instant.ofEpochMilli(sampleMillis), leanBodyMassRange.second)
    }
}
