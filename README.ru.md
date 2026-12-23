# OpenCode Local

[English](README.md) | **Русский**

OpenCode Local — автономный Android-форк официального приложения
[OpenCode Mobile](https://github.com/anomalyco/opencode-mobile). Полноценный сервер OpenCode работает
**на самом телефоне**, и телефон остаётся основным рабочим окружением, а не удалённым терминалом
для ПК. Необязательный спаренный ПК только пополняет его: конфиги, навыки и учётные данные
провайдеров синхронизируются на телефон в фоне. В приложении также есть встроенный Android
MCP-мост (31 инструмент телефона), гибридные среды выполнения скриптов и самособранный нативный
payload.

## Текущий релиз: `0.9.11-local.17`

| | |
| --- | --- |
| Версия | `0.9.11-local.17` (versionCode 17) |
| APK | `OpenCode-Local-0.9.11-local.17-arm64.apk` — **113 310 633 байт** |
| SHA-256 | `4e6173090c7dcde642dabd3a6d0da44bffc1c40d82fa84044e2ff1b20db1a48b` |
| Платформа | Android 13+ (API 33), `arm64-v8a` |
| Пакет | `ai.opencode.mobilecode.local` — ставится рядом с официальным `ai.opencode.mobilecode` |
| Релиз | <https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.17> |
| Документация | [`docs/local/README.md`](docs/local/README.md) |

## Возможности

- **Сервер OpenCode 2.6.7 на устройстве** — самособранный `libopencode_server.so` на `127.0.0.1`,
  с приватным HOME, каталогами XDG и рабочим пространством, случайным паролем Basic-auth на
  установку и foreground-сервисом, который держит сервер живым в фоне.
- **Фоновая синхронизация ПК → телефон** — необязательное спаривание подтягивает через API ПК файлы
  конфигурации, навыки и учётные данные провайдеров. Поток односторонний; бинарники, медиа и файлы
  больше 1 МБ пропускаются, а локальный Home всегда остаётся основным. Если ПК выключен, телефон
  продолжает работать.
- **Android MCP-инструменты** — встроенный мост `android` предоставляет 31 инструмент `android_*`:
  сведения об устройстве, буфер обмена, уведомления, медиа, приложения, настройки, контакты, SMS,
  календарь, геолокацию и управление UI через специальные возможности. Для инструментов с побочными
  эффектами есть **встроенное подтверждение Allow/Deny**.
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

## Установка и обновление

Скачайте `OpenCode-Local-0.9.11-local.17-arm64.apk` со
[страницы релиза](https://github.com/ZuzeTt/opencode-local/releases/tag/v0.9.11-local.17) и
установите поверх текущей версии:

```sh
adb install -r OpenCode-Local-0.9.11-local.17-arm64.apk
```

Нужен Android 13+ на arm64-устройстве. **Не удаляйте приложение, если хотите сохранить сессии и
ключи:** удаление очищает приватное хранилище. Обновление поверх данные сохраняет.

При первом запуске локальный сервер стартует под уведомлением foreground-сервиса, а приложение
подключается к нему автоматически; бесплатные модели работают без аккаунта, провайдеры
настраиваются в «Настройках → Подключения». Синхронизация с ПК необязательна: «Настройки →
Синхронизация с ПК → Подключить ПК».

## Сборка из исходников

Что нужно: JDK 21, Android SDK platform 37.1 и build-tools 37.0.0, NDK r28c, Zig 0.17.1, стабильный
Rust с целью `aarch64-linux-android`, а также clang, cmake, make, perl, patch, curl и zstd.

```sh
scripts/fetch-native.sh          # собирает все нативные payload'ы из исходников
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.17 OC_VERSION_CODE=17 ./gradlew :app:assembleRelease -x lint
cd .. && scripts/sign-release.sh # подпись релизным ключом + цепочка ротации
```

Нативные payload'ы и APK не коммитятся в git; результаты сборки появляются в
`android/app/build/outputs/apk/`. Секреты подписи лежат в игнорируемом git каталоге `keystore/` —
сделайте резервную копию. CI в ветке `main` выполняет тот же конвейер на JDK 21. Подробности:
[`docs/local/BUILD_TEST.md`](docs/local/BUILD_TEST.md).

## Приватность и безопасность

- Сервер слушает только loopback (`127.0.0.1`) и хранит данные в приватном хранилище приложения.
- Синхронизация с ПК строго односторонняя (ПК → телефон); значения секретов не попадают в логи.
- Опасные инструменты телефона проходят через встроенное подтверждение Allow/Deny.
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
