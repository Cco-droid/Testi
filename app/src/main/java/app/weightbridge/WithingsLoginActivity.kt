package app.weightbridge

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Avaa Withingsin OAuth2-kirjautumisen WebView'ssä ja nappaa uudelleenohjauksen
 * redirect URI:hin ennen kuin sivua edes ladataan.
 */
class WithingsLoginActivity : ComponentActivity() {
    private val state = UUID.randomUUID().toString()
    private var handled = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = AppGraph.settings(this)
        val creds = settings.withingsCredentials
        val webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                intercept(request.url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (intercept(Uri.parse(url))) view.stopLoading()
            }

            private fun intercept(uri: Uri): Boolean {
                if (!uri.toString().startsWith(creds.redirectUri)) return false
                if (handled) return true
                handled = true
                val code = uri.getQueryParameter("code")
                when {
                    uri.getQueryParameter("state") != state -> finishWith("Virheellinen state-parametri")
                    code == null -> finishWith("Withings ei antanut koodia: ${uri.getQueryParameter("error") ?: "tuntematon virhe"}")
                    else -> lifecycleScope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            try {
                                val now = System.currentTimeMillis() / 1000
                                settings.withingsTokens = AppGraph.withings.exchangeCode(creds, code, now)
                                "Withings yhdistetty"
                            } catch (e: Exception) {
                                "Withings-yhdistäminen epäonnistui: ${e.message}"
                            }
                        }
                        finishWith(msg)
                    }
                }
                return true
            }
        }
        webView.loadUrl(AppGraph.withings.authorizeUrl(creds, state))
    }

    private fun finishWith(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
}
