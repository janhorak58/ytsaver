# YT Saver

Osobní aplikace pro Android, která stahuje zvuk nebo video z YouTube do telefonu
a přehrává uložené soubory na pozadí, podobně jako Spotify.

**Stažení:** [ytsaver.apk z posledního vydání](https://github.com/janhorak58/ytsaver/releases/latest/download/ytsaver.apk)
· web: <https://janhorak58.github.io/ytsaver/>

## Co umí

- **Stáhnout** – vlož odkaz (tlačítko „Vložit“) nebo ho z aplikace YouTube pošli přes
  „Sdílet → YT Saver“. Pak zvol:
  - **Stáhnout audio** – nejlepší zvuk (M4A) i s obalem a názvem. Ukládá se do `Music/YouTube`.
  - **Stáhnout video** – MP4 do 1080p. Ukládá se do `Movies/YouTube`.

  Stahuje se na pozadí jedno po druhém. Notifikace ukazuje procenta, zbývající čas
  a nakonec „Uloženo: <název>“ nebo chybu. Soubory jsou vidět i v jiných přehrávačích
  a galerii.
- **Hledat** – přepínač nahoře volí ze dvou režimů:
  - **Vyhledávání** – napiš, co hledáš, a uvidíš 25 výsledků z YouTube s náhledem, délkou
    a kanálem. Klepnutím na výsledek zvolíš „Stáhnout audio“ nebo „Stáhnout video“.
  - **YouTube** – mobilní web YouTube přímo v aplikaci (i s přihlášením). Na stránce videa
    nebo shorts se objeví zelené tlačítko pro stažení. Tlačítko Zpět se vrací v historii
    stránky, odkazy mimo YouTube se otevřou v prohlížeči.
- **Knihovna** – seznam stažených skladeb a videí s obalem a délkou, filtr Audio/Video
  a obnovení tažením dolů. Klepnutím spustíš položku a zbytek seznamu se řadí do fronty.
  Zelené tlačítko přehraje vše, ikona vedle zapíná náhodné pořadí.
- **Přehrávač** – minipřehrávač nad spodní lištou. Po klepnutí se otevře celý přehrávač
  s posuvníkem, předchozí/další, náhodně a opakováním. Hraje dál i se zhasnutou obrazovkou
  nebo v jiné aplikaci a ovládá se z notifikace, zamykací obrazovky i sluchátek.
  Video je vidět, když je aplikace otevřená; na pozadí z něj hraje jen zvuk.
- **Nastavení** – aktualizace aplikace z GitHub Releases (sama zkontroluje novou verzi,
  stáhne APK a otevře instalaci; poprvé je potřeba povolit instalaci z této aplikace)
  a aktualizace yt-dlp.

## Po instalaci nejdřív

Otevři **Nastavení** a klepni na **„Aktualizovat yt-dlp“**. Verze přibalená v aplikaci
rychle stárne a YouTube ji začne blokovat. Aktualizuj i vždy, když stahování selže.

Při prvním spuštění povol notifikace (průběh stahování a přehrávač) a přístup ke
zvuku a videím (knihovna pak ukáže i soubory stažené dřív).

## Sestavení

Potřebuješ JDK 17+ a Android SDK (platforma 37.2 – `sdkmanager "platforms;android-37.2"`). Cestu k SDK zapiš do `local.properties`:

```
sdk.dir=/home/jan/Android/Sdk
```

### Vydání (release)

Release se podepisuje klíčem z `keystore.properties` v kořeni projektu (je v `.gitignore`,
nikdy ho necommituj):

```
storeFile=/home/jan/.android/ytsaver-release.keystore
storePassword=…
keyAlias=androiddebugkey
keyPassword=…
```

Místo souboru jdou použít proměnné prostředí `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`
a `KEY_PASSWORD`. Bez nich release build skončí chybou; debug klíčem se nikdy nepodepíše.
Klíč je stejný jako u verze 1.0, jinak by se aplikace nedala aktualizovat. Zálohuj ho mimo
počítač: když se ztratí, nainstalované kopie už žádnou aktualizaci nepřijmou.

Verze se nastavuje v `gradle.properties` (`appVersion=1.1.0`). `versionCode` se z ní počítá
jako major·10000 + minor·100 + patch.

```
./gradlew assembleRelease
```

Build zmenší kód pomocí R8, spustí kontrolu lintVital a zkopíruje výsledek do `dist/`
(není v gitu):

- `dist/ytsaver.apk` – soubor pro GitHub Releases (název musí zůstat přesně takhle,
  odkazy na stažení na něj míří)
- `dist/ytsaver-mapping.txt` – mapování pro čitelné stack trace (`retrace`); přilož ho k vydání

APK je jen pro 64bitové ARM telefony (`arm64-v8a`), tedy prakticky všechny současné.

### Ladicí build a testy

```
./gradlew assembleDebug       # → dist/ytsaver-debug.apk
./gradlew testDebugUnitTest   # unit testy (JUnit) na počítači, bez telefonu
```

## Instalace

- Přes USB s povoleným laděním: `adb install -r dist/ytsaver.apk`
- Nebo zkopíruj `dist/ytsaver.apk` do telefonu, otevři ho ve správci souborů
  a povol instalaci z neznámých zdrojů.

Aplikace je jen pro osobní použití a není v Obchodě Play.
