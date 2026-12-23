# OpenCode Local — OpenCode independiente para Android + sincronización en segundo plano con PC

[English](README.md) | [Русский](README.ru.md) | **Español** | [Deutsch](README.de.md) | [Français](README.fr.md) | [中文](README.zh-CN.md) | [日本語](README.ja.md)

Un fork de la app oficial de Android [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile)
que ejecuta el servidor completo de OpenCode **en el propio teléfono**, en lugar de usar el teléfono
como remoto de una computadora. Si además hay un PC con OpenCode emparejado, la app mantiene el
servidor local del teléfono como backend principal y **descarga en segundo plano las configuraciones,
las conexiones de API y las skills del PC**, en paralelo con la conexión local.

- **Paquete:** `ai.opencode.mobilecode.local` (compilación de depuración: `ai.opencode.mobilecode.local.debug`)
- **Etiqueta:** `OpenCode Local` — se instala **junto a** la app oficial de OpenCode (id de paquete
  distinto, icono verde azulado distinto), no la reemplaza ni la modifica.
- **Compilación actual:** `0.9.11-local.15` (versionCode 15), mínimo Android 13 (API 33), arm64-v8a.
- **Código fuente en GitHub:** <https://github.com/ZuzeTt/opencode-local>

## Qué se cambió

| Archivo / área | Cambio |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` para que la compilación funcione con el JDK 21 disponible localmente en lugar de requerir JDK 17. |
| `android/app/build.gradle.kts` | Id de aplicación `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` para las librerías nativas precompiladas, release firmado con el keystore de depuración local. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, permisos de servicio en primer plano, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | `libopencode_server.so` incluido (compilación nativa aarch64 de OpenCode 2.6.7), `librg.so` (ripgrep 16.0.0 de Termux), `libpcre2-8.so`. |
| `.../app/local/LocalServerRuntime.kt` | Inicia/reutiliza el servidor incluido en loopback, directorios privados HOME/XDG/workspace, contraseña Basic-auth aleatoria por instalación, comprobación de estado `/api/info`. |
| `.../app/local/LocalServerService.kt` | Servicio en primer plano (`specialUse`) que mantiene vivo el proceso/servidor de la app mientras trabaja en segundo plano. |
| `.../app/sync/PcSync.kt` | Descarga archivos de configuración, skills de usuario y credenciales de proveedores almacenadas desde la API HTTP de un servidor de PC emparejado hacia el servidor local, con callbacks de progreso en vivo, descargas paralelas (8 trabajadores), filtrado por tamaño/tipo/directorio, un tiempo de espera global y luego recarga el servidor local. |
| `.../app/AppFeaturePcSync.kt` | Estado de la UI de sincronización, incluido el progreso, efectos de sincronización en segundo plano, auto-sincronización al iniciar/pasar a primer plano y después del emparejamiento; el PC emparejado se guarda como fuente secundaria mientras la local sigue activa. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | En `Action.Task` inicia el servidor local y las sincronizaciones del PC guardado en paralelo; el emparejamiento/agregar servidor mediante el Home local se intercepta como emparejamiento de una fuente de sincronización en vez de cambiar de teléfono; la introducción de primer uso para computadora permanece oculta. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Hoja Sincronizar con PC: lista de fuentes, estado/conteos, Sincronizar ahora, Olvidar, Conectar un PC; pantalla de arranque/error del servidor local. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | Ajustes → fila **Синхронизация с ПК** lleva a la hoja de sincronización. |
| `.../app/MainActivity.kt` | Inicia el servicio en primer plano al arrancar la app. |
| `.../app/res/values*/strings.xml`, `colors.xml` | Cadenas de sincronización/servidor local en inglés y ruso, nombre de la app `OpenCode Local`, fondo del lanzador verde azulado. |

Todo lo demás (UI de sesiones, transcripción, streaming SSE, modelos, conexiones, permisos, archivos,
voz, etc.) es la app oficial de Android de upstream.

## Cómo funciona

1. Al iniciar, la app arranca el servidor incluido:

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   con:

   - `HOME = files/local-opencode/home` (configuración, auth, base de datos SQLite, sesiones)
   - `XDG_*` bajo ese HOME, `TMPDIR = files/local-opencode/tmp`
   - directorio de trabajo / proyecto por defecto = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = secreto aleatorio de 32 caracteres almacenado en SharedPreferences privado de la app
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (ripgrep compatible con Android; el ripgrep
     propio que extrae el servidor es un binario glibc que Android no puede ejecutar)

2. La app se conecta automáticamente a `http://127.0.0.1:4096` como usuario `opencode` con esa
   contraseña, usando el cliente HTTP + SSE normal de OpenCode v2. El servidor escucha solo en loopback.

