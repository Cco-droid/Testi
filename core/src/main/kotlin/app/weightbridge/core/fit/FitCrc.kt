package app.weightbridge.core.fit

/** FIT-protokollan CRC-16 (Garmin FIT SDK:n määrittelemä). */
object FitCrc {
    private val TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    fun update(crc: Int, byte: Int): Int {
        val b = byte and 0xFF
        var c = crc
        var tmp = TABLE[c and 0xF]
        c = (c shr 4) and 0x0FFF
        c = c xor tmp xor TABLE[b and 0xF]
        tmp = TABLE[c and 0xF]
        c = (c shr 4) and 0x0FFF
        c = c xor tmp xor TABLE[(b shr 4) and 0xF]
        return c
    }

    fun compute(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
        var crc = 0
        for (i in from until to) crc = update(crc, bytes[i].toInt())
        return crc
    }
}
