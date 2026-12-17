package app.weightbridge.core.fit

import app.weightbridge.core.BodyMeasurement
import java.io.ByteArrayOutputStream
import kotlin.math.roundToLong

/**
 * Kirjoittaa punnitukset FIT-tiedostoksi (tiedostotyyppi "weight"), jonka Garmin Connect
 * hyväksyy ladattavaksi. Tiedostossa on file_id-, file_creator-, device_info- ja
 * weight_scale-viestit.
 */
class FitWeightEncoder {

    fun encode(measurements: List<BodyMeasurement>, createdAt: Long): ByteArray {
        require(measurements.isNotEmpty()) { "Ei mittauksia" }
        val body = Writer()

        // --- file_id (global 0), local 0
        body.definition(
            local = 0, global = MESG_FILE_ID,
            Field(0, 1, ENUM),      // type
            Field(1, 2, UINT16),    // manufacturer
            Field(2, 2, UINT16),    // product
            Field(3, 4, UINT32Z),   // serial_number
            Field(4, 4, UINT32),    // time_created
        )
        body.dataHeader(0)
        body.u8(FILE_TYPE_WEIGHT)
        body.u16(MANUFACTURER_DEVELOPMENT)
        body.u16(PRODUCT_ID)
        body.u32(SERIAL_NUMBER)
        body.u32(toFitTime(createdAt))

        // --- file_creator (global 49), local 1
        body.definition(
            local = 1, global = MESG_FILE_CREATOR,
            Field(0, 2, UINT16),    // software_version
            Field(1, 1, UINT8),     // hardware_version
        )
        body.dataHeader(1)
        body.u16(100)
        body.u8(INVALID_U8)

        // --- device_info (global 23), local 2
        body.definition(
            local = 2, global = MESG_DEVICE_INFO,
            Field(253, 4, UINT32),  // timestamp
            Field(0, 1, UINT8),     // device_index
            Field(2, 2, UINT16),    // manufacturer
            Field(3, 4, UINT32Z),   // serial_number
            Field(4, 2, UINT16),    // product
        )

        // --- weight_scale (global 30), local 3
        body.definition(
            local = 3, global = MESG_WEIGHT_SCALE,
            Field(253, 4, UINT32),  // timestamp
            Field(0, 2, UINT16),    // weight, kg * 100
            Field(1, 2, UINT16),    // percent_fat, % * 100
            Field(2, 2, UINT16),    // percent_hydration, % * 100
            Field(4, 2, UINT16),    // bone_mass, kg * 100
            Field(5, 2, UINT16),    // muscle_mass, kg * 100
            Field(11, 1, UINT8),    // visceral_fat_rating
            Field(13, 2, UINT16),   // bmi, * 10
        )

        for (m in measurements.sortedBy { it.timestamp }) {
            val ts = toFitTime(m.timestamp)
            body.dataHeader(2)
            body.u32(ts)
            body.u8(0)
            body.u16(MANUFACTURER_DEVELOPMENT)
            body.u32(SERIAL_NUMBER)
            body.u16(PRODUCT_ID)

            body.dataHeader(3)
            body.u32(ts)
            body.u16(scaled(m.weightKg, 100.0))
            body.u16(scaled(m.fatPercent, 100.0))
            body.u16(scaled(m.hydrationPercent, 100.0))
            body.u16(scaled(m.boneMassKg, 100.0))
            body.u16(scaled(m.muscleMassKg, 100.0))
            body.u8(m.visceralFatRating?.takeIf { it in 0..254 } ?: INVALID_U8)
            body.u16(scaled(m.bmi, 10.0))
        }

        val data = body.toByteArray()
        val out = Writer()
        // 14-tavuinen otsikko
        out.u8(14)
        out.u8(PROTOCOL_VERSION)
        out.u16(PROFILE_VERSION)
        out.u32(data.size.toLong())
        out.bytes(".FIT".toByteArray(Charsets.US_ASCII))
        val headerSoFar = out.toByteArray()
        out.u16(FitCrc.compute(headerSoFar))
        out.bytes(data)
        val withoutCrc = out.toByteArray()
        out.u16(FitCrc.compute(withoutCrc))
        return out.toByteArray()
    }

    private fun scaled(value: Double?, scale: Double): Int {
        if (value == null || value.isNaN() || value < 0) return INVALID_U16
        val v = (value * scale).roundToLong()
        return if (v in 0..0xFFFE) v.toInt() else INVALID_U16
    }

    private class Field(val num: Int, val size: Int, val baseType: Int)

    private class Writer {
        private val out = ByteArrayOutputStream()
        fun u8(v: Int) = out.write(v and 0xFF)
        fun u16(v: Int) { u8(v); u8(v shr 8) }
        fun u32(v: Long) { u16((v and 0xFFFF).toInt()); u16(((v shr 16) and 0xFFFF).toInt()) }
        fun bytes(b: ByteArray) = out.write(b)
        fun dataHeader(local: Int) = u8(local and 0x0F)
        fun definition(local: Int, global: Int, vararg fields: Field) {
            u8(0x40 or (local and 0x0F))
            u8(0)           // reserved
            u8(0)           // little endian
            u16(global)
            u8(fields.size)
            for (f in fields) { u8(f.num); u8(f.size); u8(f.baseType) }
        }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    companion object {
        /** Sekunnit 1970-01-01 ja FIT-epookin 1989-12-31T00:00:00Z välillä. */
        const val FIT_EPOCH_OFFSET = 631065600L

        private const val PROTOCOL_VERSION = 0x10
        private const val PROFILE_VERSION = 2132

        private const val MESG_FILE_ID = 0
        private const val MESG_DEVICE_INFO = 23
        private const val MESG_WEIGHT_SCALE = 30
        private const val MESG_FILE_CREATOR = 49

        private const val FILE_TYPE_WEIGHT = 9
        private const val MANUFACTURER_DEVELOPMENT = 255
        private const val PRODUCT_ID = 1
        private const val SERIAL_NUMBER = 1_000_001L

        private const val ENUM = 0x00
        private const val UINT8 = 0x02
        private const val UINT16 = 0x84
        private const val UINT32 = 0x86
        private const val UINT32Z = 0x8C

        private const val INVALID_U8 = 0xFF
        private const val INVALID_U16 = 0xFFFF

        fun toFitTime(unixSeconds: Long): Long = unixSeconds - FIT_EPOCH_OFFSET
    }
}
