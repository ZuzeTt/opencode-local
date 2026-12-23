# OpenCode Local — автономный OpenCode для Android + фоновая синхронизация с ПК

[English](README.md) | **Русский** | [Español](README.es.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [中文](README.zh-CN.md) | [日本語](README.ja.md)

Форк официального Android-приложения [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile), который запускает
полноценный сервер OpenCode **на самом телефоне**, а не использует телефон как удалённый
терминал для компьютера. Если к тому же спарен ПК с OpenCode, приложение оставляет локальный
сервер телефона основным бэкендом и **подтягивает конфиги, API-подключения и навыки с ПК в фоне**,
параллельно с локальным подключением.

- **Пакет:** `ai.opencode.mobilecode.local` (debug-сборка: `ai.opencode.mobilecode.local.debug`)
- **Название:** `OpenCode Local` — устанавливается **рядом** с официальным приложением OpenCode
  (отдельный id пакета, отдельная бирюзовая иконка), не заменяет его и не трогает.
- **Текущая сборка:** `0.9.11-local.16` (versionCode 16 — опубликованный релиз), мин. Android 13 (API 33), arm64-v8a.
- **Исходники на GitHub:** <https://github.com/ZuzeTt/opencode-local>
- **Документация для сопровождающих / агентов:** [`docs/local/README.md`](docs/local/README.md) — архитектура, детали синхронизации с ПК, чек-лист сборки и тестирования, решение проблем, Android-инструменты, changelog.

## Что было изменено

| Файл / область | Изменение |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)`, чтобы сборка работала на локально доступном JDK 21 вместо требования JDK 17. |
| `android/app/build.gradle.kts` | Application id `ai.opencode.mobilecode.local`, `useLegacyPackaging` + `keepDebugSymbols` для предсобранных нативных библиотек, release подписан локальным debug-keystore. |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`, разрешения foreground-сервиса, `LocalServerService` (`specialUse`). |
| `android/app/src/main/jniLibs/arm64-v8a/` | Все CLI/runtime payload'ы самособраны из исходников через `scripts/fetch-native.sh`: `libopencode_server.so` (OpenCode 2.6.7), `libcli_*.so`/`libul_*.so` (GNU userland + сетевые утилиты), `libqjs_cli.so` (QuickJS-NG 0.18 static-PIE), `librg.so` (ripgrep 16.0.0 bionic), `libtcc_cli.so`/`libtcc_wrap.so` (TinyCC 0.9.28). |
| `.../app/local/LocalServerRuntime.kt` | Запускает/переиспользует встроенный сервер на loopback, приватные каталоги HOME/XDG/workspace, случайный per-install пароль Basic-auth, health check `/api/info`. |
| `.../app/local/LocalServerService.kt` | Foreground-сервис (`specialUse`), поддерживающий процесс/сервер приложения живым во время работы в фоне. |
| `.../app/sync/PcSync.kt` | Подтягивает конфигурационные файлы, пользовательские навыки и сохранённые учётные данные провайдеров из HTTP API спаренного сервера ПК в локальный сервер с живыми колбэками прогресса, параллельными загрузками (8 воркеров), отсечением по размеру/типу/каталогам, общим таймаутом, затем перезагружает локальный сервер. |
| `.../app/AppFeaturePcSync.kt` | Состояние UI синхронизации, включая прогресс, фоновые эффекты синхронизации, автосинхронизацию при запуске/возврате в foreground и после спаривания; спаренный ПК сохраняется как вторичный источник, локальный остаётся активным. |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | В `Action.Task` запускает локальный сервер и синхронизации с сохранёнными ПК параллельно; спаривание/добавление сервера через локальный Home перехватывается как спаривание источника синхронизации вместо переключения с телефона; стартовый онбординг с компьютером остаётся скрытым. |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | Лист «Синхронизация с ПК»: список источников, статус/счётчики, «Синхронизировать», «Забыть», «Подключить ПК»; экран локальной загрузки/ошибки. |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | Пункт «Настройки → **Синхронизация с ПК**» ведёт на лист синхронизации. |
| `.../app/local/CliRuntimes.kt` | Поддержка CLI-рантаймов: самособранный static-PIE QuickJS-NG (`libqjs_cli.so` в `jniLibs/arm64-v8a`), доступный как `qjs` в `PATH` через симлинк в `local-opencode/bin`; `android_js_run` / `android_runtimes_status`. |
| `.../app/MainActivity.kt` | Запускает foreground-сервис при старте приложения. |
| `.../app/res/values*/strings.xml`, `colors.xml` | Строки синхронизации/локального сервера на английском + русском, имя приложения `OpenCode Local`, бирюзовый фон лаунчера. |

