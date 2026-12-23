# OpenCode Local — eigenständiges OpenCode für Android + Hintergrund-Synchronisierung mit dem PC + Android-Werkzeuge

[English](README.md) | [Русский](README.ru.md) | [Español](README.es.md) | **Deutsch** | [Français](README.fr.md) | [中文](README.zh-CN.md) | [日本語](README.ja.md)

Ein Fork der offiziellen [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile)-Android-App,
der den vollständigen OpenCode-Server **auf dem Telefon selbst** ausführt, anstatt das Telefon als
Fernsteuerung für einen Computer zu verwenden. Wenn zusätzlich ein PC mit OpenCode gekoppelt ist,
behält die App den lokalen Server auf dem Telefon als primäres Backend bei und **zieht im
Hintergrund die Konfigurationen, API-Verbindungen und Skills des PCs**, parallel zur lokalen
Verbindung. Außerdem stellt sie dem lokalen Agenten **Android-Telefonwerkzeuge** über eine
In-App-MCP-Brücke bereit (Geräteinfo, Zwischenablage, Benachrichtigungen, Medien, Apps, Einstellungen,
Kontakte/SMS/Kalender/Standort, UI-Steuerung per Bedienungshilfen).

- **Paket:** `ai.opencode.mobilecode.local` (Debug-Build: `ai.opencode.mobilecode.local.debug`)
- **Bezeichnung:** `OpenCode Local` — wird **neben** der offiziellen OpenCode-App installiert
  (eigene Paket-ID, eigenes petrolfarbenes Icon) und ersetzt oder verändert diese nicht.
- **Aktueller Build:** `0.9.11-local.16` (versionCode 16, veröffentlichtes Release), mindestens Android 13 (API 33), arm64-v8a.
- **Quelle auf GitHub:** <https://github.com/ZuzeTt/opencode-local>
- **Maintainer-/Agent-Doku:** [`docs/local/README.md`](docs/local/README.md) — Architektur, PC-Sync-Details, Build- & Test-Checkliste, Fehlerbehebung, Android-Werkzeuge, Changelog.

## Was geändert wurde

