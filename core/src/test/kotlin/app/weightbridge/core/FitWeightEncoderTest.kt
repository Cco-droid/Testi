package app.weightbridge.core

import app.weightbridge.core.fit.FitCrc
import app.weightbridge.core.fit.FitWeightEncoder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class FitWeightEncoderTest {
    @Test
    fun producesValidHeaderAndCrc() {
        val bytes = FitWeightEncoder().encode(
            listOf(
                BodyMeasurement("1", 1_765_000_000, 82.35, fatPercent = 21.4, muscleMassKg = 61.2,
                    boneMassKg = 3.1, hydrationPercent = 55.5, visceralFatRating = 7, bmi = 25.4),
                BodyMeasurement("2", 1_765_090_000, 82.0),
            ),
            createdAt = 1_765_100_000,
        )
        assertEquals(14, bytes[0].toInt())
        assertEquals(".FIT", String(bytes, 8, 4, Charsets.US_ASCII))
        val dataSize = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8) or
            ((bytes[6].toInt() and 0xFF) shl 16) or ((bytes[7].toInt() and 0xFF) shl 24)
        assertEquals(bytes.size, 14 + dataSize + 2)
        // CRC koko tiedoston yli (CRC mukaan lukien) on 0
        assertEquals(0, FitCrc.compute(bytes))
        assertEquals(0, FitCrc.compute(bytes, 0, 14))
        System.getProperty("fitOut")?.let { File(it).writeBytes(bytes) }
    }
}