Всё остальное (UI сессий, транскрипт, SSE-стриминг, модели, подключения, разрешения, файлы,
голос и т. д.) — из официального Android-приложения upstream.

## Как это работает

1. При запуске приложение стартует встроенный сервер:

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   с:

   - `HOME = files/local-opencode/home` (конфиг, авторизация, SQLite-БД, сессии)
   - `XDG_*` внутри этого HOME, `TMPDIR = files/local-opencode/tmp`
   - рабочая директория / проект по умолчанию = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = случайный 32-символьный секрет, хранимый в приватных для приложения SharedPreferences
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (совместимый с Android ripgrep; собственный
     распакованный ripgrep сервера — бинарник glibc, который Android запустить не может)

2. Приложение автоматически подключается к `http://127.0.0.1:4096` как пользователь `opencode` с этим паролем,
   используя обычный HTTP + SSE клиент OpenCode v2. Сервер слушает только loopback.

3. Модели/провайдеры:
   - Бесплатные модели OpenCode (по умолчанию **Big Pickle**) работают сразу, без аккаунта.
   - **Ключ OpenCode Go API:** Настройки → Подключения → Добавить провайдера → OpenCode Go.
   - **Вход в аккаунт OpenCode (device OAuth) / API-ключ:** Настройки → Подключения →
     Добавить провайдера → OpenCode → `OpenCode account` или `API key (service account)`.
   - Ввод `/connect` в поле ввода напрямую открывает Подключения.
   - Ключи и сессии хранятся только в приватной директории данных приложения на телефоне.

4. Инструменты работают внутри приватного workspace приложения (`files/local-opencode/workspace`);
   для grep/glob используется встроенный Android `rg`.

## Фоновая синхронизация с ПК

Откройте **Настройки → Синхронизация с ПК** и нажмите **Подключить ПК**. Спаривайте точно как в официальном
приложении: на ПК запустите `opencode pair --remote` (любая сеть) или `opencode pair` (та же Wi‑Fi), затем отсканируйте
QR-код или вставьте ссылку (ручной ввод адреса/пароля сервера тоже работает).

- Локальный Home телефона и локальный сервер остаются активными; ПК сохраняется как вторичный источник
  синхронизации, а не как замена сервера телефона.
- Синхронизация выполняется фоновой IO-корутиной **параллельно с запуском/подключением локального сервера**,
  при запуске приложения, при возврате в приложение, сразу после спаривания и по **Синхронизировать**.
- Во время работы в листе синхронизации показывается живой прогресс: `Проверка связи с ПК…`,
  `Файлы конфигурации: N из M`, `Навыки: N из M`, `Подключения: N из M`, `Применение настроек…`.
