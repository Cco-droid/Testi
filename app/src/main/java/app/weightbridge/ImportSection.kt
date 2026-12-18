package app.weightbridge

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.weightbridge.core.BodyMeasurement
import app.weightbridge.core.withings.WithingsExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private sealed interface ImportState {
    data object Idle : ImportState
    data object Reading : ImportState
    data class Ready(val total: Int, val pending: List<BodyMeasurement>, val alreadyInGarmin: List<Long>) : ImportState
    data class Sending(val progress: String) : ImportState
    data class Done(val message: String) : ImportState
    data class Failed(val message: String) : ImportState
}

/** "Vanhat punnitukset": Withingsin vientitiedoston tuonti ja lähetys Garminiin. */
@Composable
fun ImportSection(context: Context, pickedFile: Uri?, onPickFile: () -> Unit, onFileHandled: () -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<ImportState>(ImportState.Idle) }

    LaunchedEffect(pickedFile) {
        val uri = pickedFile ?: return@LaunchedEffect
        state = ImportState.Reading
        // Luetaan erillisessä korutiinissa: valinnan nollaaminen (onFileHandled) peruuttaa
        // tämän LaunchedEffectin, mutta ei lukemista.
        scope.launch { state = readFile(context, uri) }
        onFileHandled()
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vanhat punnitukset", style = MaterialTheme.typography.titleMedium)
            when (val s = state) {
                ImportState.Idle, is ImportState.Failed, is ImportState.Done -> {
                    if (s is ImportState.Failed) Text(s.message, color = MaterialTheme.colorScheme.error)
                    if (s is ImportState.Done) Text(s.message, fontWeight = FontWeight.Medium)
                    Text("Withings vie Terveysyhteyteen vain uudet punnitukset. Vanhat saat siirrettyä näin:")
                    Text("1. Withings-sovellus: Profiili → Asetukset → Vie kaikki terveystiedot.\n" +
                        "2. Withings lähettää sähköpostiisi linkin. Lataa sen takaa zip-tiedosto puhelimeen.\n" +
                        "3. Valitse tiedosto alla olevasta napista (yleensä Lataukset-kansiossa).",
                        style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onPickFile) { Text("Valitse Withings-tiedosto") }
                }
                ImportState.Reading -> Text("Luetaan tiedostoa…")
                is ImportState.Ready -> {
                    val p = s.pending
                    if (p.isEmpty()) {
                        Text("Tiedostossa on ${s.total} punnitusta, mutta ne kaikki ovat jo Garminissa.")
                        OutlinedButton(onClick = { state = ImportState.Idle }) { Text("OK") }
                    } else {
                        val withFat = p.count { it.fatPercent != null }
                        Text("Tiedostossa on ${s.total} punnitusta. Garminiin lähetetään ${p.size} " +
                            "(${date(p.first().timestamp)} – ${date(p.last().timestamp)}), joista rasvaprosentti " +
                            "on mukana $withFat:ssa.")
                        if (s.total > p.size) {
                            Text("${s.total - p.size} ohitetaan, koska ne ovat jo Garminissa.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Huom: jos olet aiemmin syöttänyt samoja painoja Garminiin itse, ne voivat näkyä kahteen kertaan.",
                            style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                state = ImportState.Sending("Lähetetään…")
                                scope.launch {
                                    state = withContext(Dispatchers.IO) {
                                        try {
                                            val n = AppGraph.engine(context).uploadImported(p, s.alreadyInGarmin) { line ->
                                                scope.launch { state = ImportState.Sending(line) }
                                            }
                                            ImportState.Done("Valmis: $n vanhaa punnitusta lähetetty Garminiin.")
                                        } catch (e: Exception) {
                                            ImportState.Failed("Lähetys keskeytyi: ${e.message}. " +
                                                "Voit valita tiedoston uudelleen, jo lähetetyt ohitetaan.")
                                        }
                                    }
                                }
                            }) { Text("Lähetä Garminiin") }
                            OutlinedButton(onClick = { state = ImportState.Idle }) { Text("Peruuta") }
                        }
                    }
                }
                is ImportState.Sending -> Text(s.progress)
            }
        }
    }
}

private suspend fun readFile(context: Context, uri: Uri): ImportState = withContext(Dispatchers.IO) {
    try {
        withTimeout(120_000) {
            val all = context.contentResolver.openInputStream(uri)?.use { WithingsExport.read(it, ZoneId.systemDefault()) }
                ?: return@withTimeout ImportState.Failed("Tiedostoa ei voitu avata")
            if (all.isEmpty()) return@withTimeout ImportState.Failed("Tiedostosta ei löytynyt punnituksia")
            val inGarmin = withTimeoutOrNull(30_000) {
                runCatching { HealthConnectSource(context).allWeightTimestamps() }.getOrNull()
            } ?: emptyList()
            val pending = AppGraph.engine(context).pendingImports(all, inGarmin)
            ImportState.Ready(all.size, pending, inGarmin)
        }
    } catch (e: TimeoutCancellationException) {
        ImportState.Failed("Tiedoston lukeminen kesti liian kauan. Kokeile uudelleen.")
    } catch (e: CancellationException) {
        throw e
    } catch (e: WithingsExport.ParseException) {
        ImportState.Failed(e.message ?: "Tiedostoa ei voitu lukea")
    } catch (e: OutOfMemoryError) {
        ImportState.Failed("Tiedosto on liian suuri luettavaksi")
    } catch (e: Exception) {
        ImportState.Failed("Tiedostoa ei voitu lukea: ${e.message ?: e.javaClass.simpleName}")
    }
}

private fun date(epochSeconds: Long): String =
    DateTimeFormatter.ofPattern("d.M.yyyy").withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(epochSeconds))
