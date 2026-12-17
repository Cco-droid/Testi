package app.weightbridge

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.weightbridge.core.withings.WithingsCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    /** Kasvatetaan onResume:ssa, jotta tila päivittyy kirjautumisen jälkeen. */
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    MainScreen(refresh.intValue)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh.intValue++
    }

    @Composable
    private fun MainScreen(refreshKey: Int) {
        val settings = remember { AppGraph.settings(this) }
        val scope = rememberCoroutineScope()
        val creds = remember { settings.withingsCredentials }
        var clientId by remember { mutableStateOf(creds.clientId) }
        var clientSecret by remember { mutableStateOf(creds.clientSecret) }
        var redirectUri by remember { mutableStateOf(creds.redirectUri) }
        var height by remember { mutableStateOf(settings.heightCm?.let { "%.0f".format(it) } ?: "") }
        var historyDays by remember { mutableStateOf(settings.initialHistoryDays.toString()) }
        var autoSync by remember { mutableStateOf(settings.autoSync) }
        var running by remember { mutableStateOf(false) }
        val log = remember { mutableStateListOf<String>() }
        var localRefresh by remember { mutableIntStateOf(0) }

        // Luetaan tila uudelleen aina kun refreshKey/localRefresh muuttuu.
        val key = refreshKey + localRefresh
        val withingsConnected = remember(key) { settings.withingsTokens != null }
        val garminConnected = remember(key) { settings.garminOAuth1 != null }
        val lastResult = remember(key) { settings.lastResult }

        fun saveCreds() {
            settings.withingsCredentials = WithingsCredentials(clientId, clientSecret, redirectUri)
        }

        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Withings → Garmin", style = MaterialTheme.typography.headlineSmall)
            Text("Siirtää painon ja rasvaprosentin Withingsistä Garmin Connectiin.",
                style = MaterialTheme.typography.bodyMedium)

            Section("1. Withings") {
                OutlinedTextField(clientId, { clientId = it; saveCreds() }, Modifier.fillMaxWidth(),
                    label = { Text("Client ID") }, singleLine = true)
                OutlinedTextField(clientSecret, { clientSecret = it; saveCreds() }, Modifier.fillMaxWidth(),
                    label = { Text("Client Secret") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(redirectUri, { redirectUri = it; saveCreds() }, Modifier.fillMaxWidth(),
                    label = { Text("Callback URL (sama kuin Withings-kehittäjäportaalissa)") }, singleLine = true)
                StatusRow(withingsConnected)
                Button(
                    onClick = {
                        saveCreds()
                        startActivity(Intent(this@MainActivity, WithingsLoginActivity::class.java))
                    },
                    enabled = clientId.isNotBlank() && clientSecret.isNotBlank() && redirectUri.isNotBlank(),
                ) { Text(if (withingsConnected) "Yhdistä uudelleen" else "Yhdistä Withings") }
            }

            Section("2. Garmin Connect") {
                StatusRow(garminConnected)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startActivity(Intent(this@MainActivity, GarminLoginActivity::class.java)) }) {
                        Text(if (garminConnected) "Kirjaudu uudelleen" else "Kirjaudu Garminiin")
                    }
                    if (garminConnected) {
                        OutlinedButton(onClick = { settings.logoutGarmin(); localRefresh++ }) { Text("Kirjaudu ulos") }
                    }
                }
            }

            Section("3. Asetukset") {
                OutlinedTextField(height, {
                    height = it
                    settings.heightCm = it.replace(',', '.').toDoubleOrNull()
                }, Modifier.fillMaxWidth(), label = { Text("Pituus cm (BMI:tä varten, valinnainen)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(historyDays, {
                    historyDays = it
                    it.toIntOrNull()?.let { d -> settings.initialHistoryDays = d.coerceIn(1, 3650) }
                }, Modifier.fillMaxWidth(), label = { Text("Ensimmäisellä kerralla haettava historia (päivää)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automaattinen synkronointi 6 h välein", Modifier.weight(1f))
                    Switch(autoSync, {
                        autoSync = it
                        settings.autoSync = it
                        AppGraph.applySchedule(this@MainActivity)
                    })
                }
            }

            Button(
                onClick = {
                    running = true
                    log.clear()
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            try {
                                AppGraph.engine(this@MainActivity).run { line ->
                                    scope.launch { log += line }
                                }
                            } catch (e: Exception) {
                                val msg = "Virhe: ${e.message ?: e.javaClass.simpleName}"
                                settings.lastResult = msg
                                scope.launch { log += msg }
                            }
                        }
                        running = false
                        localRefresh++
                    }
                },
                enabled = !running && withingsConnected && garminConnected,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (running) "Synkronoidaan…" else "Synkronoi nyt") }

            lastResult?.let { Text("Viimeisin: $it", style = MaterialTheme.typography.bodySmall) }
            log.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }

            Spacer(Modifier.padding(4.dp))
            OutlinedButton(onClick = {
                settings.resetSyncHistory()
                log.clear()
                log += "Synkronointihistoria nollattu: seuraava synkronointi hakee ${settings.initialHistoryDays} päivän mittaukset uudelleen."
            }) { Text("Nollaa synkronointihistoria") }
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }

    @Composable
    private fun StatusRow(connected: Boolean) {
        Text(
            if (connected) "✔ Yhdistetty" else "✖ Ei yhdistetty",
            color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}