- Что подтягивается со спаренного ПК (через аутентифицированный HTTP API спаренного сервера):
  - деревья глобального конфигурационного каталога ПК, о которых сообщает `/api/config` (например
    `~/.config/opencode`): `opencode.json(c)`, `AGENTS.md`, `agents/`, `commands/`, `skills/`,
    `plugins/` и т. д. Листинги каталогов выполняются конкурентно, затем файлы скачиваются параллельно
    (до 8 одновременно). Верхнеуровневые `secrets/`, `cli.json`, `service.json`, `logs/`, `cache/`, файлы БД
    пропускаются, как и двоичные директории ассетов/сборок/зависимостей (`visuals/`, `screenshots/`,
    `images/`, `media/`, `bin/`, `node_modules/`, `.git/`, `dist/`, `build/`, `target/`, …),
    двоичные/медиа/архивные расширения и любой файл больше 1 МБ. Файлы проверяются по
    Content-Length / стримятся с жёстким лимитом, чтобы огромный бинарник (например `~/.opencode/bin/opencode`,
    271 МБ) никогда не скачивался через туннель;
  - созданные пользователем навыки из глобального конфигурационного каталога ПК плюс любые дополнительные
    навыки, о которых сообщает стандартная локация `/api/skill` ПК (глобальная + проект, который эта локация
    уже загрузила), копируются в глобальный каталог навыков телефона. Другие локации проектов **не** опрашиваются:
    их загрузка на ПК поднимает их плагины/MCP-серверы и может занять минуты на ПК с множеством
    проектов;
  - все сохранённые учётные данные провайдеров из `/api/credential` (API-ключи и OAuth-входы, включая
    их секретные значения, которые возвращает аутентифицированный OpenCode v2 API). Отсутствующие локально
    API-ключи создаются; изменённые API-ключи обновляются; существующие локальные OAuth-учётные данные
    остаются как есть; ссылки на источники учётных данных `external` пропускаются и считаются;
  - затем вызывается `POST /api/location/reload` на локальном сервере, чтобы применились конфиги/навыки/провайдеры.
- Лист показывает статус и счётчики по каждому ПК (`файлов / навыков / подключений`), время последней синхронизации,
  ошибки, когда ПК недоступен, **Синхронизировать** (ручной повтор) и **Забыть** (забывает
  источник ПК; уже скопированные данные остаются на телефоне).
- Общий таймаут 120 с останавливает зависшую синхронизацию с понятной ошибкой вместо бесконечного вращения.
- Логируются только счётчики; секретные значения никогда не попадают в логи. Синхронизация однонаправленная ПК → телефон.
- Если ПК выключен/недоступен, локальный сервер и чат продолжают работать; источник просто показывает
  ошибку синхронизации.

## Android-инструменты для агента (`.9`)

В приложение встроен локальный MCP-мост (`AndroidMcpServer` + `AndroidTools`), который добавляет модели инструменты `android_*`:

- без специальных разрешений: `android_device_info`, `android_clipboard_get/set`, `android_apps_list`, `android_open_url`, `android_launch_app`, `android_share_text`, `android_open_settings`, `android_media_control`, `android_vibrate`, `android_tts_speak/stop`, `android_permissions_status`;
- с runtime-разрешениями: `android_notify`, `android_torch`, `android_contacts_search`, `android_sms_list/send`, `android_calendar_events`, `android_location`;
- через системные сервисы: `android_notifications_list` (доступ к уведомлениям) и `android_ui_dump/tap/swipe/type` (Специальные возможности → OpenCode Local).

Мост слушает только `127.0.0.1` с токеном и передаётся локальному серверу через `OPENCODE_CONFIG_CONTENT`, поэтому синхронизация конфигов с ПК его не удаляет. KDE Connect не поддерживается. Подробности: [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md).

## Скриптовые рантаймы для агента (`.10`, JNI + CLI, без Termux)

- **Python 3.14 через JNI** (Chaquopy, CPython в процессе приложения): `android_python_run` выполняет код с таймаутом и возвращает JSON с stdout/stderr/ошибкой; `android_python_info` показывает сведения о рантайме. Рабочая директория — workspace агента, глобальные переменные не сохраняются между вызовами.
- **QuickJS-NG 0.18 через CLI** (самособранный единый static-PIE `libqjs_cli.so` в `jniLibs`, симлинк `qjs` в `PATH`): `android_js_run` выполняет JavaScript, а shell агента может напрямую вызывать `qjs script.js` или `qjs -e 'print(1+1)'`. `android_runtimes_status` показывает оба рантайма.
- Гибридный подход: рантаймы с нативными расширениями — через JNI/Chaquopy, лёгкие автономные интерпретаторы — как CLI-бинарники в `nativeLibraryDir` и `PATH`. Termux-приложение не требуется.

