package app.weightbridge

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import app.weightbridge.core.BodyMeasurement
import app.weightbridge.core.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    /** Kasvatetaan aina kun tila voi muuttua (paluu sovellukseen, luvat, kirjautuminen). */
    private val refresh = mutableIntStateOf(0)

    /** Käyttäjän valitsema Withings-vientitiedosto. */
    private val pickedFile = mutableStateOf<Uri?>(null)

    private val fileLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pickedFile.value = uri
        }

    private val permissionLauncher =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            refresh.intValue++
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.applySchedule(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { MainScreen(refresh.intValue) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh.intValue++
    }

    private data class UiState(
        val hcAvailable: Boolean = true,
        val hcPermission: Boolean = false,
        val latest: BodyMeasurement? = null,
        val garmin: Boolean = false,
        val loaded: Boolean = false,
        val missingExtraPermissions: Boolean = false,
        val readError: String? = null,
        val diagnostics: String? = null,
        val checkedAt: String = "",
    )

    @Composable
    private fun MainScreen(refreshKey: Int) {
        val settings = remember { AppGraph.settings(this) }
        val scope = rememberCoroutineScope()
        var state by remember { mutableStateOf(UiState()) }
        var running by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf(settings.lastResult) }
        var autoSync by remember { mutableStateOf(settings.autoSync) }
        var showAdvanced by remember { mutableStateOf(false) }
        var checking by remember { mutableStateOf(false) }

        fun syncNow() {
            if (running) return
            running = true
            status = "Synkronoidaan…"
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    try {
                        AppGraph.engine(this@MainActivity).run().message
                    } catch (e: Exception) {
                        "Virhe: ${e.message ?: e.javaClass.simpleName}".also { settings.lastResult = it }
                    }
                }
                running = false
            }
        }

        LaunchedEffect(refreshKey) {
            checking = true
            val s = withContext(Dispatchers.IO) {
                val ctx = this@MainActivity
                val checkedAt = DateTimeFormatter.ofPattern("HH:mm:ss").format(java.time.LocalTime.now())
                if (!HealthConnectSource.isAvailable(ctx)) {
                    UiState(hcAvailable = false, garmin = settings.garminOAuth1 != null, loaded = true, checkedAt = checkedAt)
                } else {
                    val granted = runCatching { HealthConnectSource.grantedPermissions(ctx) }.getOrDefault(emptySet())
                    val hasRead = granted.containsAll(HealthConnectSource.READ_PERMISSIONS)
                    val source = HealthConnectSource(ctx)
                    val latestResult = if (hasRead) runCatching { source.latest() } else Result.success(null)
                    val latest = latestResult.getOrNull()
                    // Vianmääritys näytetään, jos punnituksia ei löydy.
                    val diagnostics = if (hasRead && latest == null) runCatching { source.diagnose() }.getOrNull() else null
                    UiState(
                        hcAvailable = true,
                        hcPermission = hasRead,
                        latest = latest,
                        garmin = settings.garminOAuth1 != null,
                        loaded = true,
                        missingExtraPermissions = hasRead && !granted.containsAll(HealthConnectSource.ALL_PERMISSIONS),
                        readError = latestResult.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" },
                        diagnostics = diagnostics,
                        checkedAt = checkedAt,
                    )
                }
            }
            state = s
            checking = false
            status = settings.lastResult
            // Synkronoidaan automaattisesti aina kun sovellus avataan ja kaikki on valmista.
            val last = settings.lastSyncTime ?: 0
            if (s.hcPermission && s.garmin && s.latest != null && System.currentTimeMillis() / 1000 - last > 600) {
                syncNow()
            }
        }

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Withings → Garmin", style = MaterialTheme.typography.headlineSmall)
            Text("Siirtää painon ja rasvaprosentin Withings-vaa'alta Garmin Connectiin. " +
                "Tee alla olevat vaiheet kerran, sen jälkeen siirto tapahtuu itsestään.")

            if (!state.loaded) return@Column

            if (!state.hcAvailable) {
                Step("Asenna ensin Terveysyhteys", done = false) {
                    Text("Puhelimestasi puuttuu Googlen Terveysyhteys (Health Connect) -sovellus, jonka kautta " +
                        "Withings jakaa painotiedot.")
                    Button(onClick = { openStore(HealthConnectSource.HEALTH_CONNECT_PACKAGE) }) { Text("Asenna Terveysyhteys") }
                }
                return@Column
            }

            Step("Vaihe 1: Anna lupa lukea paino", done = state.hcPermission) {
                if (!state.hcPermission) {
                    Text("Avautuvassa ikkunassa valitse \"Salli kaikki\".")
                    Button(onClick = { permissionLauncher.launch(HealthConnectSource.ALL_PERMISSIONS) }) { Text("Anna lupa") }
                } else if (state.missingExtraPermissions) {
                    Text("Suositus: salli myös vanhempien tietojen lukeminen ja lukeminen taustalla.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { permissionLauncher.launch(HealthConnectSource.ALL_PERMISSIONS) }) {
                        Text("Anna lisäluvat")
                    }
                }
            }

            Step("Vaihe 2: Withings jakaa painon Terveysyhteyteen", done = state.latest != null) {
                val latest = state.latest
                if (latest != null) {
                    Text("Viimeisin punnitus ${formatTime(latest.timestamp)}: ${SyncEngine.describe(latest)}")
                } else if (state.hcPermission) {
                    Text("Terveysyhteydestä ei löydy vielä punnituksia. Tarkista nämä:")
                    Text("1. Withings-sovelluksessa: Profiili → Asetukset → Kumppanisovellukset / Yhdistetyt " +
                        "sovellukset → Health Connect → yhteys päälle.", fontWeight = FontWeight.Medium)
                    Text("2. Terveysyhteydessä Withingsillä pitää olla lupa KIRJOITTAA paino ja kehon rasva: " +
                        "Avaa Terveysyhteys → Sovellusten käyttöoikeudet → Withings → salli kaikki.",
                        fontWeight = FontWeight.Medium)
                    Text("3. Withings vie yleensä vain uudet punnitukset. Punnitse itsesi, avaa Withings-sovellus " +
                        "ja odota että punnitus näkyy siellä. Palaa sitten tänne.", fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { openApp(HealthConnectSource.WITHINGS_PACKAGE) }) { Text("Avaa Withings") }
                        Button(onClick = { openHealthConnectSettings() }) { Text("Avaa Terveysyhteys") }
                    }
                    OutlinedButton(onClick = { refresh.intValue++ }, enabled = !checking) {
                        Text(if (checking) "Tarkistetaan…" else "Tarkista uudelleen")
                    }
                    if (state.checkedAt.isNotEmpty()) {
                        Text("Tarkistettu klo ${state.checkedAt}", style = MaterialTheme.typography.bodySmall)
                    }
                    state.readError?.let {
                        Text("Virhe luettaessa: $it", color = MaterialTheme.colorScheme.error)
                    }
                    state.diagnostics?.let {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Text("Vianmääritys:\n$it", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    Text("Anna ensin lupa vaiheessa 1.")
                }
            }

            Step("Vaihe 3: Kirjaudu Garminiin", done = state.garmin) {
                if (!state.garmin) {
                    Text("Kirjaudu samoilla tunnuksilla kuin Garmin Connect -sovellukseen.")
                    Button(onClick = { startActivity(Intent(this@MainActivity, GarminLoginActivity::class.java)) }) {
                        Text("Kirjaudu Garminiin")
                    }
                }
            }

            val ready = state.hcPermission && state.garmin
            Button(onClick = { syncNow() }, enabled = ready && !running, modifier = Modifier.fillMaxWidth()) {
                Text(if (running) "Synkronoidaan…" else "Siirrä nyt")
            }
            status?.let { Text(it) }

            if (state.garmin) {
                ImportSection(
                    context = this@MainActivity,
                    pickedFile = pickedFile.value,
                    onPickFile = { fileLauncher.launch(arrayOf("application/zip", "text/*", "application/octet-stream", "*/*")) },
                    onFileHandled = { pickedFile.value = null },
                )
            }

            TextButton(onClick = { showAdvanced = !showAdvanced }) {
                Text(if (showAdvanced) "Piilota lisäasetukset" else "Lisäasetukset")
            }
            if (showAdvanced) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Siirrä automaattisesti taustalla", Modifier.weight(1f))
                    Switch(autoSync, {
                        autoSync = it
                        settings.autoSync = it
                        AppGraph.applySchedule(this@MainActivity)
                    })
                }
                if (state.garmin) {
                    OutlinedButton(onClick = { settings.logoutGarmin(); refresh.intValue++ }) { Text("Kirjaudu ulos Garminista") }
                }
                OutlinedButton(onClick = { openHealthConnectSettings() }) { Text("Terveysyhteyden asetukset") }
                var diag by remember { mutableStateOf<String?>(null) }
                OutlinedButton(onClick = {
                    scope.launch {
                        diag = "Haetaan…"
                        diag = withContext(Dispatchers.IO) {
                            runCatching { HealthConnectSource(this@MainActivity).diagnose() }
                                .getOrElse { "Virhe: ${it.message}" }
                        }
                    }
                }) { Text("Näytä vianmääritys") }
                diag?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(onClick = {
                    settings.resetSyncHistory()
                    status = "Historia nollattu: seuraava siirto lähettää viimeisen 30 päivän punnitukset uudelleen."
                }) { Text("Lähetä viimeiset 30 päivää uudelleen") }
            }
        }
    }

    @Composable
    private fun Step(title: String, done: Boolean, content: @Composable () -> Unit) {
        Card(
            Modifier.fillMaxWidth(),
            colors = if (done) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            else CardDefaults.cardColors(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (done) "✔ " else "") + title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }

    private fun formatTime(epochSeconds: Long): String =
        DateTimeFormatter.ofPattern("d.M. 'klo' HH:mm").withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochSecond(epochSeconds))

    private fun openApp(packageName: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) startActivity(intent) else openStore(packageName)
    }

    private fun openStore(packageName: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName")))
        }
    }

    private fun openHealthConnectSettings() {
        try {
            startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            openStore(HealthConnectSource.HEALTH_CONNECT_PACKAGE)
        }
    }
}
