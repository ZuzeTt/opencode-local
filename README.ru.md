# OpenCode Local

[English](README.md) | **Русский**

OpenCode Local — автономный Android-форк официального приложения
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). Полноценный сервер OpenCode работает
**на самом телефоне**, и телефон остаётся основным рабочим окружением, а не удалённым терминалом
для ПК. Необязательный спаренный ПК только пополняет его: конфиги, навыки и учётные данные
провайдеров синхронизируются на телефон в фоне. В приложении также есть встроенный Android
MCP-мост (34 инструмента телефона), гибридные среды выполнения скриптов и самособранный нативный
payload.

## Текущий релиз: `0.9.15-local.9`

| | |
| --- | --- |
| Версия | `0.9.15-local.9` (versionCode 34) |
| APK | `OpenCode-Local-0.9.15-local.9-arm64.apk` — **114 580 895 байт** |
| SHA-256 | `7804d16662bf9328f7fb2f76f29204cf123fc47242ad93f377aeafcf75136a21` |
| Платформа | Android 13+ (API 33), `arm64-v8a` |
| Пакет | `ai.opencode.mobilecode.local` — ставится рядом с официальным `ai.opencode.mobilecode` |
| Релиз | <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.9> |
| Документация | [`docs/local/README.md`](docs/local/README.md) |

## Возможности

- **Оптимизация энергопотребления: низкий idle CPU и остановка сервера в фоне (`.9`)** — сервер
  теперь запускается с таймером Bun GC раз в 60 с (вместо раза в секунду / 30 с), синхронным JSC
  JIT (`BUN_JSC_useConcurrentJIT=0`) и отключёнными проверками каталога моделей / автообновления;
  это примерно вдвое снижает idle CPU сервера при сохранении периодической очистки памяти. Когда
  приложение уходит в фон и ~30 с нет активных сессий, pip-задач, установки тулчейнов или
  синхронизации с ПК, локальный сервер и foreground-сервис останавливаются автоматически; при
  открытии приложения сервер поднимается на том же порту. На телефоне это освобождает ~150–300 МБ
  PSS и оставшийся CPU сервера в фоне (только приложение ~59 МБ PSS, 0.07% CPU); idle CPU на
  переднем плане снижается с ~1.8–2.6% до ~0.9–1.1% (плюс короткий burst GC раз в 60 с), app PSS
  ~63–75 МБ, server PSS ~284 МБ после GC (подробности в CHANGELOG).
- **C++ расширения pip и фоновые задачи pip (`.8`)** — в APK теперь входит `libc++_shared.so`
  (тот же stripped-рантайм NDK r28c, что в паке Clang), поэтому C++-расширения из sdist (например
  `ujson`) импортируются и во встроенном (`python_run`), а не только в CLI `python3` (раньше —
  `dlopen failed: library "libc++_shared.so" not found`). Для долгих сборок `python_pip` через
  ~30 с возвращает job-хэндл (`{"running":true,"job":"1"}`), а новый инструмент
  `python_pip_status(job=...)` опрашивает его до финального JSON; pip продолжает установку в фоне,
  общий таймаут по умолчанию 600 с / максимум 3600 с. Проверено на телефоне: sdist `ujson` 6.1.0
  собран и импортирован в `python_run` (`ujson.dumps` работает); 44-секундная сборка вернула job
  на 30-й секунде и завершилась через status-polling.
- **Сборка из исходников в pip на телефоне (`.7`)** — `python_pip` теперь собирает sdist с
  PEP 517 build isolation вместо принудительного `--only-binary=:all:`. Встроенный Python запускает
  hook-подпроцессы через standalone CLI Python (`local-opencode/bin/python3`); `PythonCliRuntime`
  распаковывает заголовки CPython 3.14.8 (`scripts/build-python-headers.sh` →
  `assets/toolchains/python-include.zip`), создаёт `.py`-симлинки на `__pip-runner__.py` /
  `_in_process.py` для sourceless pip Chaquopy и ставит `oc_android_site.py` + `.pth`, исправляя
  build-host пути sysconfig; `ToolEnvironment` экспортирует Android clang/ar/ranlib/CFLAGS/LDSHARED
  (`-O3 -DNDEBUG`). Проверено на телефоне: sdist `markupsafe` → нативный
  `cp314-android_24_arm64_v8a` wheel и импорт скомпилированного `_speedups`.