- **Упаковка Python и C-компилятор (`.11`)**: встроены `pip` 26.3.1, `setuptools` 84.2.1 и шим `ensurepip`; `android_python_pip` запускает pip (`install …` ставит в `<workspace>/.pydeps`, откуда `python_run` импортирует автоматически; pure-Python колёса работают). TinyCC 0.9.28 (`tcc`) доступен в `PATH`, а `android_c_run` компилирует и запускает C в памяти через `tcc -run`; `tcc -c`/`tcc -o` создают файлы, но Android W^X запрещает запуск только что слинкованных бинарников из памяти приложения — для запуска используйте `tcc -run` / `android_c_run`.

- **GNU CLI userland (`.12`)**: `bash` 5.3, GNU coreutils 9.12, sed, gawk, findutils, tar, xz, zstd, diffutils, jq, git 2.98 (с https-хелпером), curl, wget, grep, gzip, bzip2 доступны в `PATH`. (Изначально добавлены из bionic-пакетов Termux; начиная с `.16` каждый инструмент самособран из исходников.) Runtime pip теперь по умолчанию добавляет `--only-binary=:all:`, что убирает падение build-isolation на Android; готовые колёса ставятся — проверено `pip install numpy` (2.6.0rc1 android_arm64_v8a) и импорт.

- **Исправления рантаймов (`.13`)**: работают локальные git-remote (push/clone/fetch) и компрессоры tar — исторический путь Termux `/bin/sh` был пропатчен на `/system/bin/sh`, добавлены symlinks git-upload-pack/receive-pack (в самособранных бинарниках `.16` `/system/bin/sh` зашит напрямую); `python_run` получает полное окружение инструментов (PATH с GNU userland, LD_LIBRARY_PATH, tcc/git/SSL-переменные); dnspython автоматически настраивается на DNS Android; freezegun работает (хук таймаута использует непропатченный clock и трассирует только пользовательский код). PyJWT HS256 работает; для RS256 всё ещё нужен `cryptography` (Android-колеса под cp314 пока нет).

- **Вложенные изображения как файлы (`.14`)**: локальный сервер запускается с `OPENCODE_FLAGS=media_blob`, поэтому прикреплённые фото/медиа сохраняются в дедуплицированном blob-хранилище (`~/.local/share/opencode/blobs/<hash>`), а в контексте модели указывается сохранённый read-only путь («The attached file … is also saved at …») — агент может открыть изображение файловыми инструментами. Проверено на красном тестовом изображении: модель увидела цвет и назвала точный путь к blob-файлу.

- **Самосборка OpenCode и облегчение APK (`.15`)**: `libopencode_server.so` теперь собирается нами из исходников OpenCode 2.6.7 + bionic-патчей (headless, без архива Rune Web, без встроенного ripgrep и лишних TUI-нативных библиотек): бинарник 199,2 МБ → 159,0 МБ, APK 153 МБ → ~127 МБ. Воспроизведение: `scripts/build-opencode-android.sh`; `scripts/fetch-native.sh` использует его по умолчанию. Попытка zstd-загрузчика не удалась: Android 17 W^X/SELinux запрещает исполнение бинарников из memfd/памяти приложения (`Permission denied`), поэтому остановились на самосборке.

- **Все остальные встроенные бинарники самособраны (`.16`, релиз)**: `scripts/build-selfbuilt-userland.sh` собирает все встроенные CLI-утилиты/библиотеки из исходников, и `scripts/fetch-native.sh` вызывает его вместо скачивания Termux deb-пакетов. Static musl PIE через Zig 0.17.1: bash 5.3, coreutils 9.12 multicall (101 applet), sed 4.10, gawk 5.4.2, findutils 4.11, xargs, tar 1.35, xz 5.8.5 + xzdec, zstd 1.6.0, diffutils 3.12 (diff/diff3/sdiff/cmp), grep 3.12 (без PCRE2), gzip 1.15, bzip2 1.0.8, jq 1.8.2 + oniguruma 6.9.10 и единый static-PIE QuickJS-NG 0.18 `qjs`. Все статические musl PIE утилиты (кроме QuickJS) собраны с `-flto`; QuickJS оставлен без LTO (с LTO он больше примерно на 26 КБ). LTO дал экономию ~443 КБ по статическому набору. NDK r28c bionic: zlib 1.3.1, OpenSSL 4.1.1, libcurl 8.24.0, curl, wget 1.25.0, git 2.98.0 (+ `git-remote-http`, `git-sh-i18n--envsubst`), TinyCC 0.9.28 (`libtcc_cli.so` + wrapper; `libtcc1.a` тоже самособран), ripgrep 16.0.0 (Rust, без PCRE2). Устаревшие `libpcre2-8.so`, `libqjs.so` и `libtcc.so` удалены; на телефоне проверены TCC `-run`, линковка файлов и shared-объектов, статические утилиты, `qjs`, curl/wget по HTTPS и локальный git push/clone. В `.16` также исправлен баг musl `reallocarray(0)` для regexp в GNU grep/sed. Итоговый APK `128,688,189` байт (`.15`: `132,922,008`).

