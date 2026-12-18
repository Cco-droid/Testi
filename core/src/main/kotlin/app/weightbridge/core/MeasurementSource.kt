package app.weightbridge.core

/** Mistä mittaukset luetaan (Androidilla Health Connect). */
fun interface MeasurementSource {
    /** Palauttaa mittaukset, joiden mittausaika on [since]-hetken (Unix s) jälkeen. */
    fun fetch(since: Long): List<BodyMeasurement>
}

/** Yksittäinen painolukema ennen yhdistämistä rasvaprosenttiin. */
data class WeightSample(val id: String, val timestamp: Long, val kg: Double, val origin: String)

/** Yksittäinen rasvaprosenttilukema. */
data class FatSample(val timestamp: Long, val percent: Double, val origin: String)

object MeasurementMerger {
    /**
     * Health Connect tallentaa painon ja rasvaprosentin erillisinä tietueina. Yhdistetään
     * jokaiseen painoon lähin rasvaprosentti [toleranceSec] sekunnin sisältä (saman sovelluksen
     * lukema etusijalla).
     */
    fun merge(weights: List<WeightSample>, fats: List<FatSample>, toleranceSec: Long = 300): List<BodyMeasurement> =
        weights.sortedBy { it.timestamp }.map { w ->
            val fat = fats
                .filter { kotlin.math.abs(it.timestamp - w.timestamp) <= toleranceSec }
                .minWithOrNull(compareBy<FatSample>({ it.origin != w.origin }, { kotlin.math.abs(it.timestamp - w.timestamp) }))
            BodyMeasurement(id = w.id, timestamp = w.timestamp, weightKg = w.kg, fatPercent = fat?.percent)
        }
}
