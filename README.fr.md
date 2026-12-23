# OpenCode Local — OpenCode autonome pour Android + synchronisation PC en arrière-plan

[English](README.md) | [Русский](README.ru.md) | [Español](README.es.md) | [Deutsch](README.de.md) | **Français** | [中文](README.zh-CN.md) | [日本語](README.ja.md)

Un fork de l'application Android officielle [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile)
qui exécute le serveur OpenCode complet **sur le téléphone lui-même**, au lieu d'utiliser le
téléphone comme terminal distant pour un ordinateur. Si un PC avec OpenCode est également appairé,
l'application conserve le serveur local du téléphone comme backend principal et **récupère en
arrière-plan les configurations, connexions API et compétences du PC**, en parallèle de la
connexion locale.

- **Paquet :** `ai.opencode.mobilecode.local` (build debug : `ai.opencode.mobilecode.local.debug`)
- **Libellé :** `OpenCode Local` — s'installe **à côté** de l'application officielle OpenCode
  (identifiant de paquet distinct, icône turquoise distincte), ne la remplace pas et ne la touche pas.
- **Build actuel :** `0.9.11-local.16` (versionCode 16, release publiée), Android 13 minimum (API 33), arm64-v8a.
- **Source sur GitHub :** <https://github.com/ZuzeTt/opencode-local>

## Ce qui a été modifié

| Fichier / zone | Modification |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` afin que le build fonctionne avec le JDK 21 disponible localement au lieu d'exiger JDK 17. |
| `android/app/build.gradle.kts` | Application id `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` pour les bibliothèques natives précompilées, release signée avec le keystore debug local. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, permissions de service de premier plan, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | Tous les payloads CLI/runtime sont auto-compilés depuis les sources par `scripts/fetch-native.sh` : `libopencode_server.so` (OpenCode 2.6.7), `libcli_*.so`/`libul_*.so` (userland GNU + outils réseau), `libqjs_cli.so` (QuickJS-NG 0.18 static-PIE), `librg.so` (ripgrep 16.0.0 bionic), `libtcc_cli.so`/`libtcc_wrap.so` (TinyCC 0.9.28). |
| `.../app/local/LocalServerRuntime.kt` | Démarre/réutilise le serveur embarqué sur loopback, répertoires privés HOME/XDG/workspace, mot de passe Basic-auth aléatoire par installation, health check `/api/info`. |
| `.../app/local/LocalServerService.kt` | Service de premier plan (`specialUse`) maintenant le processus/l'app et le serveur en vie pendant le travail en arrière-plan. |
| `.../app/sync/PcSync.kt` | Récupère les fichiers de configuration, les compétences utilisateur et les identifiants fournisseurs stockés via l'API HTTP d'un serveur PC appairé vers le serveur local avec callbacks de progression en direct, téléchargements parallèles (8 workers), élagage par taille/type/répertoire, délai global, puis recharge le serveur local. |
| `.../app/AppFeaturePcSync.kt` | État UI de synchronisation incluant la progression, effets de sync en arrière-plan, auto-sync au lancement/retour au premier plan et après l'appairage ; le PC appairé est enregistré comme source secondaire tandis que le local reste actif. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | Sur `Action.Task`, démarre le serveur local et les syncs du PC enregistré en parallèle ; l'appairage/ajout de serveur depuis le Home local est intercepté comme un appairage de source de sync au lieu de quitter le téléphone ; l'onboarding ordinateur du premier lancement reste masqué. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Feuille de synchronisation avec PC : liste des sources, statut/compteurs, Synchroniser maintenant, Oublier, Connecter un PC ; écran de démarrage/erreur local. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt` ; `feature/drawer/HomeFeature*.kt` | Settings → **Синхронизация с ПК** mène à la feuille de synchronisation. |
| `.../app/MainActivity.kt` | Démarre le service de premier plan au lancement de l'application. |
| `.../app/res/values*/strings.xml`, `colors.xml` | Chaînes de sync/serveur local en anglais + russe, nom de l'app `OpenCode Local`, fond turquoise du lanceur. |

Tout le reste (UI des sessions, transcription, streaming SSE, modèles, connexions, permissions,
fichiers, voix, etc.) provient de l'application Android officielle amont.