- **Идентичность загрузчика, `ld`, шаблоны CMake и DNS Go (`.6`)** — `libtool_loader.so` теперь
  перехватывает `readlink`/`readlinkat` для `/proc/self/exe`, передаёт путь multicall-обёртки в
  `argv[0]` и экспортирует `OC_PROGRAM_NAME`/`OC_PROGRAM_PATH`, поэтому `$^X` Perl — это обёртка
  (а не `libtool_loader.so`) и Makefile OpenSSL работают. Паки: Clang `23.1.8-6` добавляет `ld` /
  `aarch64-linux-android-ld` через GNU-драйвер LLD (`-print-prog-name=ld` возвращает абсолютный
  путь); build-tools `1.4` содержит CMake `Templates/` для CPack; go-tools `1.3` патчит чистый
  Go-resolver на `OPENCODE_DNS_SERVERS`/`OPENCODE_DNS_SEARCH` (плюс `OPENCODE_DNS_SEARCH` в
  `ToolEnvironment`) и учит `os.Executable()` учитывать `OC_PROGRAM_PATH`.
- **LD_PRELOAD exec/path-шим для всех дочерних процессов (`.5`)** — новый
  `liboc_exec_shim.so` подставляется через `LD_PRELOAD` во все процессы, запущенные приложением
  (mksh, Python, Perl, динамические CLI): эмулирует `execve/execvp/execvpe/execl*/posix_spawn*/`
  `fexecve` для app-private целей (ELF→`oc-run`, `#!`/текст→интерпретатор) и маппит
  `/tmp`→`$TMPDIR`, `/bin`→`/system/bin`, `/usr/bin`→`$OPENCODE_BIN`. Статические coreutils
  (включая `env`) получили exec-fallback и совместимость execute-bit/access; теперь работают
  `/system/bin/sh -c './sc.sh'`, `make SHELL=/bin/sh`, `env ./tls5`,
  `python3 subprocess.run(['./tls5'])`, `perl system('./sc.sh')`.
- **Запуск скриптов при W^X и `/tmp` для статического userland (`.4`)** — встроенный Bash теперь
  при `EACCES` от `execve` запускает `#!`-скрипты через интерпретатор (`/bin/sh`→bash,
  `/usr/bin/env`→команда из PATH), ELF-бинарники из workspace — через `oc-run`, текстовые скрипты —
  через Bash; сам `oc-run` тоже понимает `#!`-скрипты. Рецепты `make` принудительно используют
  пропатченный встроенный Bash (`SHELL=...` добавляет `libcli_loader.so`), а статические Bash и
  coreutils собраны с path-shim (`/tmp`→`$TMPDIR`, `/bin`→`/system/bin`,
  `/usr/bin`→`local-opencode/bin`), поэтому `touch /tmp/...`, редиректы и `mktemp /tmp/...`
  работают под UID приложения. Экспортируется `OPENCODE_BIN`. Для установленных паков с новой
  версией в манифесте кнопка теперь показывает **«Обновить»** (например Clang `23.1.8-2` →
  `23.1.8-3`).