3. Modelos/proveedores:
   - Los modelos gratuitos de OpenCode (por defecto **Big Pickle**) funcionan de inmediato sin cuenta.
   - **Clave de API de OpenCode Go:** Ajustes → Подключения → Добавить провайдера → OpenCode Go.
   - **Inicio de sesión en cuenta de OpenCode (OAuth de dispositivo) / clave de API:** Ajustes →
     Подключения → Добавить провайдера → OpenCode → `OpenCode account` o `API key (service account)`.
   - Escribir `/connect` en el compositor abre Conexiones directamente.
   - Las claves y las sesiones se guardan solo en el directorio de datos privado de la app en el teléfono.

4. Las herramientas se ejecutan dentro del workspace privado de la app (`files/local-opencode/workspace`);
   el `rg` de Android incluido se usa para grep/glob.

## Sincronización en segundo plano desde un PC

Abre **Настройки → Синхронизация с ПК** y toca **Подключить ПК**. Empareja exactamente como la app
oficial: en el PC ejecuta `opencode pair --remote` (cualquier red) u `opencode pair` (misma Wi‑Fi),
luego escanea el código QR o pega el enlace (también funciona la dirección manual/contraseña del
servidor).

- El Home local del teléfono y el servidor local siguen activos; el PC se guarda como fuente de
  sincronización secundaria, no como reemplazo del servidor del teléfono.
- La sincronización se ejecuta como una corrutina de IO en segundo plano **en paralelo con el arranque/conexión
  del servidor local**, al iniciar la app, al volver a la app, justo después del emparejamiento y en
  **Синхронизировать**.
- El progreso en vivo se muestra en la hoja de sincronización mientras se ejecuta: `Проверка связи с ПК…`,
  `Файлы конфигурации: N из M`, `Навыки: N из M`, `Подключения: N из M`, `Применение настроек…`.
- Qué descarga del PC emparejado (usando la API HTTP autenticada del servidor emparejado):
  - el (los) árbol(es) del directorio de configuración global del PC informado(s) por `/api/config` (p.
    ej. `~/.config/opencode`): `opencode.json(c)`, `AGENTS.md`, `agents/`, `commands/`, `skills/`,
    `plugins/`, etc. Los listados de directorios se ejecutan de forma concurrente, luego los archivos se
    descargan en paralelo (hasta 8 a la vez). Se omiten en el nivel superior `secrets/`, `cli.json`,
    `service.json`, `logs/`, `cache/`, archivos de BD, así como los directorios de activos binarios/compilación/dependencias
    (`visuals/`, `screenshots/`, `images/`, `media/`, `bin/`, `node_modules/`, `.git/`, `dist/`, `build/`, `target/`, …),
    las extensiones binarias/de medios/archivo, y cualquier archivo de más de 1 MB. Los archivos se verifican contra
    Content-Length / se transmiten con un tope estricto para que un binario enorme (p. ej.
    `~/.opencode/bin/opencode`, 271 MB) nunca se descargue por el túnel;
  - skills creadas por el usuario desde el directorio de configuración global del PC, más cualquier skill extra
    informada por la ubicación `/api/skill` por defecto del PC (global + el proyecto que esa ubicación ya tiene
    cargado), copiadas en el directorio global de skills del teléfono. Otras ubicaciones de proyectos
    **no** se consultan: arrancarlas en el PC carga sus plugins/servidores MCP y puede tardar minutos en un PC con muchos
    proyectos;
  - todas las credenciales de proveedores almacenadas desde `/api/credential` (claves de API e inicios de sesión OAuth,
    incluidos sus valores secretos, que la API autenticada de OpenCode v2 devuelve). Las claves de API que faltan localmente
    se crean; las claves de API modificadas se actualizan; una credencial OAuth local existente se deja como está;
    las referencias de fuente de credenciales `external` se omiten y se cuentan;
  - luego llama a `POST /api/location/reload` en el servidor local para que se apliquen configuraciones/skills/proveedores.
