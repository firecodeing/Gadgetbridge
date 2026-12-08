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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectPermissionManagerTest {

    @Test
    fun `given a permission query cancellation when checking granted permissions then cancellation propagates unchanged`() = runBlocking {
        val cancellation = CancellationException("Permission check cancelled")
        val client = Mockito.mock(HealthConnectClient::class.java)
        val permissionController = Mockito.mock(PermissionController::class.java)
        Mockito.`when`(client.permissionController).thenReturn(permissionController)
        Mockito.doAnswer { throw cancellation }.`when`(permissionController).getGrantedPermissions()

        val thrown = try {
            HealthConnectPermissionManager.getGrantedPermissionsOrNull(client, "Failed to get permissions")
            null
        } catch (e: CancellationException) {
            e
        }

        assertSame(cancellation, thrown)
    }

    @Test
    fun `given height export when resolving permissions then height write permission is required`() {
        val requiredPermissions = HealthConnectPermissionManager.getRequiredPermissionsForDataType(
            HealthConnectPermissionManager.HealthConnectDataType.HEIGHT
        )

        assertTrue(HealthPermission.getWritePermission(HeightRecord::class) in requiredPermissions)
    }

    @Test
    fun `given body water export when resolving permissions then body water write permission is required`() {
        val requiredPermissions = HealthConnectPermissionManager.getRequiredPermissionsForDataType(
            HealthConnectPermissionManager.HealthConnectDataType.BODY_WATER_MASS
        )

        assertTrue(HealthPermission.getWritePermission(BodyWaterMassRecord::class) in requiredPermissions)
    }

    @Test
    fun `given bone mass export when resolving permissions then bone mass write permission is required`() {
        val requiredPermissions = HealthConnectPermissionManager.getRequiredPermissionsForDataType(
            HealthConnectPermissionManager.HealthConnectDataType.BONE_MASS
        )

        assertEquals(setOf(HealthPermission.getWritePermission(BoneMassRecord::class)), requiredPermissions)
    }

    @Test
    fun `given lean body mass export when resolving permissions then lean body mass write permission is required`() {
        val requiredPermissions = HealthConnectPermissionManager.getRequiredPermissionsForDataType(
            HealthConnectPermissionManager.HealthConnectDataType.LEAN_BODY_MASS
        )

        assertEquals(setOf(HealthPermission.getWritePermission(LeanBodyMassRecord::class)), requiredPermissions)
    }

    @Test
    fun `given only active calorie permission when checking activity permissions then permission is required`() {
        val grantedPermissions = setOf(
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        )
        val requiredPermissions = HealthConnectPermissionManager.getRequiredPermissionsForDataType(
            HealthConnectPermissionManager.HealthConnectDataType.ACTIVITY
        )

        assertTrue(requiredPermissions.any { it in grantedPermissions })
    }
}