- **TLS/path-shim загрузчика и compat-слой clang (`.3`)** — `oc-run` теперь запускает
  динамические PIE-программы через `/system/bin/linker64` в дочернем процессе с memfd-копией,
  поэтому ненулевые `__thread`-переменные (`.tdata`) инициализируются корректно; static/ET_EXEC
  и Go работают как раньше. `libtool_loader.so` маппит `/tmp` → `$TMPDIR`, `/bin` →
  `/system/bin`, `/usr/bin` → `local-opencode/bin` для динамических инструментов паков и задаёт
  `TMPDIR`/`HOME`/`LANG`/`LC_ALL` по умолчанию. Пак Clang **23.1.8-3** (65 153 181 байт,
  SHA-256 `bbb577a2e28239cc48a499825d5e9f063dff2efc7ec40aec9f46d6a5a000fefa`) по умолчанию целит в `aarch64-linux-android37`, несёт bionic/glibc
  compat (`pthread_cancel*`-заглушки с `ENOSYS`, `program_invocation_*`, `gnu_get_libc_version`,
  линк-скрипты `-lrt/-lpthread/-lutil/-lcrypt/-lnsl/-lsocket/-lresolv`), транслирует `-static`
  в динамику с предупреждением, а `gcc`/`g++` идут через обёртку; пак GCC **1.1** (`488eb3f8f73c10274a8628bddf918500f67da5fec29d29bedde8959515d116c6`)
  следует за ней.
- **Фоновая установка тулчейнов, глубокие зависимости и пак GCC (`.2`)** — раздел
  «Компиляторы» теперь скачивает выбранный пак и все транзитивные зависимости параллельно
  (каждый распаковывается в свой staging-каталог и фиксируется после успешной установки
  зависимостей), продолжает загрузку в фоне с уведомлениями о прогрессе/завершении по каждому
  паку, а удаление зависимости каскадно удаляет все зависящие от неё установленные паки.
  Добавлен компактный пак `gcc` (`gcc`, `g++`, `gcc-ar`, `gcc-ranlib`) — GCC-совместимый режим
  драйвера Clang; автоматически ставит `clang`.
- **Обновления приложения внутри приложения (`0.9.15-local.1`)** — раздел
  «Настройки → Обновления» проверяет GitHub-релизы форка, скачивает новый APK с прогрессом,
  проверяет SHA-256/пакет/подпись и передаёт его системному установщику Android с сохранением
  данных. Показывает бейдж доступного обновления, уведомления о новой версии и прогресс загрузки,
  а при нехватке разрешений — ссылки на их выдачу в настройках Android.
- **Сервер OpenCode 2.6.7 на устройстве** — самособранный `libopencode_server.so` на `127.0.0.1`,
  с приватным HOME, каталогами XDG и рабочим пространством, случайным паролем Basic-auth на
  установку и foreground-сервисом, который держит сервер живым в фоне.
- **Фоновая синхронизация ПК → телефон** — необязательное спаривание подтягивает через API ПК файлы
  конфигурации, навыки и учётные данные провайдеров. Поток односторонний; бинарники, медиа и файлы
  больше 1 МБ пропускаются, а локальный Home всегда остаётся основным. Если ПК выключен, телефон
  продолжает работать.
- **Android MCP-инструменты** — встроенный мост `android` предоставляет 34 инструмента `android_*`:
  сведения об устройстве, буфер обмена, уведомления, медиа, приложения, настройки, контакты, SMS,
  календарь, геолокацию и управление UI через специальные возможности. Для инструментов с побочными
  эффектами есть **встроенное подтверждение**; с `.18` его требуют только `sms_send`, `ui_tap`,
  `ui_swipe` и `ui_type` — кнопки **«Разрешить один раз» / «Разрешить на эту сессию» / «Запретить»**.
- **Гибридные среды выполнения** — Python 3.14 через Chaquopy/JNI (с pip), QuickJS-NG 0.18 и
  TinyCC 0.9.28 для кода на C — доступны из инструментов и из оболочки.
- **Самособранный userland** — bash, GNU coreutils, sed, gawk, findutils, tar, xz, zstd, diffutils,
  jq, grep, gzip, bzip2, git, curl, wget, ripgrep, OpenSSL/libcurl; статические утилиты собраны с
  LTO.
