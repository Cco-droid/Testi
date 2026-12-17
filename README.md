# WeightBridge – Withings → Garmin Connect

Android-sovellus, joka hakee punnitukset Withingsistä ja lähettää ne Garmin Connectiin.
Mukana siirtyvät **paino**, **rasvaprosentti** ja, jos vaa'assa on ne, myös lihasmassa, luumassa,
nesteprosentti ja viskeraalirasva. Jos annat pituutesi, sovellus laskee myös BMI:n.

## Miten se toimii

1. **Withings**: virallinen [Withings Public API](https://developer.withings.com/) (OAuth2, `Measure - Getmeas`).
2. Mittauksista tehdään **FIT-tiedosto** (tyyppi *weight*, `weight_scale`-viestit), samanlainen kuin
   Garminin oma Index-vaaka tuottaa.
3. **Garmin Connect**: tiedosto ladataan Garmin Connectin upload-palveluun. Garmin ei tarjoa
   kuluttajille virallista rajapintaa painon kirjoittamiseen, joten sovellus käyttää samaa
   epävirallista rajapintaa kuin Garminin mobiilisovellus (toteutus seuraa avoimen lähdekoodin
   [garth](https://github.com/matin/garth)-kirjastoa, jota myös esim. `withings-sync` käyttää).

> ⚠️ Garmin-yhteys on epävirallinen: Garmin voi muuttaa kirjautumista tai rajapintaa milloin
> tahansa, jolloin sovellus lakkaa toimimasta, kunnes se päivitetään. Käyttö on omalla vastuulla.

Garmin-salasanaa ei tallenneta: kirjautuminen tehdään Garminin omalla kirjautumissivulla
(toimii myös kaksivaiheisen tunnistautumisen kanssa), ja sovellus tallentaa vain tokenit
sovelluksen yksityiseen tallennustilaan.

## Käyttöönotto

### 1. Luo Withings-kehittäjäsovellus

1. Kirjaudu osoitteessa <https://developer.withings.com/> → *Developer Dashboard* → luo uusi
   sovellus (*Public API integration*).
2. **Callback URL**: oletus sovelluksessa on `https://localhost/weightbridge`. Sovellus nappaa
   uudelleenohjauksen itse, joten osoitteen ei tarvitse oikeasti vastata. Jos Withings ei hyväksy
   osoitetta, käytä mitä tahansa omaa https-osoitetta (esim. GitHub Pages -sivua) ja kirjoita sama
   osoite sovellukseen.
3. Kopioi **Client ID** ja **Client Secret**.

### 2. Asenna sovellus

APK käännetään automaattisesti GitHub Actionsissa: avaa repon *Actions*-välilehti → viimeisin
*Android build* → lataa artefakti `weightbridge-debug-apk` ja asenna se puhelimeen
(salli asennus tuntemattomista lähteistä).

Vaihtoehtoisesti avaa projekti Android Studiossa ja aja `app`.

### 3. Yhdistä tilit sovelluksessa

1. Syötä Client ID, Client Secret ja Callback URL → **Yhdistä Withings** → kirjaudu ja hyväksy.
2. **Kirjaudu Garminiin** → kirjaudu Garmin-tunnuksillasi.
3. Halutessasi: pituus (BMI), kuinka monen päivän historia haetaan ensimmäisellä kerralla
   (oletus 30) ja automaattinen synkronointi 6 tunnin välein.
4. **Synkronoi nyt**.

Sovellus muistaa jo lähetetyt mittaukset, joten samaa punnitusta ei lähetetä kahdesti.
*Nollaa synkronointihistoria* hakee historian uudelleen (Garmin voi tällöin saada tuplia).

## Projektin rakenne

| Moduuli | Sisältö |
|---|---|
| `core/` | Puhdas Kotlin/JVM: Withings-asiakas, Garmin-asiakas + OAuth1-allekirjoitus, FIT-kirjoitin, synkronointilogiikka ja testit |
| `app/` | Android-käyttöliittymä (Jetpack Compose), kirjautumis-WebViewit, WorkManager-taustasynkronointi |

Testit (ei vaadi Android SDK:ta):

```sh
./gradlew :core:test
```

APK (vaatii Android SDK:n, `ANDROID_HOME` tai `local.properties`):

```sh
./gradlew :app:assembleDebug
```
