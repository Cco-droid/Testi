package app.weightbridge

import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Health Connect vaatii sivun, joka kertoo miksi terveystietoja luetaan. */
class PrivacyPolicyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this).apply {
            setPadding(48, 48, 48, 48)
            textSize = 16f
            text = """
                WeightBridge – tietosuoja

                Sovellus lukee Health Connectista (Terveysyhteys) painosi ja rasvaprosenttisi
                ja lähettää ne vain sinun omaan Garmin Connect -tiliisi.

                Tietoja ei lähetetä mihinkään muualle eikä niitä tallenneta sovellukseen.
                Sovellus muistaa vain, mitkä punnitukset on jo lähetetty, jotta samaa
                punnitusta ei lähetetä kahdesti.
            """.trimIndent()
        }
        setContentView(ScrollView(this).apply { addView(text) })
    }
}