- **Собственный in-memory zstd-загрузчик (`.17`)** — сервер распаковывается через `memfd_create` +
  `android_dlopen_ext`, статические CLI-утилиты — через внутрипроцессный ELF-загрузчик, с zstd
  `-22 --ultra`. APK уменьшился со 128,7 МБ (`.16`) до 113,3 МБ (`.17`): −15,4 МБ (−11,95%).
- **Отдельный ключ подписи релизов** — с v3-цепочкой ротации от прежнего debug-ключа, поэтому
  установки `.16` обновляются поверх без потери данных.
- **Переработанное подтверждение (`.18`)** — опасными остались только отправка SMS и нажатия,
  свайпы и ввод текста; три кнопки (разрешить один раз / на сессию / запретить), разрешение на
  сессию хранится в памяти, добавлен тумблер «Настройки → Инструменты телефона» (включён по
  умолчанию) и помощник выдачи разрешения на полноэкранные уведомления на Android 14+. Подтверждение
  показывается через high-priority уведомление с `setFullScreenIntent`, поддерживает
  `singleTop`/`onNewIntent` и очередь запросов, поэтому диалог появляется даже у свёрнутого
  приложения.
- **Репозиторий только для Android (`.18`)** — удалены upstream-каталог `ios/`, iOS-workflow релиза
  и варианты iOS в шаблонах issue; форк и его нативные payload'ы только для Android.
- **Паки media-tools, doc-tools и shell-tools (`.25`)** — загружаемые **`media-tools` 1.1**
  (FFmpeg 9.1/ffprobe, Tesseract 5.5.6 с eng/rus/osd, ImageMagick 7.1.2-38 + DejaVuSans),
  **`doc-tools` 1.1** (qpdf 12.4.4, poppler-utils 26.12.0, pandoc 3.15 static) и
  **`shell-tools` 1.1** (ShellCheck 0.12.0 static, пропатчен под Android seccomp).
  `tool_loader.so` теперь отображает static ET_EXEC по фиксированным адресам и обнуляет
  регистры перед входом (чтобы работал static glibc `rtld_fini`/atexit), поэтому `pandoc`
  и `shellcheck` запускаются через `type=static`.
- **Пак go-tools (`.24`)** — загружаемый пак `go-tools` 1.2: тулчейн **Go 1.27.5** для
  Android arm64 (`go`, `gofmt`), **gh 2.108.0**, **shfmt 3.15.0**, **delve 1.28.0**
  (`dlv`/`delve`). Загрузчик теперь умеет запускать Go-PIE (`rt0` со стеком внутри pthread-
  стека), поэтому Go- и cgo-бинарники работают из app-хранилища; обёртка `go` направляет
  инструменты `pkg/tool` и `go run`/`go test` через `oc-run`, а `go vet` использует
  `OC_GO_EXEC_WRAPPER`.
- **Пак build-tools (`.23`)** — новый загружаемый пак `build-tools` 1.3: **CMake 4.5.2**,
  **Ninja 1.13.2**, **Meson 1.13.0** (обёртка со встроенным Android cross-файлом), **m4 1.4.21**,
  **Perl 5.44.0**, **Autoconf 2.73**, **Automake 1.20**, **Libtool 2.6.2** (нативные инструменты
  собраны с `-O3`/ThinLTO, Perl — через perl-cross). `libtool_loader.so` теперь запускает
  скрипты пака через `bash`/`python3`/`perl` (`type=script` + `interpreter=`), а
  `ToolchainManager` подставляет `@PACK@`/`@ROOT@`/`@BIN@` в текстовые файлы при распаковке.
  Исправления CMake: Android-бэкенд libuv, обход отсутствующего `qsort_r`, переопределения
  `OC_CMAKE_ROOT`/`OC_CMAKE_COMMAND` и отключение PIE `thread_local` (иначе TLS ломал bionic
  под in-process загрузчиком).