## Fonctionnement

1. Au lancement, l'application démarre le serveur embarqué :

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   avec :

   - `HOME = files/local-opencode/home` (configuration, auth, base SQLite, sessions)
   - `XDG_*` sous ce HOME, `TMPDIR = files/local-opencode/tmp`
   - répertoire de travail / projet par défaut = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = secret aléatoire de 32 caractères stocké dans les SharedPreferences privées de l'app
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (ripgrep compatible Android ; le ripgrep
     extrait par le serveur lui-même est un binaire glibc qu'Android ne peut pas exécuter)

2. L'application se connecte automatiquement à `http://127.0.0.1:4096` en tant qu'utilisateur `opencode` avec ce mot de passe,
   en utilisant le client HTTP + SSE normal d'OpenCode v2. Le serveur écoute uniquement sur loopback.

3. Modèles/fournisseurs :
   - Les modèles gratuits OpenCode (par défaut **Big Pickle**) fonctionnent immédiatement sans compte.
   - **Clé API OpenCode Go :** Settings → Подключения → Добавить провайдера → OpenCode Go.
   - **Connexion au compte OpenCode (device OAuth) / clé API :** Settings → Подключения →
     Добавить провайдера → OpenCode → `OpenCode account` ou `API key (service account)`.
   - Taper `/connect` dans le composeur ouvre directement Подключения.
   - Les clés et sessions sont stockées uniquement dans le répertoire de données privé de l'app sur le téléphone.

4. Les outils s'exécutent dans l'espace de travail privé de l'app (`files/local-opencode/workspace`) ; le `rg`
   Android embarqué est utilisé pour grep/glob.

## Synchronisation en arrière-plan depuis un PC

Ouvrez **Настройки → Синхронизация с ПК** et appuyez sur **Подключить ПК**. Appairez exactement comme l'application officielle :
sur le PC, exécutez `opencode pair --remote` (n'importe quel réseau) ou `opencode pair` (même Wi‑Fi), puis scannez
le QR code ou collez le lien (une adresse manuelle/mot de passe serveur fonctionne aussi).

- Le Home local du téléphone et le serveur local restent actifs ; le PC est enregistré comme source de synchronisation secondaire,
  pas comme remplacement du serveur du téléphone.
- La synchronisation s'exécute comme coroutine IO en arrière-plan **en parallèle du démarrage/connexion du serveur local**,
  au lancement de l'app, au retour dans l'app, juste après l'appairage et sur **Синхронизировать**.
- La progression en direct est affichée dans la feuille de synchronisation pendant son exécution : `Проверка связи с ПК…`,
  `Файлы конфигурации: N из M`, `Навыки: N из M`, `Подключения: N из M`, `Применение настроек…`.
- Ce qu'elle récupère du PC appairé (via l'API HTTP authentifiée du serveur appairé) :
  - la/les arborescence(s) du répertoire de configuration global du PC signalée(s) par `/api/config` (par ex.
    `~/.config/opencode`) : `opencode.json(c)`, `AGENTS.md`, `agents/`, `commands/`, `skills/`,
    `plugins/`, etc. Les listages de répertoires s'exécutent concurremment, puis les fichiers sont téléchargés en parallèle
    (jusqu'à 8 à la fois). Les `secrets/`, `cli.json`, `service.json`, `logs/`, `cache/`, fichiers DB de premier niveau
    sont ignorés, tout comme les répertoires binaires d'assets/build/dépendances (`visuals/`, `screenshots/`,
    `images/`, `media/`, `bin/`, `node_modules/`, `.git/`, `dist/`, `build/`, `target/`, …),
    les extensions binaires/média/archives et tout fichier de plus de 1 Mo. Les fichiers sont vérifiés par rapport à
    Content-Length / diffusés en flux avec un plafond strict afin qu'un énorme binaire (par ex. `~/.opencode/bin/opencode`,
    271 Mo) ne soit jamais téléchargé via le tunnel ;
  - les compétences créées par l'utilisateur depuis le répertoire de configuration global du PC plus toute compétence supplémentaire signalée par
    l'emplacement `/api/skill` par défaut du PC (global + le projet que cet emplacement a déjà chargé),
    copiées dans le répertoire global de compétences du téléphone. Les autres emplacements de projet ne sont **pas** interrogés :
    les démarrer sur le PC charge leurs plugins/serveurs MCP et peut prendre des minutes sur un PC avec beaucoup de
    projets ;
  - tous les identifiants fournisseurs stockés depuis `/api/credential` (clés API et connexions OAuth, y compris
    leurs valeurs secrètes que l'API OpenCode v2 authentifiée renvoie). Les clés API absentes localement
    sont créées ; les clés API modifiées sont mises à jour ; un identifiant OAuth local existant est laissé tel quel ;
    les références de source d'identifiants `external` sont ignorées et comptées ;
  - puis appelle `POST /api/location/reload` sur le serveur local pour que configurations/compétences/fournisseurs s'appliquent.
- La feuille affiche le statut et les compteurs par PC (`файлов / навыков / подключений`), l'heure de dernière synchronisation,
  les erreurs si le PC est hors ligne, **Синхронизировать** (réessai manuel) et **Забыть** (oublie la
  source PC ; les données déjà copiées restent sur le téléphone).
- Un délai global de 120 s arrête une synchronisation bloquée avec une erreur lisible au lieu de tourner indéfiniment.
- Seuls les compteurs sont journalisés ; les valeurs secrètes n'atteignent jamais les logs. La synchronisation est unidirectionnelle PC → téléphone.
- Si le PC est éteint/injoignable, le serveur local et le chat continuent de fonctionner ; la source affiche juste une
  erreur de synchronisation.

## Outils Android pour l'agent (`.9`)

L'application embarque un pont MCP local (`AndroidMcpServer` + `AndroidTools`) qui expose au modèle des outils `android_*` :

- sans permission spéciale : `android_device_info`, `android_clipboard_get/set`, `android_apps_list`, `android_open_url`, `android_launch_app`, `android_share_text`, `android_open_settings`, `android_media_control`, `android_vibrate`, `android_tts_speak/stop`, `android_permissions_status` ;
- avec permissions d'exécution : `android_notify`, `android_torch`, `android_contacts_search`, `android_sms_list/send`, `android_calendar_events`, `android_location` ;
- via les services système : `android_notifications_list` (accès aux notifications) et `android_ui_dump/tap/swipe/type` (Accessibilité → OpenCode Local).

Le pont n'écoute que sur `127.0.0.1` avec un jeton et est injecté dans le serveur local via `OPENCODE_CONFIG_CONTENT`, la synchronisation de configuration du PC ne le supprime donc pas. KDE Connect n'est pas inclus. Détails : [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

## Runtimes de script pour l'agent (`.10`, JNI + CLI, sans Termux)

- **Python 3.14 via JNI** (Chaquopy, CPython dans le processus) : `android_python_run` exécute du code avec timeout et renvoie un JSON stdout/stderr/erreur ; `android_python_info` décrit le runtime. Le répertoire courant est le workspace de l'agent ; les globales ne persistent pas entre les appels.
- **QuickJS-NG 0.18 via CLI** (un seul `libqjs_cli.so` static-PIE auto-compilé dans `jniLibs`, lien symbolique `qjs` dans `PATH`) : `android_js_run` exécute du JavaScript et le shell de l'agent peut appeler `qjs script.js` ou `qjs -e 'print(1+1)'`. `android_runtimes_status` décrit les deux runtimes.
- Approche hybride : runtimes avec extensions natives via JNI/Chaquopy ; interpréteurs autonomes légers comme exécutables CLI dans `nativeLibraryDir` et `PATH`. L'application Termux n'est pas nécessaire.

- **Packaging Python et compilateur C (`.11`)** : `pip` 26.3.1, `setuptools` 84.2.1 et un shim `ensurepip` sont intégrés ; `android_python_pip` lance pip (`install …` installe dans `<workspace>/.pydeps`, importé automatiquement par `python_run` ; les wheels pure-Python fonctionnent). TinyCC 0.9.28 (`tcc`) est dans `PATH` et `android_c_run` compile/exécute du C en mémoire via `tcc -run` ; `tcc -c`/`tcc -o` produisent des fichiers, mais W^X d'Android empêche d'exécuter un binaire fraîchement lié depuis le stockage de l'app.

- **Userland CLI GNU (`.12`)** : bash 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (avec helper https), curl, wget, grep, gzip et bzip2 sont dans `PATH`. (Ajoutés d'abord depuis les paquets bionic de Termux ; depuis `.16`, chacun est auto-compilé depuis les sources.) Le pip d'exécution ajoute `--only-binary=:all:` par défaut, évitant le crash build-isolation sous Android ; les wheels précompilées fonctionnent — vérifié `pip install numpy` (2.6.0rc1 android_arm64_v8a) et import.

- **Correctifs runtime (`.13`)** : les remotes git locaux (push/clone/fetch) et les compresseurs tar fonctionnent (l'ancien chemin Termux `/bin/sh` était patché vers `/system/bin/sh`, liens git-upload-pack/receive-pack ; en `.16`, les binaires auto-compilés intègrent directement `/system/bin/sh`) ; `python_run` hérite de l'environnement complet (PATH avec userland GNU, LD_LIBRARY_PATH, variables tcc/git/SSL) ; dnspython utilise automatiquement les DNS Android ; freezegun fonctionne (le hook de timeout utilise une horloge non patchée et ne trace que le code utilisateur). PyJWT HS256 fonctionne ; RS256 nécessite encore `cryptography` (pas encore de wheel Android cp314).

- **Images jointes en tant que fichiers (`.14`)** : le serveur local démarre avec `OPENCODE_FLAGS=media_blob`, donc les photos/médias joints sont stockés dans le magasin de blobs dédupliqué (`~/.local/share/opencode/blobs/<hash>`) et le contexte du modèle indique le chemin en lecture seule (« The attached file … is also saved at … »), permettant à l'agent de les ouvrir avec ses outils fichiers. Vérifié avec une image rouge de test : le modèle a vu la couleur et rapporté le chemin exact du blob.

- **OpenCode auto-compilé, APK plus léger (`.15`)** : `libopencode_server.so` est désormais compilé depuis les sources OpenCode 2.6.7 + patches bionic (headless, sans archive Rune Web, sans ripgrep intégré ni bibliothèques TUI natives inutiles) : binaire 199,2 Mo → 159,0 Mo, APK 153 Mo → ~127 Mo. Reproductible via `scripts/build-opencode-android.sh` ; `scripts/fetch-native.sh` l'utilise par défaut. Un chargeur zstd a été tenté, mais W^X/SELinux d'Android 17 interdit l'exécution de binaires memfd/stockage applicatif (`Permission denied`) ; on s'arrête donc à l'auto-compilation.

- **Tous les autres binaires embarqués auto-compilés (`.16`, release)** : `scripts/build-selfbuilt-userland.sh` compile depuis les sources chaque outil/bibliothèque CLI embarqué et `scripts/fetch-native.sh` l'appelle au lieu de télécharger les debs Termux. Static musl PIE via Zig 0.17.1 : bash 5.3, coreutils 9.12 multicall (101 applets), sed 4.10, gawk 5.4.2, findutils 4.11, xargs, tar 1.35, xz 5.8.5 + xzdec, zstd 1.6.0, diffutils 3.12 (diff/diff3/sdiff/cmp), grep 3.12 (sans PCRE2), gzip 1.15, bzip2 1.0.8, jq 1.8.2 + oniguruma 6.9.10, et un seul `qjs` QuickJS-NG 0.18 static-PIE. NDK r28c bionic : zlib 1.3.1, OpenSSL 4.1.1, libcurl 8.24.0, curl, wget 1.25.0, git 2.98.0 (+ `git-remote-http`, `git-sh-i18n--envsubst`), TinyCC 0.9.28 (`libtcc_cli.so` + wrapper ; son `libtcc1.a` est aussi auto-compilé), et ripgrep 16.0.0 (Rust, sans PCRE2). Les `libpcre2-8.so`, `libqjs.so` et `libtcc.so` obsolètes ont été supprimés ; `tcc -run`, l'édition de liens fichiers et objets partagés, les outils statiques, qjs, curl/wget HTTPS et push/clone git local ont tous été vérifiés sur le téléphone. Les utilitaires static musl PIE (tous sauf QuickJS) sont compilés avec `-flto` ; QuickJS reste sans LTO (avec LTO il grossit d'environ 26 Ko) ; le LTO a apporté ~443 Ko d'économie sur l'ensemble statique, APK final `128,688,189` octets (`.15` : `132,922,008`). Correction du bug musl `reallocarray(0)` pour regexp dans GNU grep/sed.

## Compilation

Prérequis : Android SDK platform 37/build-tools 37 (chemin dans `android/local.properties`),
JDK 21 (le `build-logic` de ce fork utilise `jvmToolchain(21)` ; la CI amont utilise 17). Pour reconstruire
les payloads natifs auto-compilés : Zig 0.17.x, Android NDK r28c, Rust stable avec la cible
`aarch64-linux-android`, clang, cmake, make, perl, patch et curl (voir
`scripts/build-selfbuilt-userland.sh`). Chaquopy/CPython et les bibliothèques natives AndroidX/WebRTC
restent des dépendances Maven ; tous les payloads CLI/runtime sont compilés depuis les sources.

```sh
# Native payloads are not committed to git; fetch-native.sh builds them all from source:
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APKs :

- `OpenCode-Local-0.9.11-local.16-arm64.apk` (release publiée ; 128,688,189 octets ; SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289` ; sortie de build dans
  `android/app/build/outputs/apk/release/app-release.apk` ; release précédente
  `v0.9.11-local.15` avec SHA-256 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- debug : `android/app/build/outputs/apk/debug/app-debug.apk`

Installer/mettre à jour **sur place** (même paquet + clé de signature ; préserve toutes les données de l'app et les sessions) :

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## Vérification effectuée sur le Realme GT Neo 6 connecté (Android 17)

- Build local uniquement : un lancement à froid ouvre une session prête sur le serveur local ; chat/streaming, génération
  de titre, outils `bash` et `grep` fonctionnent dans l'espace de travail privé.
- Les mises à jour ont toujours été installées avec `adb install -r` (pas de désinstallation, pas d'effacement des données) : la session
  et les messages existants ont survécu de `0.9.11-local` → `.2` → `.3` → `.4`.
- Synchronisation PC testée contre un serveur OpenCode PC temporaire isolé sur le LAN avec
  config/agents/commands/skills synthétiques (y compris une skill locale de projet) et des identifiants API synthétiques :
  - l'appairage via un lien collé `…/auth/connect/<code>` a réussi alors que le Home local restait actif ;
  - la synchronisation a signalé fichiers/skills/identifiants ; la commande synchronisée est apparue dans l'autocomplétion `/`, la skill synchronisée
    chargée via l'outil skill du modèle, les identifiants synchronisés apparus dans Settings →
    Подключения (OpenAI, OpenCode Go) et réellement pris en charge par le catalogue local de fournisseurs ;
  - un démarrage à froid avec le PC en ligne a auto-synchronisé une nouvelle commande PC ajoutée en parallèle de la connexion
    locale ;
  - avec le serveur PC arrêté, l'app rouverte a affiché les sessions locales et répondu à un nouveau
    message (`Offline check: reply OK` → `OK`), tandis que la source de synchronisation affichait l'erreur hors ligne.
- Les artefacts de test/fausses clés ont été supprimés du téléphone ensuite.
- Synchronisation contre la configuration PC réelle (config globale ~280 Mo / 2600 fichiers incluant les visuels `m3-expressive`
  et un `~/.opencode/bin/opencode` de 271 Mo, 44 projets, 6 identifiants stockés) via
  l'adresse OpenTunnel :
  - la première version bloquait car elle essayait de télécharger les énormes fichiers et interrogeait chaque emplacement de projet
    (démarrage des plugins/serveurs MCP du PC) ;
  - après élagage des répertoires binaires/visuels et limitation de la découverte des skills à l'emplacement PC par défaut,
    la synchronisation se termine en environ 10–15 s via le tunnel avec progression en direct (`Файлы конфигурации:
    49 из 57`, puis `Навыки…`, `Подключения…`, `Применение настроек…`) et se termine par
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Tous les autres binaires auto-compilés (`.16`) : installé sur place avec données préservées (la session
  existante a survécu). `android_c_run` a affiché `C=42` ; le `tcc` du shell a compilé un exécutable lié et un
  objet partagé (et `tcc -run` a fonctionné) ; `qjs -e 'print(42)'` → 42 ; les versions de bash/sed/awk/tar/
  xz/zstd/diff/grep/jq ont été affichées ; les allers-retours gzip/bzip2/xz/zstd et diff ont fonctionné ;
  curl HTTPS → HTTP 200, wget a récupéré example.com ; init/commit/push/clone/log git local ont fonctionné, et
  `git ls-remote` en HTTPS a renvoyé le HEAD GitHub. Sur le téléphone, `grep -E` et `sed s///` ont été
  vérifiés, y compris avec les binaires extraits de l'APK. APK 128,688,189 octets, SHA-256 ci-dessus.
- Le build final (`.16`) est installé à côté de l'app officielle intacte
  (`ai.opencode.mobilecode`, 0.9.15) ; toutes les données de l'app et sessions ont été préservées à chaque
  mise à jour sur place.

## Provenance / licences

- Source de l'application mobile : [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  commit `dev` au moment du clonage (2026‑12‑23).
- `libopencode_server.so` : source amont OpenCode 2.6.7 + patches Android [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
  v2.6.7, auto-compilé headless via `scripts/build-opencode-android.sh`
  (MIT ; runtime bionic bun-termux).
- Payloads CLI/runtime auto-compilés (tous via `scripts/build-selfbuilt-userland.sh`) : bash (GPL-3.0),
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget (GPL), xz (0BSD/LGPL), zstd
  (BSD/GPL), bzip2 (BSD-like), jq (MIT) avec oniguruma (BSD), QuickJS-NG (MIT), ripgrep (MIT/
  Unlicense, Rust bionic, sans PCRE2), OpenSSL 4.1.1 (Apache-2.0), zlib (zlib), pcre2 (BSD, lié
  statiquement dans wget), libcurl/curl (curl), TinyCC 0.9.28 (LGPL-2.1), git 2.98.0 (GPL-2.0).
  Les en-têtes C du sysroot de TCC et les objets CRT Android viennent du paquet Termux `ndk-sysroot`
  (en-têtes Android NDK), tandis que `tcc`, `libtcc1.a` et le wrapper sont auto-compilés.
- Chaquopy/CPython 3.14, AndroidX et WebRTC/Jingle (`libpython3.14.so`, `libjingle_peerconnection_so.so`,
  etc.) restent des artefacts Maven tiers issus des dépendances Gradle et ne sont pas recompilés ici.
- OpenCode lui-même : <https://github.com/anomalyco/opencode>, MIT.

## Limitations connues

- Seuls les payloads natifs `arm64-v8a` sont embarqués (le téléphone de test et essentiellement tous les téléphones Android
  modernes sont arm64).
- L'état du serveur réside dans le stockage privé de l'app ; désinstaller l'app supprime les sessions/clés. Le stockage
  partagé du téléphone n'est pas exposé comme espace de travail.
- La réactivité en arrière-plan dépend de la notification du service de premier plan ; forcer l'arrêt de l'app
  arrête le serveur jusqu'au prochain lancement.
- La synchronisation PC copie les fichiers de configuration textuels bruts ; les gros assets binaires/média (visuels de skill `visuals/`, images,
  archives, exécutables) et les fichiers de plus de 1 Mo sont ignorés pour garder la synchronisation rapide sur un téléphone. Les binaires de plugins et
  MCP spécifiques au PC ne sont pas transférés ; la configuration/les agents/les commandes locaux au projet hors de
  l'emplacement par défaut du PC ne sont pas copiés. Les fichiers `secrets/` spécifiques à la machine et
  `cli.json`/`service.json` sont intentionnellement ignorés.
- Les identifiants OAuth déjà présents localement sous le même ID ne sont pas écrasés (les clés API le sont).
- Le serveur journalise des erreurs inoffensives `watcher backend not supported` parce qu'Android n'a pas
  de surveillance de répertoires inotify pour les apps ; tout le reste fonctionne.