- La hoja muestra el estado y los recuentos por PC (`файлов / навыков / подключений`), la hora de la última sincronización,
  errores cuando el PC está desconectado, **Синхронизировать** (reintento manual) y **Забыть** (olvida
  la fuente del PC; los datos ya copiados permanecen en el teléfono).
- Un tiempo de expiración global de 120 s detiene una sincronización atascada con un error legible en vez de girar para siempre.
- Solo se registran recuentos en el log; los valores secretos nunca llegan al log. La sincronización es unidireccional PC → teléfono.
- Si el PC está apagado/inaccesible, el servidor local y el chat siguen funcionando; la fuente solo muestra un
  error de sincronización.

## Herramientas Android para el agente (`.9`)

La app incluye un puente MCP local (`AndroidMcpServer` + `AndroidTools`) que expone al modelo herramientas `android_*`:

- sin permisos especiales: `android_device_info`, `android_clipboard_get/set`, `android_apps_list`, `android_open_url`, `android_launch_app`, `android_share_text`, `android_open_settings`, `android_media_control`, `android_vibrate`, `android_tts_speak/stop`, `android_permissions_status`;
- con permisos de ejecución: `android_notify`, `android_torch`, `android_contacts_search`, `android_sms_list/send`, `android_calendar_events`, `android_location`;
- mediante servicios del sistema: `android_notifications_list` (acceso a notificaciones) y `android_ui_dump/tap/swipe/type` (Accesibilidad → OpenCode Local).

