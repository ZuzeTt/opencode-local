# OpenCode Local — eigenständiges OpenCode für Android + Hintergrund-Synchronisierung mit dem PC

[English](README.md) | [Русский](README.ru.md) | [Español](README.es.md) | **Deutsch** | [Français](README.fr.md) | [中文](README.zh-CN.md) | [日本語](README.ja.md)

Ein Fork der offiziellen [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile)-Android-App,
der den vollständigen OpenCode-Server **auf dem Telefon selbst** ausführt, anstatt das Telefon als
Fernsteuerung für einen Computer zu verwenden. Wenn zusätzlich ein PC mit OpenCode gekoppelt ist,
behält die App den lokalen Server auf dem Telefon als primäres Backend bei und **zieht im
Hintergrund die Konfigurationen, API-Verbindungen und Skills des PCs**, parallel zur lokalen
Verbindung.

- **Paket:** `ai.opencode.mobilecode.local` (Debug-Build: `ai.opencode.mobilecode.local.debug`)
- **Bezeichnung:** `OpenCode Local` — wird **neben** der offiziellen OpenCode-App installiert
  (eigene Paket-ID, eigenes petrolfarbenes Icon) und ersetzt oder verändert diese nicht.
- **Aktueller Build:** `0.9.11-local.15` (versionCode 15), mindestens Android 13 (API 33), arm64-v8a.
- **Quelle auf GitHub:** <https://github.com/ZuzeTt/opencode-local>

## Was geändert wurde

