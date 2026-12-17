package app.weightbridge.core

import app.weightbridge.core.garmin.GarminClient
import app.weightbridge.core.garmin.GarminOAuth1
import app.weightbridge.core.sync.InMemoryStore
import app.weightbridge.core.sync.Settings
import app.weightbridge.core.sync.SyncEngine
import app.weightbridge.core.withings.WithingsClient
import app.weightbridge.core.withings.WithingsCredentials
import app.weightbridge.core.withings.WithingsTokens
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlin.test.Test
import kotlin.test.assertEquals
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
                    path.startsWith("/v2/oauth2") -> MockResponse().setBody(
                        """{"status":0,"body":{"userid":"1","access_token":"newA","refresh_token":"newR","expires_in":10800}}"""
                    )
                    path.startsWith("/measure") -> MockResponse().setBody(
                        """{"status":0,"body":{"more":0,"offset":0,"measuregrps":[
                           {"grpid":5,"date":1765000000,"category":1,"measures":[{"value":80000,"type":1,"unit":-3},{"value":200,"type":6,"unit":-1}]}]}}"""
                    )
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
        val http = OkHttpClient()
        val settings = Settings(InMemoryStore()).apply {
            withingsCredentials = WithingsCredentials("id", "secret", "https://localhost/cb")
            withingsTokens = WithingsTokens("oldA", "oldR", expiresAt = 0, userId = "1") // vanhentunut
            garminOAuth1 = GarminOAuth1("t", "s", null)
        }
        val engine = SyncEngine(
            settings,
            WithingsClient(http, server.url("/authorize"), server.url("/")),
            GarminClient(http, server.url("/"), server.url("/consumer")),
            clock = { 1_765_100_000 },
        )
        val r1 = engine.run()
        assertEquals(1, r1.uploaded.size)
        assertEquals(20.0, r1.uploaded[0].fatPercent!!, 1e-9)
        assertEquals("newR", settings.withingsTokens!!.refreshToken)
        assertEquals(1, uploads.size)
        assertEquals("Bearer g2", uploads[0].getHeader("Authorization"))

        val r2 = engine.run()
        assertEquals(0, r2.uploaded.size)
        assertEquals(1, uploads.size)
        server.shutdown()
    }

    @Test
    fun extractsTicket() {
        val html = """var response_url = "https:\/\/sso.garmin.com\/sso\/embed?ticket=ST-0123456-AbCdEf-cas";"""
        assertEquals("ST-0123456-AbCdEf-cas", GarminClient.extractTicket(html))
        assertEquals("ST-99-x-cas", GarminClient.extractTicket("https://sso.garmin.com/sso/embed?ticket=ST-99-x-cas"))
    }
}