## Сборка

Требования: Android SDK platform 37/build-tools 37 (путь в `android/local.properties`),
JDK 21 (`build-logic` этого форка использует `jvmToolchain(21)`; в upstream CI используется 17).
Для пересборки самособранных нативных payload'ов: Zig 0.17.x, Android NDK r28c, Rust stable с
целью `aarch64-linux-android`, clang, cmake, make, perl, patch и curl (см.
`scripts/build-selfbuilt-userland.sh`). Chaquopy/CPython и нативные библиотеки AndroidX/WebRTC
по-прежнему берутся из Maven-зависимостей; все CLI/runtime payload'ы собираются из исходников.

```sh
# Нативные payload'ы не коммитятся в git; fetch-native.sh собирает их все из исходников:
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APK:

- `OpenCode-Local-0.9.11-local.16-arm64.apk` (128,688,189 bytes; SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; результат сборки в
  `android/app/build/outputs/apk/release/app-release.apk`; предыдущий опубликованный релиз —
  `v0.9.11-local.15` с SHA-256 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- debug: `android/app/build/outputs/apk/debug/app-debug.apk`

Установка/обновление **поверх** (тот же пакет + ключ подписи; сохраняются все данные приложения и сессии):

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## Проверка, выполненная на подключённом Realme GT Neo 6 (Android 17)

- Сборка только с локальным сервером: свежий запуск открывает готовую сессию на локальном сервере; чат/стриминг,
  генерация заголовков, инструменты `bash` и `grep` работают в приватном workspace.
- Обновления всегда устанавливались через `adb install -r` (без удаления и без очистки данных): существующая
  сессия и сообщения сохранились от `0.9.11-local` → `.2` → `.3` → `.4`.
- Синхронизация с ПК проверена на изолированном временном сервере OpenCode на ПК в локальной сети с синтетическими
  конфигами/агентами/командами/навыками (включая проектный навык) и синтетическими API-учётными данными:
  - спаривание через вставленную ссылку `…/auth/connect/<code>` прошло, пока локальный Home оставался активным;
  - синхронизация сообщила файлы/навыки/учётные данные; синхронизированная команда появилась в автодополнении `/`, синхронизированный
    навык загрузился через инструмент навыков модели, синхронизированные учётные данные появились в Настройки →
    Подключения (OpenAI, OpenCode Go) и были реально подхвачены каталогом провайдеров локального сервера;
  - холодный старт при онлайн-ПК автоматически синхронизировал новую добавленную на ПК команду параллельно с локальным
    подключением;
  - с остановленным сервером ПК приложение открылось заново, показало локальные сессии и ответило на новое
    сообщение (`Offline check: reply OK` → `OK`), при этом источник синхронизации показал ошибку оффлайна.
- Тестовые артефакты/поддельные ключи после этого были удалены с телефона.
- Синхронизация с реальной конфигурацией ПК (глобальный конфиг ~280 МБ / 2600 файлов, включая `m3-expressive`
  visuals и 271 МБ `~/.opencode/bin/opencode`, 44 проекта, 6 сохранённых учётных данных) через
  адрес OpenTunnel:
  - первая версия зависла, потому что пыталась скачать огромные файлы и опрашивала каждую локацию проекта
    (запуская плагины/MCP-серверы ПК);
  - после отсечения двоичных/визуальных директорий и ограничения поиска навыков стандартной локацией ПК
    синхронизация завершается примерно за 10–15 с через туннель с живым прогрессом (`Файлы конфигурации:
    49 из 57`, затем `Навыки…`, `Подключения…`, `Применение настроек…`) и заканчивается
    `Синхронизировано: файлов 57, навыков 10, подключений 6`.
- Все остальные бинарники самособраны (`.16`): установлено поверх с сохранением данных (существующая
  сессия уцелела). `android_c_run` вывел `C=42`; shell `tcc` скомпилировал слинкованный исполняемый
  файл и shared-объект (а также работал `tcc -run`); `qjs -e 'print(42)'` → 42; выведены версии
  bash/sed/awk/tar/xz/zstd/diff/grep/jq; round-trip'ы gzip/bzip2/xz/zstd и diff работали; curl HTTPS →
  HTTP 200, wget скачал example.com; локальные git init/commit/push/clone/log работали, а `git ls-remote`
  по HTTPS вернул GitHub HEAD. APK 128,688,189 bytes, SHA-256 выше; опубликован.
  `grep -E` и `sed s///` проверены на телефоне (включая бинарники из APK).