| Datei / Bereich | Änderung |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)`, damit der Build mit dem lokal verfügbaren JDK 21 funktioniert, statt JDK 17 zu verlangen. |
| `android/app/build.gradle.kts` | Application-Id `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` für vorgefertigte native Bibliotheken, Release mit lokalem Debug-Keystore signiert. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, Berechtigungen für den Vordergrunddienst, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | Mitgelieferte `libopencode_server.so` (nativer aarch64-Build von OpenCode 2.6.7), `librg.so` (Termux ripgrep 16.0.0), `libpcre2-8.so`. |
| `.../app/local/LocalServerRuntime.kt` | Startet/verwendet den mitgelieferten Server auf Loopback, private HOME-/XDG-/Workspace-Verzeichnisse, zufälliges Basic-Auth-Passwort pro Installation, Health-Check `/api/info`. |
| `.../app/local/LocalServerService.kt` | Vordergrunddienst (`specialUse`), der App-Prozess und Server am Leben hält, während im Hintergrund gearbeitet wird. |
| `.../app/sync/PcSync.kt` | Zieht Konfigurationsdateien, Benutzer-Skills und gespeicherte Provider-Zugangsdaten über die HTTP-API eines gekoppelten PC-Servers in den lokalen Server mit Live-Fortschritts-Callbacks, parallelen Downloads (8 Worker), Größen-/Typ-/Verzeichnisfilterung, einem Gesamt-Timeout und lädt danach den lokalen Server neu. |
| `.../app/AppFeaturePcSync.kt` | UI-Zustand der Synchronisierung einschließlich Fortschritt, Hintergrund-Sync-Auswirkungen, automatische Synchronisierung beim Start/bei Rückkehr in den Vordergrund und nach dem Koppeln; der gekoppelte PC wird als sekundäre Quelle gespeichert, während der lokale Server aktiv bleibt. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | Bei `Action.Task` werden der lokale Server und Synchronisierungen mit gespeicherten PCs parallel gestartet; das Koppeln bzw. Hinzufügen eines Servers über die lokale Startseite wird als Koppeln einer Sync-Quelle abgefangen, statt vom Telefon wegzuwechseln; das Computer-Onboarding beim ersten Start bleibt ausgeblendet. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Sheet zur PC-Synchronisierung: Quellenliste, Status/Zähler, Jetzt synchronisieren, Vergessen, PC verbinden; lokaler Start-/Fehlerbildschirm. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | Settings → **Синхронизация с ПК** leitet zum Sync-Sheet. |
| `.../app/MainActivity.kt` | Startet den Vordergrunddienst beim Start der App. |
| `.../app/res/values*/strings.xml`, `colors.xml` | Englische + russische Strings für Synchronisierung/lokalen Server, App-Name `OpenCode Local`, petrolfarbener Launcher-Hintergrund. |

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

4. Tools laufen im privaten Workspace der App (`files/local-opencode/workspace`); das mitgelieferte
   Android-`rg` wird für grep/glob verwendet.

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

## Android-Werkzeuge für den Agenten (`.9`)

Die App enthält eine lokale MCP-Brücke (`AndroidMcpServer` + `AndroidTools`), die dem Modell `android_*`-Werkzeuge bereitstellt:

- ohne besondere Berechtigungen: `android_device_info`, `android_clipboard_get/set`, `android_apps_list`, `android_open_url`, `android_launch_app`, `android_share_text`, `android_open_settings`, `android_media_control`, `android_vibrate`, `android_tts_speak/stop`, `android_permissions_status`;
- mit Laufzeitberechtigungen: `android_notify`, `android_torch`, `android_contacts_search`, `android_sms_list/send`, `android_calendar_events`, `android_location`;
- über Systemdienste: `android_notifications_list` (Benachrichtigungszugriff) und `android_ui_dump/tap/swipe/type` (Bedienungshilfen → OpenCode Local).

Die Brücke lauscht nur auf `127.0.0.1` mit einem Token und wird dem lokalen Server über `OPENCODE_CONFIG_CONTENT` injiziert; die PC-Konfigurationssynchronisierung entfernt sie daher nicht. KDE Connect ist nicht enthalten. Details: [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

## Scripting-Runtimes für den Agenten (`.10`, JNI + CLI, ohne Termux)

- **Python 3.14 über JNI** (Chaquopy, CPython im App-Prozess): `android_python_run` führt Code mit Timeout aus und liefert JSON mit stdout/stderr/Fehler; `android_python_info` zeigt Runtime-Infos. Arbeitsverzeichnis ist der Agent-Workspace; Globals bleiben nicht zwischen Aufrufen erhalten.
- **QuickJS-NG 0.18 über CLI** (`libqjs_cli.so` + `libqjs.so` in `jniLibs`, Symlink `qjs` in `PATH`): `android_js_run` führt JavaScript aus, und die Agent-Shell kann direkt `qjs script.js` oder `qjs -e 'print(1+1)'` aufrufen. `android_runtimes_status` meldet beide Runtimes.
- Hybrider Ansatz: Runtimes mit nativen Erweiterungen über JNI/Chaquopy, leichte eigenständige Interpreter als CLI-Programme in `nativeLibraryDir` und `PATH`. Die Termux-App ist nicht nötig.

- **Python-Paketierung & C-Compiler (`.11`)**: enthält `pip` 26.3.1, `setuptools` 84.2.1 und einen `ensurepip`-Shim; `android_python_pip` führt pip aus (`install …` installiert nach `<workspace>/.pydeps`, das `python_run` automatisch importiert; pure-Python-Wheels funktionieren). TinyCC 0.9.28 (`tcc`) liegt in `PATH`; `android_c_run` kompiliert und führt C im Speicher über `tcc -run` aus. `tcc -c`/`tcc -o` erzeugen Dateien, aber Androids W^X blockiert das Ausführen neu gelinkter Binaries aus dem App-Speicher.

- **GNU-CLI-Userland (`.12`)**: bash 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (inkl. https-Helfer), curl, wget, grep, gzip und bzip2 liegen in `PATH` (Termux-Bionic-Binaries in `jniLibs`). Runtime-pip setzt jetzt standardmäßig `--only-binary=:all:` und vermeidet den Android-Build-Isolation-Absturz; vorgebaute Wheels funktionieren — `pip install numpy` (2.6.0rc1 android_arm64_v8a) und Import verifiziert.

- **Runtime-Fixes (`.13`)**: lokale git-Remotes (push/clone/fetch) und tar-Kompressoren funktionieren (Termux-`/bin/sh`-Pfad auf `/system/bin/sh` gepatcht, git-upload-pack/receive-pack-Symlinks); `python_run` erbt die volle Werkzeugumgebung (PATH mit GNU-Userland, LD_LIBRARY_PATH, tcc/git/SSL-Variablen); dnspython nutzt automatisch Androids DNS-Server; freezegun funktioniert (Timeout-Hook nutzt eine ungepatchte Uhr und traçiert nur Benutzercode). PyJWT HS256 funktioniert; RS256 braucht weiterhin `cryptography` (noch kein cp314-Android-Wheel).

- **Angehängte Bilder als Dateien (`.14`)**: Der lokale Server läuft mit `OPENCODE_FLAGS=media_blob`, daher werden angehängte Fotos/Medien im deduplizierten Blob-Store (`~/.local/share/opencode/blobs/<hash>`) gespeichert und der Modellkontext nennt den schreibgeschützten Pfad („The attached file … is also saved at …“), sodass der Agent sie mit Dateiwerkzeugen öffnen kann. Mit einem roten Testbild verifiziert: das Modell erkannte die Farbe und nannte den exakten Blob-Pfad.

- **Selbstgebautes OpenCode, leichteres APK (`.15`)**: `libopencode_server.so` wird jetzt aus OpenCode-2.6.7-Quellen + Bionic-Patches selbst gebaut (headless, ohne Rune-Web-Archiv, ohne eingebettetes ripgrep und unnötige native TUI-Libs): Binärdatei 199,2 MB → 159,0 MB, APK 153 MB → ~127 MB. Reproduzierbar mit `scripts/build-opencode-android.sh`; `scripts/fetch-native.sh` nutzt es standardmäßig. Ein zstd-Loader wurde versucht, aber Androids 17 W^X/SELinux verweigert die Ausführung von memfd/App-Speicher-Binaries (`Permission denied`) — daher bleibt es bei der Selbstkompilierung.

## Build

Voraussetzungen: Android SDK Platform 37/build-tools 37 (Pfad in `android/local.properties`),
JDK 21 (das `build-logic` dieses Forks verwendet `jvmToolchain(21)`; Upstream-CI verwendet 17).

```sh
# Prebuilt arm64 native payloads are not committed to git (server binary is 191 MB):
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.15 OC_VERSION_CODE=15 ./gradlew :app:assembleRelease -x lint
```

APKs:

- `OpenCode-Local-0.9.11-local.15-arm64.apk` (Kopie der Release-APK; Build-Ausgaben in
  `android/app/build/outputs/apk/release/app-release.apk`; SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- Debug: `android/app/build/outputs/apk/debug/app-debug.apk`

Installieren/Aktualisieren **an Ort und Stelle** (gleiches Paket + Signaturschlüssel; alle App-Daten
und Sitzungen bleiben erhalten):

```sh
adb install -r OpenCode-Local-0.9.11-local.15-arm64.apk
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
- Der finale Build (`.7`, nicht debuggable) ist neben der unangetasteten offiziellen App
  (`ai.opencode.mobilecode`, 0.9.15) installiert; alle App-Daten und Sitzungen blieben bei jedem
  In-Place-Update erhalten.

## Herkunft / Lizenzen

- Quellcode der Mobile-App: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  Commit `dev` zum Zeitpunkt des Klonens (2026‑12‑23).
- `libopencode_server.so`: Upstream-Quellcode von OpenCode 2.6.7, nativ für Android bionic aarch64
  gebaut von [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) (MIT), Release
  `v2.6.7`, SHA-256 der in `jniLibs` abgelegten Binärdatei:
  `e803f8a0a9ab1359a8cebf047eddb2508425bff4419eabfb4f579dcea8f89dbb`.
- `librg.so` (ripgrep 16.0.0) und `libpcre2-8.so` (pcre2 10.50) aus Termux-aarch64-Paketen
  (MIT/BSD-Lizenzen).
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
