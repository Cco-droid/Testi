package app.weightbridge.core

import app.weightbridge.core.garmin.GarminClient
import app.weightbridge.core.garmin.GarminOAuth1
import app.weightbridge.core.sync.InMemoryStore
import app.weightbridge.core.sync.Settings
import app.weightbridge.core.sync.SyncEngine
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncEngineTest {
    @Test
    fun syncsNewMeasurementsOnce() {
        val server = MockWebServer()
        val uploads = mutableListOf<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!
                return when {
                    path.startsWith("/consumer") -> MockResponse().setBody("""{"consumer_key":"ck","consumer_secret":"cs"}""")
                    path.startsWith("/oauth-service/oauth/exchange") -> {
                        assertTrue(request.getHeader("Authorization")!!.startsWith("OAuth "))
                        MockResponse().setBody("""{"access_token":"g2","expires_in":3600}""")
                    }
                    path.startsWith("/upload-service/upload") -> {
                        uploads += request
                        MockResponse().setResponseCode(201).setBody("{}")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val settings = Settings(InMemoryStore()).apply { garminOAuth1 = GarminOAuth1("t", "s", null) }
        var since = -1L
        val source = MeasurementSource { s ->
            since = s
            listOf(BodyMeasurement("hc-1", 1_765_000_000, 80.0, fatPercent = 20.0))
        }
        val now = 1_765_100_000L
        val engine = SyncEngine(settings, source, GarminClient(OkHttpClient(), server.url("/"), server.url("/consumer")), clock = { now })

        val r1 = engine.run()
        assertEquals(now - 30 * 86_400L, since)
        assertEquals(1, r1.uploaded.size)
        assertEquals(1, uploads.size)
        assertEquals("Bearer g2", uploads[0].getHeader("Authorization"))

        val r2 = engine.run()
        assertEquals(now - 3 * 86_400L, since)
        assertEquals(0, r2.uploaded.size)
        assertEquals(1, uploads.size)
        server.shutdown()
    }

    @Test
    fun emptySourceDoesNotAdvanceSyncTime() {
        val settings = Settings(InMemoryStore()).apply { garminOAuth1 = GarminOAuth1("t", "s", null) }
        val engine = SyncEngine(settings, { emptyList() }, GarminClient(OkHttpClient()), clock = { 1_765_100_000 })
        val r = engine.run()
        assertTrue(r.message.contains("ei löytynyt"))
        assertNull(settings.lastSyncTime)
    }

    @Test
    fun importSkipsDuplicatesAndChunks() {
        val server = MockWebServer()
        var uploads = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.startsWith("/consumer") -> MockResponse().setBody("""{"consumer_key":"ck","consumer_secret":"cs"}""")
                request.path!!.startsWith("/oauth-service") -> MockResponse().setBody("""{"access_token":"g2","expires_in":3600}""")
                else -> { uploads++; MockResponse().setResponseCode(201) }
            }
        }
        server.start()
        val settings = Settings(InMemoryStore()).apply { garminOAuth1 = GarminOAuth1("t", "s", null) }
        val engine = SyncEngine(settings, { emptyList() }, GarminClient(OkHttpClient(), server.url("/"), server.url("/consumer")), clock = { 2_000_000_000 })
        val data = (0 until 250).map { BodyMeasurement("csv-$it", 1_700_000_000L + it * 86_400L, 80.0) }
        // yksi punnitus on jo Garminissa Terveysyhteyden kautta (60 s ero)
        val inGarmin = listOf(1_700_000_000L + 10 * 86_400L + 60)
        val sent = engine.uploadImported(data, alreadyInGarmin = inGarmin)
        assertEquals(249, sent)
        assertEquals(3, uploads)
        assertEquals(0, engine.uploadImported(data, alreadyInGarmin = inGarmin))
        assertEquals(3, uploads)
        server.shutdown()
    }

    @Test
    fun mergesWeightAndFat() {
        val merged = MeasurementMerger.merge(
            listOf(WeightSample("a", 1000, 80.0, "withings"), WeightSample("b", 90_000, 79.5, "withings")),
            listOf(FatSample(1003, 22.0, "other"), FatSample(1001, 21.0, "withings"), FatSample(5000, 30.0, "withings")),
        )
        assertEquals(21.0, merged[0].fatPercent)
        assertNull(merged[1].fatPercent)
    }

    @Test
    fun extractsTicket() {
        val html = """var response_url = "https:\/\/sso.garmin.com\/sso\/embed?ticket=ST-0123456-AbCdEf-cas";"""
        assertEquals("ST-0123456-AbCdEf-cas", GarminClient.extractTicket(html))
        assertEquals("ST-99-x-cas", GarminClient.extractTicket("https://sso.garmin.com/sso/embed?ticket=ST-99-x-cas"))
    }
}
