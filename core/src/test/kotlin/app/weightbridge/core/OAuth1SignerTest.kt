package app.weightbridge.core

import app.weightbridge.core.garmin.OAuth1Signer
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertEquals

class OAuth1SignerTest {
    // Twitterin dokumentaation tunnettu esimerkki "Creating a signature".
    @Test
    fun knownSignatureVector() {
        val url = "https://api.twitter.com/1.1/statuses/update.json?include_entities=true".toHttpUrl()
        val sig = OAuth1Signer.signature(
            "POST", url,
            listOf("status" to "Hello Ladies + Gentlemen, a signed OAuth request!"),
            listOf(
                "oauth_consumer_key" to "xvz1evFS4wEEPTGEFPHBog",
                "oauth_nonce" to "kYjzVBB8Y0ZFabxSWbWovY3uYSQ2pTgmZeNu2VS4cg",
                "oauth_signature_method" to "HMAC-SHA1",
                "oauth_timestamp" to "1318622958",
                "oauth_token" to "370773112-GmHxMAgYyLbNEtIKZeRNFsMKPR9EyMZeS9weJAEb",
                "oauth_version" to "1.0",
            ),
            "kAcSOqF21Fu85e7zjz7ZN2U4ZRhfV3WpwPAoE3Z7kBw",
            "LswwdoUaIvS8ltyTt5jkRh4J50vUPVVHtR2YPi5kE",
        )
        assertEquals("hCtSmYh+iHYCEqBWrE7C7hYmtUk=", sig)
    }
}
