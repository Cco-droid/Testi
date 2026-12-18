package app.weightbridge.core

import app.weightbridge.core.withings.WithingsExport
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WithingsExportTest {
    private val zone = ZoneId.of("Europe/Helsinki")
    private val csv = """
        Date,"Weight (kg)","Fat mass (kg)","Bone mass (kg)","Muscle mass (kg)","Hydration (kg)",Comments
        "2026-12-01 07:15:30","82.4","17.3","3.1","61.5","45.2",
        "2026-11-30 07:10:00","82.9",,,,,"manual"
        "2026-11-29 07:10:00","",,,,,
    """.trimIndent()

    @Test
    fun parsesCsv() {
        val list = WithingsExport.parseCsv(csv, zone)
        assertEquals(2, list.size)
        val first = list[0]
        assertEquals(82.9, first.weightKg)
        assertNull(first.fatPercent)
        val m = list[1]
        assertEquals(1_796_102_130L, m.timestamp) // 2026-12-01 07:15:30 +02:00
        assertEquals(17.3 / 82.4 * 100, m.fatPercent!!, 1e-9)
        assertEquals(3.1, m.boneMassKg!!, 1e-9)
        assertEquals(45.2 / 82.4 * 100, m.hydrationPercent!!, 1e-9)
    }

    @Test
    fun readsZipAndPounds() {
        val lbCsv = "Date;\"Weight (lb)\";\"Fat mass (lb)\"\n2026-12-01 07:15:30;181,66;38,14\n"
        val zip = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { z ->
                z.putNextEntry(ZipEntry("data/activities.csv")); z.write("x".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("data/weight.csv")); z.write(lbCsv.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val list = WithingsExport.read(zip, zone)
        assertEquals(1, list.size)
        assertEquals(82.4, list[0].weightKg, 0.01)
        assertEquals(21.0, list[0].fatPercent!!, 0.1)
    }

    @Test
    fun rejectsZipWithoutWeight() {
        val zip = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { z -> z.putNextEntry(ZipEntry("sleep.csv")); z.write("x".toByteArray()); z.closeEntry() }
        }.toByteArray()
        assertFailsWith<WithingsExport.ParseException> { WithingsExport.read(zip, zone) }
    }
}