- **Загрузка тулчейнов через MCP (`.22`)** — новые MCP-инструменты `android_toolchains_list`,
  `android_toolchains_install`, `android_toolchains_remove` позволяют локальному агенту самому
  находить, скачивать/устанавливать в фоне (с автозависимостями) и удалять паки. Первый
  поэтапный пак `rust-tools` 1.100.1-3 добавляет `rustfmt`/`cargo-fmt`,
  `cargo-clippy`/`clippy-driver`, `rustdoc`, `rust-analyzer` и
  `rust-analyzer-proc-macro-srv` (собраны с `-O3`/ThinLTO из того же дерева Rust); кэширование
  HTTP манифеста/загрузок отключено, чтобы новые паки были видны сразу.
- **Исправления `.21`** — команды `pip`/`pip3`/`pip3.14` теперь доступны в `PATH` сразу, а
  консольные скрипты вроде `pytest` автоматически публикуются и из `PYTHONHOME/bin`, и из
  `workspace/.pydeps/bin` (поэтому работают и после установки через `python_pip`/`--target`).
  Извлечение runtime TinyCC теперь использует маркер `.ready-v3`, поэтому исправленные заголовки
  переизвлекаются и на существующих установках после обновления.
- **Доработка тулчейнов и среды выполнения (`.20`)** — ThinLTO-пересборка обоих загружаемых
  пакетов компиляторов (Clang/LLVM/LLD 23.1.8 с `LLVM_ENABLE_LTO=Thin`, Rust 1.100.1 с
  `lto = "thin"`), автоматическая установка зависимостей тулчейнов (Rust сам ставит/обновляет
  Clang) и компактный экран «Компиляторы» в одной карточке. Добавлены отдельный CLI
  `python`/`python3` (полноценный отдельный процесс CPython, extension-модули через memfd,
  консольные скрипты `pip`/`pytest`), сохранение состояния `python_run` и таймаут 600 с,
  GNU make и pkg-config в userland, `rg` в `PATH`, исправления заголовков TCC, очистка устаревших
  симлинков `bin`/`ul-libs` и автоматическая очистка кэша скачанных пакетов.