| Datei / Bereich | Änderung |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)`, damit der Build mit dem lokal verfügbaren JDK 21 funktioniert, statt JDK 17 zu verlangen. |
| `android/app/build.gradle.kts` | Application-Id `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` für vorgefertigte native Bibliotheken, Release mit lokalem Debug-Keystore signiert. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, Berechtigungen für den Vordergrunddienst, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | Alle CLI-/Runtime-Payloads selbst aus Quellen gebaut durch `scripts/fetch-native.sh`: `libopencode_server.so` (OpenCode 2.6.7), `libcli_*.so`/`libul_*.so` (GNU-Userland + Netzwerkwerkzeuge), `libqjs_cli.so` (QuickJS-NG 0.18 static-PIE), `librg.so` (ripgrep 16.0.0 bionic), `libtcc_cli.so`/`libtcc_wrap.so` (TinyCC 0.9.28). |
| `.../app/local/LocalServerRuntime.kt` | Startet/verwendet den mitgelieferten Server auf Loopback, private HOME-/XDG-/Workspace-Verzeichnisse, zufälliges Basic-Auth-Passwort pro Installation, Health-Check `/api/info`. |
| `.../app/local/LocalServerService.kt` | Vordergrunddienst (`specialUse`), der App-Prozess und Server am Leben hält, während im Hintergrund gearbeitet wird. |
| `.../app/sync/PcSync.kt` | Zieht Konfigurationsdateien, Benutzer-Skills und gespeicherte Provider-Zugangsdaten über die HTTP-API eines gekoppelten PC-Servers in den lokalen Server mit Live-Fortschritts-Callbacks, parallelen Downloads (8 Worker), Größen-/Typ-/Verzeichnisfilterung, einem Gesamt-Timeout und lädt danach den lokalen Server neu. |
| `.../app/AppFeaturePcSync.kt` | UI-Zustand der Synchronisierung einschließlich Fortschritt, Hintergrund-Sync-Auswirkungen, automatische Synchronisierung beim Start/bei Rückkehr in den Vordergrund und nach dem Koppeln; der gekoppelte PC wird als sekundäre Quelle gespeichert, während der lokale Server aktiv bleibt. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | Bei `Action.Task` werden der lokale Server und Synchronisierungen mit gespeicherten PCs parallel gestartet; das Koppeln bzw. Hinzufügen eines Servers über die lokale Startseite wird als Koppeln einer Sync-Quelle abgefangen, statt vom Telefon wegzuwechseln; das Computer-Onboarding beim ersten Start bleibt ausgeblendet. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Sheet zur PC-Synchronisierung: Quellenliste, Status/Zähler, Jetzt synchronisieren, Vergessen, PC verbinden; lokaler Start-/Fehlerbildschirm. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | Settings → **Синхронизация с ПК** leitet zum Sync-Sheet. |
| `.../app/local/AndroidMcpServer.kt` | In-App-MCP-Server auf Loopback (legacy Streamable HTTP JSON-RPC auf `127.0.0.1:4097`, Bearer-Token), der Android-Werkzeuge bereitstellt; über `OPENCODE_CONFIG_CONTENT` in das lokale OpenCode injiziert (übersteht die PC-Konfigurationssynchronisierung). |
| `.../app/local/AndroidTools.kt` | 31 `android_*`-Werkzeuge: device_info, clipboard get/set, notifications list/notify, apps_list, open_url, launch_app, share_text, open_settings, media_control, vibrate, tts speak/stop, torch, contacts search, SMS list/send, calendar events, location, permissions_status, UI dump/tap/swipe/type, Python run/info/pip, JS run, C run, runtimes status. |
| `.../app/local/PythonRuntime.kt`, `.../src/main/python/opencode_python.py` | Eingebettetes CPython 3.14 über Chaquopy (JNI, im Prozess) mit abgefangenem stdout/stderr und Timeout für `android_python_run` / `android_python_info`. |
| `.../app/local/CliRuntimes.kt` | CLI-Runtime-Unterstützung: selbstgebautes static-PIE-QuickJS-NG (`libqjs_cli.so` in `jniLibs/arm64-v8a`), als `qjs` in `PATH` über Symlink in `local-opencode/bin` verfügbar; `android_js_run` / `android_runtimes_status`. |
| `.../app/local/AndroidNotificationListener.kt`, `AndroidAccessibilityService.kt`, `res/xml/accessibility_service_config.xml` | Optionaler Benachrichtigungszugriff + Bedienungshilfe, die die Werkzeuge für Benachrichtigungsliste und UI-Automatisierung bereitstellen. |
| `.../app/MainActivity.kt` | Startet den Vordergrunddienst beim Start der App. |
| `.../app/res/values*/strings.xml`, `colors.xml` | Englische + russische Strings für Synchronisierung/lokalen Server/Tool-Dienst, App-Name `OpenCode Local`, petrolfarbener Launcher-Hintergrund. |

Alles andere (Sitzungs-UI, Transkript, SSE-Streaming, Modelle, Verbindungen, Berechtigungen, Dateien,
Sprache usw.) stammt aus der offiziellen Android-App von Upstream.

## Funktionsweise

1. Beim Start startet die App den mitgelieferten Server:

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   mit:

   - `HOME = files/local-opencode/home` (Konfiguration, Auth, SQLite-DB, Sitzungen)
   - `XDG_*` unter diesem HOME, `TMPDIR = files/local-opencode/tmp`
   - Arbeitsverzeichnis / Standardprojekt = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = zufälliges 32-Zeichen-Geheimnis, gespeichert in app-privaten SharedPreferences
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (Android-kompatibles ripgrep; das eigene
     extrahierte ripgrep des Servers ist eine glibc-Binärdatei, die Android nicht ausführen kann)

2. Die App verbindet sich automatisch mit `http://127.0.0.1:4096` als Benutzer `opencode` mit diesem
   Passwort und verwendet den normalen OpenCode-v2-HTTP+SSE-Client. Der Server lauscht nur auf
   Loopback.

3. Modelle/Provider:
   - Kostenlose OpenCode-Modelle (Standard **Big Pickle**) funktionieren sofort ohne Konto.
   - **OpenCode Go API-Schlüssel:** Settings → Подключения → Добавить провайдера → OpenCode Go.
   - **Anmeldung mit OpenCode-Konto (Geräte-OAuth) / API-Schlüssel:** Settings → Подключения →
     Добавить провайдера → OpenCode → `OpenCode account` oder `API key (service account)`.
   - Die Eingabe von `/connect` im Composer öffnet direkt die Verbindungen.
   - Schlüssel und Sitzungen werden nur im privaten Datenverzeichnis der App auf dem Telefon gespeichert.