- Финальная сборка (`.16`, non-debuggable) установлена рядом с нетронутым официальным приложением
  (`ai.opencode.mobilecode`, 0.9.15); все данные приложения и сессии сохранялись при каждом
  обновлении поверх.

## Происхождение / лицензии

- Исходники мобильного приложения: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile), MIT,
  коммит `dev` на момент клонирования (2026‑12‑23).
- `libopencode_server.so`: исходники upstream OpenCode 2.6.7 + Android-патчи [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
  v2.6.7, самособран headless через `scripts/build-opencode-android.sh`
  (MIT; bionic bun-termux runtime).
- Самособранные CLI/runtime payload'ы (все через `scripts/build-selfbuilt-userland.sh`): bash (GPL-3.0),
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget (GPL), xz (0BSD/LGPL), zstd
  (BSD/GPL), bzip2 (BSD-like), jq (MIT) с oniguruma (BSD), QuickJS-NG (MIT), ripgrep (MIT/
  Unlicense, Rust bionic, без PCRE2), OpenSSL 4.1.1 (Apache-2.0), zlib (zlib), pcre2 (BSD, статически
  слинкован в wget), libcurl/curl (curl), TinyCC 0.9.28 (LGPL-2.1), git 2.98.0 (GPL-2.0).
  Sysroot с C-заголовками и Android CRT-объектами для TCC берётся из пакета Termux `ndk-sysroot`
  (заголовки Android NDK), тогда как `tcc`, `libtcc1.a` и wrapper самособраны.
- Chaquopy/CPython 3.14, AndroidX и WebRTC/Jingle (`libpython3.14.so`, `libjingle_peerconnection_so.so`
  и т. д.) остаются сторонними Maven-артефактами из Gradle-зависимостей и здесь не пересобираются.
- Сам OpenCode: <https://github.com/anomalyco/opencode>, MIT.

## Известные ограничения

- Встроены только нативные payload'ы `arm64-v8a` (тестовый телефон и практически все современные Android
  телефоны — arm64).
- Состояние сервера хранится в приватном хранилище приложения; удаление приложения удаляет сессии/ключи. Общее
  хранилище телефона не открывается как workspace.
- Фоновая отзывчивость держится на уведомлении foreground-сервиса; принудительная остановка приложения
  завершает сервер до следующего запуска.
- Синхронизация с ПК копирует исходные текстовые конфигурационные файлы; крупные двоичные/медиа-ассеты (навыковые `visuals/`, изображения,
  архивы, исполняемые файлы) и файлы больше 1 МБ пропускаются, чтобы синхронизация на телефоне была быстрой. Плагины и
  MCP-бинарники, специфичные для ПК, не передаются; проектные конфиги/агенты/команды вне
  стандартной локации ПК не копируются. Машино-специфичные файлы `secrets/` и
  `cli.json`/`service.json` намеренно пропускаются.
- OAuth-учётные данные, уже присутствующие локально под тем же ID, не перезаписываются (API-ключи — перезаписываются).
- Сервер пишет безвредные ошибки `watcher backend not supported`, потому что в Android нет
  слежения за каталогами приложений на основе inotify; всё остальное работает.