- **Загружаемые самособранные тулчейны (`.19`)** — «Настройки → Инструменты телефона →
  Компиляторы» скачивают необязательные самособранные пакеты clang/LLD 23.1.8 и Rust 1.100.1
  (rustc + cargo + std) из отдельного репозитория
  [`ZuzeTt/opencode-local-toolchains`](https://github.com/ZuzeTt/opencode-local-toolchains),
  проверяют SHA-256 и загружают их внутрипроцессно из приватного хранилища приложения через
  крошечную заглушку `libtool_loader.so` (вариант A, без `execve` скачанного кода). Стек внутри
  APK не меняется; можно собирать C/C++/Rust, пользоваться cargo (включая build-скрипты и
  proc-macro) и запускать собранные бинарники через `oc-run ./binary`.

## Установка и обновление

Скачайте `OpenCode-Local-0.9.15-local.9-arm64.apk` со
[страницы релиза](https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.15-local.9) и
установите поверх текущей версии (или обновитесь в «Настройки → Обновления» внутри приложения):

```sh
adb install -r OpenCode-Local-0.9.15-local.8-arm64.apk
```

Встроенный апдейтер появляется начиная с `0.9.15-local.1`: если у вас `0.9.15-local.1` или
новее, установите `.9` из «Настройки → Обновления». Если всё ещё `0.9.11-local.25` (без
апдейтера), установите `.1`+ один раз вручную, а следующие релизы можно ставить из
«Настройки → Обновления».

Нужен Android 13+ на arm64-устройстве. **Не удаляйте приложение, если хотите сохранить сессии и
ключи:** удаление очищает приватное хранилище. Обновление поверх данные сохраняет.

При первом запуске локальный сервер стартует под уведомлением foreground-сервиса, а приложение
подключается к нему автоматически; бесплатные модели работают без аккаунта, провайдеры
настраиваются в «Настройках → Подключения». Синхронизация с ПК необязательна: «Настройки →
Синхронизация с ПК → Подключить ПК».

## Сборка из исходников

Что нужно: JDK 21, Android SDK platform 37.1 и build-tools 37.0.0, NDK r28c, Zig 0.17.1, стабильный
Rust с целью `aarch64-linux-android`, host Python 3.14, а также clang, cmake, make, perl, patch, curl и zstd.

```sh
scripts/fetch-native.sh          # собирает все нативные payload'ы из исходников
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.15-local.9 OC_VERSION_CODE=34 ./gradlew :app:assembleRelease -x lint
cd .. && scripts/sign-release.sh # подпись релизным ключом + цепочка ротации
```

Нативные payload'ы и APK не коммитятся в git; результаты сборки появляются в
`android/app/build/outputs/apk/`. Секреты подписи лежат в игнорируемом git каталоге `keystore/` —
сделайте резервную копию. CI в ветке `main` выполняет быстрый контроль `assembleDebug` + юнит-тесты
на JDK 21 (нативные payload'ы для этого не нужны); нативы собирает `native-payloads.yml` по тегам
версий. Подробности: [`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md).

## Приватность и безопасность

- Сервер слушает только loopback (`127.0.0.1`) и хранит данные в приватном хранилище приложения.
- Синхронизация с ПК строго односторонняя (ПК → телефон); значения секретов не попадают в логи.
- Опасные инструменты телефона проходят через встроенное подтверждение «Разрешить один раз /
  на сессию / Запретить» (отключается в «Настройках → Инструменты телефона»).
- Разрешения Android и доступ к сервисам (уведомления, специальные возможности) по-прежнему
  действуют и запрашиваются по мере необходимости.

## Происхождение и лицензии

OpenCode Local распространяется по лицензии MIT. Встроенные компоненты собраны из исходников;
список библиотек и их лицензий — в [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) и
[`docs/local/licenses/`](docs/local/licenses/). Для компонентов GPL/LGPL действует соответствующее
письменное предложение. Chaquopy/CPython, AndroidX и WebRTC/Jingle остаются Maven-артефактами.
Заголовки sysroot и CRT для TinyCC взяты из Termux `ndk-sysroot`; `libopencode_server.so` собран из
OpenCode 2.6.7 с патчами [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic).
См. [`docs/local/HANDOFF.md`](docs/local/HANDOFF.md).

## Документация

- [`docs/local/README.md`](docs/local/README.md) — указатель документации
- [`docs/local/VERIFICATION.md`](docs/local/VERIFICATION.md) — полный отчёт о проверке на устройстве
- [`docs/local/CHANGELOG.md`](docs/local/CHANGELOG.md) — история релизов
- [`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md) — сборка, подпись, релиз и тестирование
- [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md) — Android-инструменты, MCP-мост и среды выполнения
- [`docs/local/ARCHITECTURE.md`](docs/local/ARCHITECTURE.md) — сервер, сервисы и состояние приложения
- [`docs/local/PC_SYNC.md`](docs/local/PC_SYNC.md) — движок синхронизации и ограничения
- [`docs/local/TROUBLESHOOTING.md`](docs/local/TROUBLESHOOTING.md) — известные проблемы и решения
- [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) — лицензии сторонних компонентов

## Известные ограничения

- Поддерживается только `arm64-v8a`.
- Данные хранятся в приватном хранилище; удаление приложения удаляет сессии и ключи.
- Фоновая работа зависит от уведомления foreground-сервиса.
- Синхронизация с ПК пропускает бинарники, медиа и файлы больше 1 МБ и копирует только конфигурацию
  из стандартного расположения на ПК.
- Устаревшие upstream-онбординг и тесты live-activity приложения исключены из CI-контроля этого
  форка.
