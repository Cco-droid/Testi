package app.weightbridge.core

/**
 * Yksi punnitus. Kaikki kentät paitsi paino ovat valinnaisia.
 *
 * @param id Lähteen tunniste mittaukselle, käytetään tuplien estämiseen.
 * @param timestamp Unix-aika sekunteina.
 */
data class BodyMeasurement(
    val id: String,
    val timestamp: Long,
    val weightKg: Double,
    val fatPercent: Double? = null,
    val fatMassKg: Double? = null,
    val muscleMassKg: Double? = null,
    val boneMassKg: Double? = null,
    val hydrationPercent: Double? = null,
    val visceralFatRating: Int? = null,
    val bmi: Double? = null,
)
