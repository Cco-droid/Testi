package app.weightbridge

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.weightbridge.core.garmin.GarminClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/**
 * Garminin oma kirjautumissivu WebView'ssä (tukee myös kaksivaiheista tunnistautumista).
 * Salasanaa ei tallenneta: onnistuneen kirjautumisen jälkeen sivulta poimitaan
 * kertakäyttöinen lippu, joka vaihdetaan pitkäikäiseen OAuth1-tokeniin.
 */
class GarminLoginActivity : ComponentActivity() {
    private var handled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().removeAllCookies(null)
        val webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                checkText(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (checkText(url)) view.stopLoading()
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (checkText(url)) return
                view.evaluateJavascript("document.documentElement.outerHTML") { result ->
                    val html = runCatching { JSONTokener(result).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                    checkText(html)
                }
            }
        }
        webView.loadUrl(GarminClient.SIGNIN_URL)
    }

    private fun checkText(text: String): Boolean {
        val ticket = GarminClient.extractTicket(text) ?: return false
        if (handled) return true
        handled = true
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    val settings = AppGraph.settings(this@GarminLoginActivity)
                    val consumer = AppGraph.garmin.fetchConsumer()
                    settings.garminConsumer = consumer
                    val oauth1 = AppGraph.garmin.ticketToOAuth1(consumer, ticket)
                    settings.garminOAuth1 = oauth1
                    settings.garminOAuth2 = AppGraph.garmin.exchangeOAuth2(consumer, oauth1, System.currentTimeMillis() / 1000)
                    "Garmin yhdistetty"
                } catch (e: Exception) {
                    "Garmin-kirjautuminen epäonnistui: ${e.message}"
                }
            }
            Toast.makeText(this@GarminLoginActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
        return true
    }
}
