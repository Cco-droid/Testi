# WeightBridge – Withings → Garmin Connect

Android-sovellus, joka siirtää **painon** ja **rasvaprosentin** Withings-vaa'alta Garmin Connectiin.
Ohjelmointitaitoja tai Withings-kehittäjätiliä ei tarvita.

## Lataa

📥 **https://github.com/Cco-droid/Testi/releases/latest/download/WeightBridge.apk**

Avaa linkki puhelimen selaimessa → avaa ladattu tiedosto → salli asennus tästä lähteestä → **Asenna**.
(Jos Play Protect varoittaa: *Lisätietoja* → *Asenna silti*.)

## Käyttöönotto (kerran)

Sovellus opastaa vaiheet näytöllä:

1. **Anna lupa** – sovellus saa lukea painon ja rasvaprosentin Terveysyhteydestä (Health Connect).
2. **Withings → Terveysyhteys** – Withings-sovelluksessa: Profiili → Asetukset →
   Kumppanisovellukset / Yhdistetyt sovellukset → Health Connect → salli paino ja rasvaprosentti.
   Kun yhteys toimii, sovellus näyttää viimeisimmän punnituksesi.
3. **Kirjaudu Garminiin** – samoilla tunnuksilla kuin Garmin Connect -sovellukseen.

Tämän jälkeen punnitukset siirtyvät itsestään: aina kun avaat sovelluksen ja taustalla noin
6 tunnin välein (jos puhelin sallii taustalukemisen).

## Miten se toimii

```
Withings-vaaka → Withings-sovellus → Terveysyhteys → WeightBridge → Garmin Connect
```

- Withings-sovellus kirjoittaa punnitukset Googlen Terveysyhteyteen (Health Connect).
- WeightBridge lukee ne sieltä ja tekee FIT-tiedoston (sama muoto kuin Garminin omalla Index-vaa'alla).
- Tiedosto ladataan Garmin Connectiin. Garmin ei tarjoa kuluttajille virallista rajapintaa painon
  kirjoittamiseen, joten sovellus käyttää samaa epävirallista rajapintaa kuin Garminin
  mobiilisovellus (toteutus seuraa avoimen lähdekoodin [garth](https://github.com/matin/garth)-kirjastoa).

> ⚠️ Garmin-yhteys on epävirallinen: Garmin voi muuttaa sitä milloin tahansa, jolloin siirto
> lakkaa toimimasta, kunnes sovellus päivitetään.

Garmin-salasanaa ei tallenneta: kirjautuminen tehdään Garminin omalla kirjautumissivulla, ja
sovellus säilyttää vain kirjautumistunnisteen puhelimessa. Garminin itse Terveysyhteyteen
kirjoittamia painoja ei lähetetä takaisin Garminiin.

## Kehittäjille

| Moduuli | Sisältö |
|---|---|
| `core/` | Puhdas Kotlin/JVM: Garmin-asiakas + OAuth1-allekirjoitus, FIT-kirjoitin, synkronointilogiikka, testit |
| `app/` | Android-käyttöliittymä (Compose), Health Connect -lukija, Garmin-kirjautuminen, WorkManager |

```sh
./gradlew :core:test            # testit, ei vaadi Android SDK:ta
./gradlew :app:assembleRelease  # APK, vaatii Android SDK:n
```

Jokainen push kääntää APK:n GitHub Actionsissa ja päivittää julkaisun `latest`.
APK allekirjoitetaan repossa olevalla avaimella (`app/signing/`), jotta päivitykset asentuvat
vanhan version päälle. Avain on tarkoitettu vain henkilökohtaiseen käyttöön.
