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
package nodomain.freeyourgadget.gadgetbridge.devices.garmin

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.watches.venu.GarminVenu3Coordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.FileType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitImporter
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitFileId
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitUserMetrics
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitWeightScale
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.jupiter.api.assertNotNull
import java.io.File

class GarminWeightFitImportTest : TestBase() {
    private val start = 1_700_000_000L

    private fun device(address: String = "00:00:00:00:60"): GBDevice =
        createDummyGDevice(address).also { DBHelper.getDevice(it, daoSession) }

    private fun weightFile(): File {
        val records = listOf<RecordData>(
            FitFileId.Builder()
                .setType(FileType.FILETYPE.ACTIVITY)
                .setManufacturer(1)
                .setProduct(2)
                .setSerialNumber(3L)
                .setTimeCreated(start)
                .build(0),
            FitUserMetrics.Builder()
                .setTimestamp(start + 10)
                .setWeight(70.5f)
                .build(1),
            FitWeightScale.Builder()
                .setTimestamp(start + 20)
                .setWeight(72.25f)
                .build(2),
            FitUserMetrics.Builder()
                .setTimestamp(start + 30)
                .setWeight(0f)
                .build(1),
            FitWeightScale.Builder()
                .setTimestamp(start + 40)
                .setWeight(0f)
                .build(2)
        )
        return File(app.cacheDir, "weight-activity.fit").apply {
            writeBytes(FitFile(records).outgoingMessage)
        }
    }

    @Test
    fun `given an activity FIT file when imported then valid user and scale weights are persisted`() {
        val device = device()

        FitImporter(app, device).importFile(weightFile(), false)

        val samples = GarminVenu3Coordinator().getWeightSampleProvider(device, daoSession)!!
            .getAllSamples(0, Long.MAX_VALUE)
            .sortedBy { it.timestamp }
        assertEquals(
            listOf((start + 10) * 1000L to 70.5f, (start + 20) * 1000L to 72.25f),
            samples.map { it.timestamp to it.weightKg }
        )
    }

    @Test
    fun `given a Garmin coordinator when weight support is queried then it uses a provider`() {
        val coordinator = GarminVenu3Coordinator()

        assertTrue(coordinator.supportsWeightMeasurement(device()))
        assertNotNull(coordinator.getWeightSampleProvider(device(), daoSession))
    }
}
