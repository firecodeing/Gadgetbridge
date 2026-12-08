package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectSyncOutcomeTest : TestBase() {

    @Test
    fun `formatSyncStatusMessage prefixes timestamp`() {
        val message = "Test sync message"
        val formatted = HealthConnectUtils.formatSyncStatusMessage(message)
        assertTrue(formatted.endsWith(": $message"))
        assertTrue(formatted.matches(Regex("""\d{2}:\d{2}:\d{2}: Test sync message""")))
    }

    @Test
    fun `given no devices selected when healthConnectDataSync runs then outcome is success`() = runBlocking {
        GBApplication.getPrefs().preferences.edit()
            .putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, emptySet())
            .commit()

        val client = Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java)
        val utils = HealthConnectUtils()
        val outcome = utils.healthConnectDataSync(
            context = context,
            healthConnectClient = client,
            summaryCallback = null
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
    }

    @Test
    fun `given no permissions when healthConnectDataSync runs then outcome is permanent failure`() = runBlocking {
        GBApplication.getPrefs().preferences.edit()
            .putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, setOf("00:11:22:33:44:55"))
            .putStringSet(HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, emptySet())
            .commit()

        val client = Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java)
        val utils = HealthConnectUtils()
        val outcome = utils.healthConnectDataSync(
            context = context,
            healthConnectClient = client,
            summaryCallback = null
        )

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
    }

    @Test
    fun `given missing device when healthConnectDataSync runs then outcome is success with handled skips`() = runBlocking {
        GBApplication.getPrefs().preferences.edit()
            .putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, setOf("00:11:22:33:44:55"))
            .putStringSet(HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, setOf("android.permission.health.WRITE_STEPS"))
            .commit()

        val client = Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java)
        val utils = HealthConnectUtils()
        val outcome = utils.healthConnectDataSync(
            context = context,
            healthConnectClient = client,
            summaryCallback = null
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        val stats = (outcome as HealthConnectSyncOutcome.Success).statistics
        assertTrue(stats != null && stats.success)
        assertTrue(stats != null && stats.dataTypesSkipped > 0)
    }

    @Test
    fun `SyncStatistics derives error types and success from the stored map`() {
        val permError = SyncException("Permission denied", SecurityException("No write permission"))
        val stats = SyncStatistics(
            dataTypesProcessed = 1,
            dataTypesSkipped = 0,
            recordsSyncedByType = emptyMap(),
            errorsByDataType = mapOf("ACTIVITY" to permError)
        )

        val permissionError = stats.errorsByDataType.values.firstOrNull {
            it is SecurityException || it.cause is SecurityException
        }

        assertTrue(permissionError != null)
        assertTrue(permissionError?.cause is SecurityException)
        assertEquals(setOf("ACTIVITY"), stats.dataTypesWithErrors)
        assertTrue(stats.success)
    }

    @Test
    fun `SyncStatistics derives error types and success for retryable failures`() {
        val ioError = SyncException("Connection timeout")
        val stats = SyncStatistics(
            dataTypesProcessed = 1,
            dataTypesSkipped = 0,
            recordsSyncedByType = emptyMap(),
            errorsByDataType = mapOf("ACTIVITY" to ioError)
        )

        val permissionError = stats.errorsByDataType.values.firstOrNull {
            it is SecurityException || it.cause is SecurityException
        }

        val nonPermError = stats.errorsByDataType.values.firstOrNull()

        assertTrue(permissionError == null)
        assertTrue(nonPermError != null)
        assertEquals("Connection timeout", nonPermError?.message)
        assertEquals(setOf("ACTIVITY"), stats.dataTypesWithErrors)
        assertTrue(stats.success)
    }

    @Test
    fun `given permission error among failures when classified then outcome is permanent failure`() {
        val retryableError = SyncException("Connection timeout")
        val permissionError = SyncException("Permission denied", SecurityException("No write permission"))

        val outcome = HealthConnectUtils.classifySyncFailure(
            "Sync failed",
            listOf(retryableError, permissionError)
        )

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
        assertEquals(permissionError, (outcome as HealthConnectSyncOutcome.PermanentFailure).cause)
    }

    @Test
    fun `given non-permission error when classified then outcome is retry`() {
        val error = SyncException("Connection timeout")

        val outcome = HealthConnectUtils.classifySyncFailure("Sync failed", listOf(error))

        assertTrue(outcome is HealthConnectSyncOutcome.Retry)
        assertEquals(error, (outcome as HealthConnectSyncOutcome.Retry).cause)
    }

    @Test
    fun `given no errors when classified then outcome is retry without a cause`() {
        val outcome = HealthConnectUtils.classifySyncFailure("Sync failed", emptyList())

        assertTrue(outcome is HealthConnectSyncOutcome.Retry)
        assertEquals(null, (outcome as HealthConnectSyncOutcome.Retry).cause)
    }
}