4. Eingebaute Agent-Werkzeuge laufen im privaten Workspace der App (`files/local-opencode/workspace`);
   das mitgelieferte Android-`rg` wird für grep/glob verwendet. Darüber hinaus registriert der Fork
   einen **Android-MCP-Server** (`android`), der dem Modell `android_*`-Telefonwerkzeuge gibt:
   - keine besondere Berechtigung: `android_device_info`, `android_clipboard_get/set`,
     `android_apps_list`, `android_open_url`, `android_launch_app`, `android_share_text`,
     `android_open_settings`, `android_media_control`, `android_vibrate`, `android_tts_speak/stop`,
     `android_permissions_status`;
   - mit Laufzeitberechtigung: `android_notify` (Benachrichtigungen), `android_torch` (Kamera),
     `android_contacts_search` (Kontakte), `android_sms_list/send`, `android_calendar_events`,
     `android_location`;
   - über Systemdienste: `android_notifications_list` (Benachrichtigungszugriff),
     `android_ui_dump/tap/swipe/type` (Bedienungshilfe — Settings → Bedienungshilfen → OpenCode Local aktivieren).
   Fehlende Berechtigungen liefern eine lesbare Fehlermeldung mit Hinweisen in den Einstellungen;
   `android_open_settings` kann den benötigten Bildschirm öffnen. KDE-Connect-Werkzeuge sind
   absichtlich nicht enthalten. Details:
   [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

### Scripting-Runtimes (hybrid: JNI + CLI, ohne Termux)

- **Python 3.14 über JNI** (Chaquopy, CPython im App-Prozess): `android_python_run` führt Code mit Timeout
  aus und liefert stdout/stderr/Fehler als JSON; `android_python_info` meldet Runtime-Details. Das
  Arbeitsverzeichnis ist der Agent-Workspace; jeder Aufruf startet mit frischen Globals.
- **QuickJS-NG 0.18 über CLI** (selbstgebautes einzelnes static-PIE-`libqjs_cli.so` in `jniLibs`, als
  `qjs` in `PATH` symlinkt): `android_js_run` führt JavaScript aus, und die Agent-Shell kann direkt
  `qjs script.js` oder `qjs -e 'print(1+1)'` aufrufen. `android_runtimes_status` meldet beide Runtimes.
- Weitere Runtimes können einem der beiden Wege folgen: native Wheels/Code → JNI (oder Begleit-APK),
  leichtgewichtige eigenständige Interpreter → CLI-Programm in `nativeLibraryDir` und `PATH`.

## Hintergrund-Synchronisierung von einem PC

Öffne **Настройки → Синхронизация с ПК** und tippe auf **Подключить ПК**. Kopple genau wie in der
offiziellen App: Führe auf dem PC `opencode pair --remote` (beliebiges Netzwerk) oder `opencode pair`
(gleiches Wi‑Fi) aus, dann scanne den QR-Code oder füge den Link ein (manuelle Adresse/Server-Passwort
funktioniert ebenfalls).

- Die lokale Startseite des Telefons und der lokale Server bleiben aktiv; der PC wird als sekundäre
  Sync-Quelle gespeichert, nicht als Ersatz für den Server auf dem Telefon.
- Die Synchronisierung läuft als Hintergrund-IO-Coroutine **parallel zum Start/der Verbindung des
  lokalen Servers** beim Start der App, bei Rückkehr zur App, direkt nach dem Koppeln und bei
  **Синхронизировать**.
- Während der Ausführung wird Live-Fortschritt im Sync-Sheet angezeigt: `Проверка связи с ПК…`,
  `Файлы конфигурации: N из M`, `Навыки: N из M`, `Подключения: N из M`, `Применение настроек…`.
- Was vom gekoppelten PC gezogen wird (über die authentifizierte HTTP-API des gekoppelten Servers):
  - die globalen Konfigurationsverzeichnisbäume des PCs, die von `/api/config` gemeldet werden (z. B.
    `~/.config/opencode`): `opencode.json(c)`, `AGENTS.md`, `agents/`, `commands/`, `skills/`,
    `plugins/` usw. Verzeichnislisten werden parallel abgefragt, danach werden Dateien parallel
    heruntergeladen (bis zu 8 gleichzeitig). `secrets/`, `cli.json`, `service.json`, `logs/`, `cache/`
    und DB-Dateien auf oberster Ebene werden übersprungen, ebenso binäre Asset-/Build-/Abhängigkeits-
    verzeichnisse (`visuals/`, `screenshots/`, `images/`, `media/`, `bin/`, `node_modules/`, `.git/`,
    `dist/`, `build/`, `target/`, …), Binär-/Medien-/Archiv-Erweiterungen und jede Datei über 1 MB.
    Dateien werden gegen Content-Length geprüft bzw. mit einer festen Obergrenze gestreamt, damit eine
    riesige Binärdatei (z. B. `~/.opencode/bin/opencode`, 271 MB) niemals über den Tunnel geladen wird;
  - von Benutzern erstellte Skills aus dem globalen Konfigurationsverzeichnis des PCs sowie jeder
    zusätzliche Skill, der vom Standardort `/api/skill` des PCs gemeldet wird (global + das Projekt,
    das dieser Ort bereits geladen hat), kopiert in das globale Skills-Verzeichnis des Telefons. Andere
    Projektorte werden **nicht** abgefragt: Ihr Start auf dem PC lädt deren Plugins/MCP-Server und kann
    auf einem PC mit vielen Projekten Minuten dauern;
  - alle gespeicherten Provider-Zugangsdaten von `/api/credential` (API-Schlüssel und OAuth-
    Anmeldungen, einschließlich ihrer geheimen Werte, die die authentifizierte OpenCode-v2-API
    zurückgibt). Lokal fehlende API-Schlüssel werden angelegt; geänderte API-Schlüssel werden
    aktualisiert; ein vorhandener lokaler OAuth-Zugang bleibt unverändert; `external`-Referenzen auf
    Zugangsdatenquellen werden übersprungen und gezählt;
  - danach wird `POST /api/location/reload` am lokalen Server aufgerufen, damit Konfigurationen, Skills
    und Provider übernommen werden.
- Das Sheet zeigt Status und Zähler pro PC (`файлов / навыков / подключений`), den Zeitpunkt der
  letzten Synchronisierung, Fehler wenn der PC offline ist, **Синхронизировать** (manueller
  Wiederholungsversuch) und **Забыть** (vergisst die PC-Quelle; bereits kopierte Daten bleiben auf dem
  Telefon).
- Ein Gesamt-Timeout von 120 s beendet eine hängende Synchronisierung mit einer lesbaren Fehlermeldung,
  statt endlos zu drehen.
- Es werden nur Zähler protokolliert; geheime Werte gelangen nie in Logs. Die Synchronisierung ist
  einseitig PC → Telefon.
- Wenn der PC aus/unerreichbar ist, funktionieren der lokale Server und der Chat weiter; die Quelle
  zeigt lediglich einen Synchronisierungsfehler.

- **Python-Paketierung & C-Compiler (`.11`)**: enthält `pip` 26.3.1, `setuptools` 84.2.1 und einen `ensurepip`-Shim; `android_python_pip` führt pip aus (`install …` installiert nach `<workspace>/.pydeps`, das `python_run` automatisch importiert; pure-Python-Wheels funktionieren). TinyCC 0.9.28 (`tcc`) liegt in `PATH`; `android_c_run` kompiliert und führt C im Speicher über `tcc -run` aus. `tcc -c`/`tcc -o` erzeugen Dateien, aber Androids W^X blockiert das Ausführen neu gelinkter Binaries aus dem App-Speicher.

- **GNU-CLI-Userland (`.12`)**: bash 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (inkl. https-Helfer), curl, wget, grep, gzip und bzip2 liegen in `PATH`. (Ursprünglich aus Termux-Bionic-Paketen übernommen; seit `.16` ist jedes davon selbst aus Quellen gebaut.) Runtime-pip setzt jetzt standardmäßig `--only-binary=:all:` und vermeidet den Android-Build-Isolation-Absturz; vorgebaute Wheels funktionieren — `pip install numpy` (2.6.0rc1 android_arm64_v8a) und Import verifiziert.

- **Runtime-Fixes (`.13`)**: lokale git-Remotes und tar-Kompressoren funktionieren (der alte Termux-`/bin/sh`-Pfad wurde auf `/system/bin/sh` gepatcht, git-upload-pack/receive-pack-Symlinks; die selbstgebauten Binaries aus `.16` backen `/system/bin/sh` direkt ein); `python_run` erbt die volle Werkzeugumgebung (PATH mit GNU-Userland, LD_LIBRARY_PATH, tcc/git/SSL-Variablen); dnspython nutzt automatisch Androids DNS-Server; freezegun funktioniert (Timeout-Hook nutzt eine ungepatchte Uhr und verfolgt nur Benutzercode). PyJWT HS256 funktioniert; RS256 braucht weiterhin `cryptography` (noch kein cp314-Android-Wheel).

- **Angehängte Bilder als Dateien (`.14`)**: Der lokale Server läuft mit `OPENCODE_FLAGS=media_blob`, daher werden angehängte Fotos/Medien im deduplizierten Blob-Store (`~/.local/share/opencode/blobs/<hash>`) gespeichert und der Modellkontext nennt den schreibgeschützten Pfad („The attached file … is also saved at …“), sodass der Agent sie mit Dateiwerkzeugen öffnen kann. Mit einem roten Testbild verifiziert: das Modell erkannte die Farbe und nannte den exakten Blob-Pfad.

- **Selbstgebautes OpenCode, leichteres APK (`.15`)**: `libopencode_server.so` wird jetzt aus OpenCode-2.6.7-Quellen + Bionic-Patches selbst gebaut (headless, ohne Rune-Web-Archiv, ohne eingebettetes ripgrep und unnötige native TUI-Libs): Binärdatei 199,2 MB → 159,0 MB, APK 153 MB → ~127 MB. Reproduzierbar mit `scripts/build-opencode-android.sh`; `scripts/fetch-native.sh` nutzt es standardmäßig. Ein zstd-Loader wurde versucht, aber Androids 17 W^X/SELinux verweigert die Ausführung von memfd/App-Speicher-Binaries (`Permission denied`) — daher bleibt es bei der Selbstkompilierung.

- **Alle übrigen mitgelieferten Binaries selbstgebaut (`.16`, Release)**: `scripts/build-selfbuilt-userland.sh` kompiliert jedes mitgelieferte CLI-Werkzeug und jede Bibliothek aus Quellen und `scripts/fetch-native.sh` ruft es auf, statt Termux-Debs herunterzuladen. Statisches musl-PIE über Zig 0.17.1: bash 5.3, coreutils 9.12 als Multicall (101 Applets), sed 4.10, gawk 5.4.2, findutils 4.11, xargs, tar 1.35, xz 5.8.5 + xzdec, zstd 1.6.0, diffutils 3.12 (diff/diff3/sdiff/cmp), grep 3.12 (ohne PCRE2), gzip 1.15, bzip2 1.0.8, jq 1.8.2 + oniguruma 6.9.10 sowie ein einzelnes static-PIE-QuickJS-NG 0.18 `qjs`. NDK r28c bionic: zlib 1.3.1, OpenSSL 4.1.1, libcurl 8.24.0, curl, wget 1.25.0, git 2.98.0 (+ `git-remote-http`, `git-sh-i18n--envsubst`), TinyCC 0.9.28 (`libtcc_cli.so` + Wrapper; auch seine `libtcc1.a` ist selbstgebaut) und ripgrep 16.0.0 (Rust, ohne PCRE2). Die veralteten `libpcre2-8.so`, `libqjs.so` und `libtcc.so` wurden entfernt; TCC `-run`, Datei-Linking und Shared Objects, statische Werkzeuge, qjs, curl/wget HTTPS und lokales git push/clone wurden alle auf dem Telefon verifiziert. Alle statischen musl-PIE-Werkzeuge (bis auf QuickJS) sind mit `-flto` gebaut; QuickJS bleibt ohne LTO (mit LTO wäre es ~26 KB größer). LTO spart ~443 KB im statischen Set; das fertige APK ist `128,688,189` Bytes groß (`.15`: `132,922,008`). Außerdem behoben: der musl-Bug `reallocarray(0)` für Regex in GNU grep/sed.

## Build

Voraussetzungen: Android SDK Platform 37/build-tools 37 (Pfad in `android/local.properties`),
JDK 21 (das `build-logic` dieses Forks verwendet `jvmToolchain(21)`; Upstream-CI verwendet 17). Zum
Neubauen der selbstgebauten nativen Payloads: Zig 0.17.x, Android NDK r28c, Rust stable mit dem
Target `aarch64-linux-android`, clang, cmake, make, perl, patch und curl (siehe
`scripts/build-selfbuilt-userland.sh`). Chaquopy/CPython und die nativen AndroidX/WebRTC-Bibliotheken
stammen weiterhin aus Maven-Abhängigkeiten; alle CLI-/Runtime-Payloads werden aus Quellen gebaut.

```sh
# Native payloads are not committed to git; fetch-native.sh builds them all from source:
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APKs:

- `OpenCode-Local-0.9.11-local.16-arm64.apk` (veröffentlichtes Release; 128,688,189 Bytes; SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; Build-Ausgabe in
  `android/app/build/outputs/apk/release/app-release.apk`; das vorherige Release ist
  `v0.9.11-local.15` mit SHA-256 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- Debug: `android/app/build/outputs/apk/debug/app-debug.apk`

Installieren/Aktualisieren **an Ort und Stelle** (gleiches Paket + Signaturschlüssel; alle App-Daten
und Sitzungen bleiben erhalten):

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## Durchgeführte Verifikation auf dem angeschlossenen Realme GT Neo 6 (Android 17)

- Nur lokaler Build: Ein frischer Start öffnet eine fertige Sitzung auf dem lokalen Server;
  Chat/Streaming, Titelerzeugung sowie die Tools `bash` und `grep` funktionieren im privaten Workspace.
- Updates wurden immer mit `adb install -r` installiert (kein Deinstallieren, kein Löschen der Daten):
  Die vorhandene Sitzung und Nachrichten überstanden den Wechsel von `0.9.11-local` → `.2` → `.3` → `.4`.
- PC-Synchronisierung getestet gegen einen isolierten temporären OpenCode-Server auf dem PC im LAN mit
  synthetischen Konfigurationen/Agents/Commands/Skills (einschließlich eines projektlokalen Skills)
  und synthetischen API-Zugangsdaten:
  - Koppeln über einen eingefügten `…/auth/connect/<code>`-Link war erfolgreich, während die lokale
    Startseite aktiv blieb;
  - die Synchronisierung meldete Dateien/Skills/Zugangsdaten; ein synchronisierter Command erschien in
    der `/`-Autovervollständigung, ein synchronisierter Skill wurde über das Skill-Tool des Modells
    geladen, synchronisierte Zugangsdaten erschienen in Settings → Подключения (OpenAI, OpenCode Go)
    und wurden tatsächlich vom lokalen Provider-Katalog übernommen;
  - ein Kaltstart mit online geschaltetem PC synchronisierte einen neu hinzugefügten PC-Command
    automatisch parallel zur lokalen Verbindung;
  - bei gestopptem PC-Server öffnete die App erneut, zeigte die lokalen Sitzungen und antwortete auf
    eine neue Nachricht (`Offline check: reply OK` → `OK`), während die Sync-Quelle den Offline-Fehler
    anzeigte.
- Testartefakte/Fake-Schlüssel wurden danach vom Telefon entfernt.
- Synchronisierung gegen das echte PC-Setup (globale Konfiguration ~280 MB / 2600 Dateien einschließlich
  `m3-expressive`-Visuals und einer 271 MB großen `~/.opencode/bin/opencode`, 44 Projekte, 6
  gespeicherte Zugangsdaten) über die OpenTunnel-Adresse:
  - Die erste Version hing, weil sie versuchte, die riesigen Dateien herunterzuladen, und jeden
    Projektort abfragte (wodurch PC-Plugins/MCP-Server starteten);
  - nach dem Filtern von Binär-/Visual-Verzeichnissen und der Beschränkung der Skill-Erkennung auf den
    Standardort des PCs dauert die Synchronisierung über den Tunnel etwa 10–15 s mit Live-Fortschritt
    (`Файлы конфигурации: 49 из 57`, dann `Навыки…`, `Подключения…`, `Применение настроек…`) und endet
    mit `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Android-Werkzeuge (`.9`): an Ort und Stelle mit erhaltenen Daten installiert; im Chat rief das
  kostenlose Modell `android_device_info` auf (Antwort: Telefon RMX3852/realme, Android 17, Akku 89 %)
  und `android_permissions_status` (listete erteilte POST_NOTIFICATIONS/CAMERA, fehlende Kontakte/SMS/
  Kalender/Standort, Listener/Bedienungshilfe noch nicht aktiviert). Berechtigungsgebundene Werkzeuge
  liefern Hinweise, bis der Benutzer sie erteilt/aktiviert.
- Scripting-Runtimes (`.10`): an Ort und Stelle mit erhaltenen Daten installiert; das Modell rief
  `android_python_run` auf (CPython 3.14.8 gab 42 aus), `android_js_run` (QuickJS gab 42 aus),
  `android_runtimes_status` (Python JNI + qjs 0.18.0 in PATH) und führte in der Shell
  `qjs -e 'print(21+21)'` → 42 aus.
- Python-Paketierung & TinyCC (`.11`): an Ort und Stelle mit erhaltenen Daten installiert; verifiziert
  `pip 26.3.1`, `setuptools 84.2.1`, `ensurepip 26.3.1`; `android_python_pip install six` → `.pydeps`,
  dann importierte `android_python_run` `six 1.17.0`; `android_python_pip --version` gab die pip-Version
  aus; `android_c_run` gab `C=42` aus; Shell `tcc -run t.c` gab `T=42` aus; `tcc -o t t.c` kompilierte
  erfolgreich, während `./t` durch Android W^X blockiert wurde (verwende `tcc -run`/`android_c_run`).
- GNU-Userland + pip-Fix (`.12`): an Ort und Stelle mit erhaltenen Daten installiert; bash 5.3.20,
  coreutils 9.12, sed 4.10, gawk 5.4.2, tar 1.35, xz 5.8.5, zstd 1.6.0, diff 3.12, grep 3.12, git 2.98.0
  init/add/commit/log, curl https → HTTP 200, wget example.com, gzip-Roundtrip; `pip install numpy` →
  2.6.0rc1 android_arm64_v8a in `.pydeps`, importiert und 15 berechnet.
- Runtime-Fixes (`.13`): an Ort und Stelle mit erhaltenen Daten installiert; lokales git
  push/clone/push funktionierte; tar -czf/-xzf-Roundtrip funktionierte; aus `python_run` heraus
  gelangen Subprozess-Aufrufe an bash/git/tcc und Umgebungsvariablen (LD_LIBRARY_PATH, GIT_EXEC_PATH,
  SSL_CERT_FILE, OPENCODE_TCC_BIN) waren vorhanden; `dns.resolver.resolve('example.com','A')` lieferte
  8.6.112.7; `freeze_time('2020-01-01')` beendete sofort mit `datetime.now().year == 2020`.
- Angehängte Bilder als Dateien (`.14`): eine rote 64×64-PNG über den Composer angehängt; das Modell
  antwortete „solid red square“ und nannte den gespeicherten schreibgeschützten Blob-Pfad
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/<hash>`.
- Selbstgebauter Server (`.15`): an Ort und Stelle mit erhaltenen Daten installiert; App startet,
  Chat + MCP-Brücke funktionieren (`android_runtimes_status`-Antwort „SELF BUILD OK; Python … Chaquopy“).
  APK 132,922,008 Bytes (~127 MiB). Test des eigenen zstd-Loaders: `memfd_create` + exec aus der
  App-UID schlägt fehl mit
  `PermissionError: [Errno 13] Permission denied: '/proc/self/fd/…'` (Android W^X/SELinux), daher
  wurde er nicht integriert.
- Alle übrigen Binaries selbstgebaut (`.16`): an Ort und Stelle mit erhaltenen Daten installiert
  (vorhandene Sitzung überstand es). `android_c_run` gab `C=42` aus; Shell-`tcc` kompilierte eine
  verlinkte ausführbare Datei und ein Shared Object (und `tcc -run` funktionierte); `qjs -e 'print(42)'`
  → 42; Versionen von bash/sed/awk/tar/xz/zstd/diff/grep/jq ausgegeben; gzip/bzip2/xz/zstd-Roundtrips
  und diff funktionierten; curl HTTPS → HTTP 200, wget lud example.com; lokales git
  init/commit/push/clone/log funktionierte, und `git ls-remote` über HTTPS lieferte den GitHub-HEAD.
  APK 128,688,189 Bytes, SHA-256 oben; `grep -E` und `sed 's///'` funktionierten auf dem Telefon
  (einschließlich der Binärdateien aus dem APK).
- Der finale Build (`.16`, non-debuggable) ist neben der unangetasteten offiziellen App
  (`ai.opencode.mobilecode`, 0.9.15) installiert; alle App-Daten und Sitzungen blieben bei jedem
  In-Place-Update erhalten.

## Herkunft / Lizenzen

- Quellcode der Mobile-App: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  Commit `dev` zum Zeitpunkt des Klonens (2026‑12‑23).
- `libopencode_server.so`: Upstream-Quellcode von OpenCode 2.6.7 + Android-Patches von
  [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) v2.6.7, headless selbstgebaut
  durch `scripts/build-opencode-android.sh` (MIT; bionic bun-termux-Runtime).
- Selbstgebaute CLI-/Runtime-Payloads (alle über `scripts/build-selfbuilt-userland.sh`): bash (GPL-3.0),
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget (GPL), xz (0BSD/LGPL), zstd
  (BSD/GPL), bzip2 (BSD-ähnlich), jq (MIT) mit oniguruma (BSD), QuickJS-NG (MIT), ripgrep (MIT/
  Unlicense, Rust bionic, ohne PCRE2), OpenSSL 4.1.1 (Apache-2.0), zlib (zlib), pcre2 (BSD, statisch
  in wget gelinkt), libcurl/curl (curl), TinyCC 0.9.28 (LGPL-2.1), git 2.98.0 (GPL-2.0).
  Die Sysroot-C-Header und Android-CRT-Objekte von TCC stammen aus dem Termux-Paket `ndk-sysroot`
  (Android-NDK-Header), während `tcc`, `libtcc1.a` und der Wrapper selbstgebaut sind.
- Chaquopy/CPython 3.14, AndroidX und WebRTC/Jingle (`libpython3.14.so`, `libjingle_peerconnection_so.so`
  usw.) bleiben Dritt-Maven-Artefakte aus Gradle-Abhängigkeiten und werden hier nicht neu gebaut.
- OpenCode selbst: <https://github.com/anomalyco/opencode>, MIT.

## Bekannte Einschränkungen

- Es werden nur native Payloads für `arm64-v8a` mitgeliefert (das Testtelefon und praktisch alle
  modernen Android-Telefone sind arm64).
- Der Serverzustand liegt im privaten App-Speicher; das Deinstallieren der App entfernt Sitzungen und
  Schlüssel. Der gemeinsame Telefonspeicher wird nicht als Workspace bereitgestellt.
- Die Reaktionsfähigkeit im Hintergrund hängt von der Benachrichtigung des Vordergrunddienstes ab; ein
  Force-Stop der App beendet den Server bis zum nächsten Start.
- Die PC-Synchronisierung kopiert rohe textuelle Konfigurationsdateien; große Binär-/Medien-Assets
  (`visuals/` eines Skills, Bilder, Archive, ausführbare Dateien) und Dateien über 1 MB werden
  übersprungen, damit die Synchronisierung auf dem Telefon schnell bleibt. Plugin- und MCP-Binärdateien,
  die spezifisch für den PC sind, werden nicht übertragen; projektlokale Konfigurationen/Agents/Commands
  außerhalb des Standardorts des PCs werden nicht kopiert. Maschinenspezifische `secrets/`-Dateien
  sowie `cli.json`/`service.json` werden absichtlich übersprungen.
- OAuth-Zugangsdaten, die lokal bereits unter derselben ID vorhanden sind, werden nicht überschrieben
  (API-Schlüssel dagegen schon).
- Der Server protokolliert harmlose `watcher backend not supported`-Fehler, weil Android kein
  inotify-basiertes Überwachen von Verzeichnissen für Apps bietet; alles andere funktioniert.