El puente escucha solo en `127.0.0.1` con un token y se inyecta en el servidor local mediante `OPENCODE_CONFIG_CONTENT`, por lo que la sincronización de configuración del PC no lo elimina. KDE Connect no está incluido. Detalles: [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

## Runtimes de scripting para el agente (`.10`, JNI + CLI, sin Termux)

- **Python 3.14 vía JNI** (Chaquopy, CPython en el proceso): `android_python_run` ejecuta código con timeout y devuelve JSON con stdout/stderr/error; `android_python_info` muestra datos del runtime. El directorio de trabajo es el workspace del agente; las variables globales no persisten entre llamadas.
- **QuickJS-NG 0.18 vía CLI** (`libqjs_cli.so` + `libqjs.so` en `jniLibs`, symlink `qjs` en `PATH`): `android_js_run` ejecuta JavaScript y el shell del agente puede llamar directamente a `qjs script.js` o `qjs -e 'print(1+1)'`. `android_runtimes_status` informa ambos runtimes.
- Enfoque híbrido: runtimes con extensiones nativas por JNI/Chaquopy; intérpretes autónomos ligeros como ejecutables CLI en `nativeLibraryDir` y `PATH`. No requiere la app Termux.

- **Empaquetado de Python y compilador C (`.11`)**: incluye `pip` 26.3.1, `setuptools` 84.2.1 y un shim `ensurepip`; `android_python_pip` ejecuta pip (`install …` instala en `<workspace>/.pydeps`, importado automáticamente por `python_run`; funcionan las ruedas pure-Python). TinyCC 0.9.28 (`tcc`) está en `PATH` y `android_c_run` compila y ejecuta C en memoria con `tcc -run`; `tcc -c`/`tcc -o` generan archivos, pero W^X de Android bloquea ejecutar binarios recién enlazados desde el almacenamiento de la app.

- **Userland CLI GNU (`.12`)**: bash 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (con helper https), curl, wget, grep, gzip y bzip2 están en `PATH` (binarios bionic de Termux en `jniLibs`). El pip de runtime añade ahora `--only-binary=:all:` por defecto, evitando el fallo de build-isolation en Android; las ruedas precompiladas funcionan: verificado `pip install numpy` (2.6.0rc1 android_arm64_v8a) e importación.

- **Correcciones de runtime (`.13`)**: funcionan los remotos git locales (push/clone/fetch) y los compresores de tar (ruta Termux `/bin/sh` parcheada a `/system/bin/sh`, symlinks git-upload-pack/receive-pack); `python_run` hereda el entorno completo de herramientas (PATH con userland GNU, LD_LIBRARY_PATH, vars tcc/git/SSL); dnspython se configura automáticamente con los DNS de Android; freezegun funciona (el hook de timeout usa un reloj sin parchear y solo traza código de usuario). PyJWT HS256 funciona; RS256 aún requiere `cryptography` (sin wheel Android cp314 todavía).

- **Imágenes adjuntas como archivos (`.14`)**: el servidor local se inicia con `OPENCODE_FLAGS=media_blob`, así que las fotos/media adjuntas se guardan en el almacén de blobs deduplicado (`~/.local/share/opencode/blobs/<hash>`) y el contexto del modelo indica la ruta guardada de solo lectura («The attached file … is also saved at …»), permitiendo al agente abrirlas con herramientas de archivos. Verificado con una imagen roja de prueba: el modelo vio el color e informó la ruta exacta del blob.

- **OpenCode auto-compilado y APK más ligero (`.15`)**: `libopencode_server.so` ahora se compila desde el código fuente de OpenCode 2.6.7 + parches bionic (headless, sin archivo Rune Web, sin ripgrep embebido ni librerías TUI nativas innecesarias): binario 199,2 MB → 159,0 MB, APK 153 MB → ~127 MB. Reproducible con `scripts/build-opencode-android.sh`; `scripts/fetch-native.sh` lo usa por defecto. Se intentó un cargador zstd, pero W^X/SELinux de Android 17 bloquea ejecutar binarios desde memfd/almacenamiento de la app (`Permission denied`); nos quedamos en la auto-compilación.

## Compilación

Requisitos previos: Android SDK platform 37/build-tools 37 (ruta en `android/local.properties`),
JDK 21 (el `build-logic` de este fork usa `jvmToolchain(21)`; la CI de upstream usa 17).

```sh
# Prebuilt arm64 native payloads are not committed to git (server binary is 191 MB):
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.15 OC_VERSION_CODE=15 ./gradlew :app:assembleRelease -x lint
```

APKs:

- `OpenCode-Local-0.9.11-local.15-arm64.apk` (copia del APK de release; salidas de compilación en
  `android/app/build/outputs/apk/release/app-release.apk`; SHA-256
  `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- depuración: `android/app/build/outputs/apk/debug/app-debug.apk`

Instalar/actualizar **en el mismo lugar** (mismo paquete + clave de firma; conserva todos los datos y sesiones de la app):

```sh
adb install -r OpenCode-Local-0.9.11-local.15-arm64.apk
```

## Verificación hecha en el Realme GT Neo 6 conectado (Android 17)

- Compilación solo local: un arranque nuevo abre una sesión lista en el servidor local; chat/streaming, generación
  de título, las herramientas `bash` y `grep` funcionan en el workspace privado.
- Las actualizaciones siempre se instalaron con `adb install -r` (sin desinstalar, sin borrar datos): la sesión
  existente y los mensajes sobrevivieron de `0.9.11-local` → `.2` → `.3` → `.4`.
- Sincronización con PC probada contra un servidor OpenCode temporal aislado en el PC dentro de la LAN con
  configuraciones/agentes/comandos/skills sintéticos (incluida una skill local del proyecto) y credenciales de API sintéticas:
  - el emparejamiento mediante enlace pegado `…/auth/connect/<code>` se realizó correctamente mientras el Home local seguía activo;
  - la sincronización informó archivos/skills/credenciales; el comando sincronizado apareció en el autocompletado de `/`, la
    skill sincronizada se cargó mediante la herramienta de skills del modelo, las credenciales sincronizadas aparecieron en Ajustes →
    Подключения (OpenAI, OpenCode Go) y el catálogo local de proveedores efectivamente las tomó;
  - el arranque en frío con el PC en línea sincronizó automáticamente un comando recién agregado en el PC en paralelo a la
    conexión local;
  - con el servidor del PC detenido, la app se reabrió, mostró las sesiones locales y respondió a un nuevo
    mensaje (`Offline check: reply OK` → `OK`), mientras la fuente de sincronización mostró el error de sin conexión.
- Los artefactos de prueba/claves falsas se eliminaron del teléfono después.
- Sincronización contra la configuración real del PC (config global ~280 MB / 2600 archivos incluidos los visuals de `m3-expressive`
  y un `~/.opencode/bin/opencode` de 271 MB, 44 proyectos, 6 credenciales almacenadas) mediante la
  dirección de OpenTunnel:
  - la primera versión se colgaba porque intentaba descargar los archivos enormes y consultaba cada ubicación
    de proyecto (arrancando plugins/servidores MCP del PC);
  - tras filtrar directorios binarios/visuales y limitar el descubrimiento de skills a la ubicación por defecto del PC,
    la sincronización se completa en aproximadamente 10–15 s por el túnel con progreso en vivo (`Файлы конфигурации:
    49 из 57`, luego `Навыки…`, `Подключения…`, `Применение настроек…`) y termina con
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- La compilación final (`.7`, no depurable) está instalada junto a la app oficial sin modificar
  (`ai.opencode.mobilecode`, 0.9.15); todos los datos y sesiones de la app se conservaron en cada
  actualización en el mismo lugar.

## Procedencia / licencias

- Código fuente de la app móvil: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  commit `dev` en el momento del clonado (2026‑12‑23).
- `libopencode_server.so`: código fuente de OpenCode 2.6.7 de upstream compilado de forma nativa para Android bionic
  aarch64 por [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic) (MIT), release
  `v2.6.7`, SHA-256 del binario colocado en `jniLibs`:
  `e803f8a0a9ab1359a8cebf047eddb2508425bff4419eabfb4f579dcea8f89dbb`.
- `librg.so` (ripgrep 16.0.0) y `libpcre2-8.so` (pcre2 10.50) de paquetes aarch64 de Termux
  (licencias MIT/BSD).
- OpenCode en sí: <https://github.com/anomalyco/opencode>, MIT.

## Limitaciones conocidas

- Solo se incluyen payloads nativos `arm64-v8a` (el teléfono de prueba y esencialmente todos los teléfonos Android modernos
  son arm64).
- El estado del servidor vive en el almacenamiento privado de la app; desinstalar la app elimina sesiones/claves. El almacenamiento
  compartido del teléfono no se expone como workspace.
- La capacidad de respuesta en segundo plano depende de la notificación del servicio en primer plano; forzar la detención de la app
  termina el servidor hasta el siguiente arranque.
- La sincronización con PC copia archivos de configuración textuales sin procesar; los activos binarios/de medios grandes (visuals de skills, imágenes,
  archivos comprimidos, ejecutables) y los archivos de más de 1 MB se omiten para mantener la sincronización rápida en un teléfono. Los binarios de plugins y
  MCP específicos del PC no se transfieren; la configuración/agentes/comandos locales del proyecto fuera
  de la ubicación por defecto del PC no se copian. Los archivos `secrets/` específicos de la máquina y
  `cli.json`/`service.json` se omiten intencionalmente.
- Las credenciales OAuth que ya existen localmente con el mismo ID no se sobrescriben (las claves de API sí).
- El servidor registra errores inocuos de `watcher backend not supported` porque Android no dispone de
  vigilancia de directorios basada en inotify para apps; todo lo demás funciona.
