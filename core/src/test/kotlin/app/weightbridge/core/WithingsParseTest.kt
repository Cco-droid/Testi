package app.weightbridge.core

import app.weightbridge.core.withings.WithingsClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WithingsParseTest {
    @Test
    fun parsesGroups() {
        val body = Json.parseToJsonElement(
            """
            {"updatetime":1,"timezone":"Europe/Helsinki","measuregrps":[
              {"grpid":111,"attrib":0,"date":1765000000,"created":1765000010,"category":1,
               "measures":[{"value":82350,"type":1,"unit":-3},{"value":2140,"type":6,"unit":-2},
                           {"value":4570,"type":77,"unit":-2},{"value":310,"type":88,"unit":-2}]},
              {"grpid":112,"attrib":0,"date":1765000500,"category":1,
               "measures":[{"value":72,"type":11,"unit":0}]}
            ]}
            """
        ).jsonObject
        val list = WithingsClient.parseGroups(body, heightM = 1.80)
        assertEquals(1, list.size)
        val m = list[0]
        assertEquals(111, m.id)
        assertEquals(82.35, m.weightKg, 1e-9)
        assertEquals(21.4, m.fatPercent!!, 1e-9)
        assertEquals(45.7 / 82.35 * 100, m.hydrationPercent!!, 1e-9)
        assertEquals(3.1, m.boneMassKg!!, 1e-9)
        assertEquals(82.35 / (1.8 * 1.8), m.bmi!!, 1e-9)
        assertNull(m.muscleMassKg)
    }
}
