# OpenCode Local — 面向 Android 的独立 OpenCode + 后台 PC 同步 + Android 工具

[English](README.md) | [Русский](README.ru.md) | [Español](README.es.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | **中文** | [日本語](README.ja.md)

这是官方 [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile) Android 应用的一个分支，
它把完整的 OpenCode 服务器**直接运行在手机本身**，而不是把手机当作连接到电脑的远程端。
如果同时配对了装有 OpenCode 的 PC，应用会把手机本地服务器保留为主后端，并**在后台拉取 PC 的配置、
API 连接和技能**，与本地连接并行进行。它还通过应用内 MCP 桥向本地代理提供 **Android 手机工具**
（设备信息、剪贴板、通知、媒体、应用、设置、通讯录/短信/日历/位置、无障碍 UI 控制）。

- **包名：** `ai.opencode.mobilecode.local`（调试构建：`ai.opencode.mobilecode.local.debug`）
- **名称：** `OpenCode Local` — 会与官方 OpenCode 应用**同时安装**（包名不同、
  图标为独有的青色），不会替换或影响官方应用。
- **当前构建：** `0.9.11-local.16`（versionCode 16，已发布），最低 Android 13（API 33），arm64-v8a。
- **GitHub 源码：** <https://github.com/ZuzeTt/opencode-local>
- **维护者 / 代理文档：** [`docs/local/README.md`](docs/local/README.md) — 架构、PC 同步细节、构建与测试清单、故障排查、Android 工具、更新日志。

## 改动内容

| 文件 / 区域 | 改动 |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | 设置 `jvmToolchain(21)`，使构建可使用本机现有的 JDK 21，而不再要求 JDK 17。 |
| `android/app/build.gradle.kts` | 应用 id 为 `ai.opencode.mobilecode.local`，为预编译原生库启用 `useLegacyPackaging` + `keepDebugSymbols`，release 使用本地调试密钥库签名。 |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`、前台服务权限、`LocalServerService`（`specialUse`）。 |
| `android/app/src/main/jniLibs/arm64-v8a/` | 所有 CLI/runtime 载荷均由 `scripts/fetch-native.sh` 从源码自行构建：`libopencode_server.so`（OpenCode 2.6.7）、`libcli_*.so`/`libul_*.so`（GNU 用户态 + 网络工具）、`libqjs_cli.so`（QuickJS-NG 0.18 static-PIE）、`librg.so`（ripgrep 16.0.0 bionic）、`libtcc_cli.so`/`libtcc_wrap.so`（TinyCC 0.9.28）。 |
| `.../app/local/LocalServerRuntime.kt` | 在回环地址上启动/复用内置服务器，使用私有的 HOME/XDG/工作区目录，每次安装生成随机 Basic 认证密码，通过 `/api/info` 做健康检查。 |
| `.../app/local/LocalServerService.kt` | 前台服务（`specialUse`），在后台工作时保持应用进程/服务器存活。 |
| `.../app/sync/PcSync.kt` | 通过已配对 PC 服务器的 HTTP API，把配置文件、用户技能和已保存的提供商凭据拉取到本地服务器，带实时进度回调、并行下载（8 个 worker）、按大小/类型/目录裁剪、整体超时，之后重新加载本地服务器。 |
| `.../app/AppFeaturePcSync.kt` | 同步界面状态（含进度）、后台同步副作用、启动/回到前台及配对后的自动同步；已配对的 PC 作为辅助来源保存，而本地保持活动。 |
| `.../app/AppFeature.kt`、`AppFeaturePairing.kt`、`AppFeatureResonance.kt` | 在处理 `Action.Task` 时并行启动本地服务器和已保存 PC 的同步；经由本地 Home 的配对/添加服务器操作被拦截为同步来源配对，而不是切离手机；首次启动的电脑引导保持隐藏。 |
| `.../app/AppSyncSheet.kt`、`AppView.kt` | “与 PC 同步”面板：来源列表、状态/计数、立即同步、忘记、连接 PC；本地启动/错误界面。 |
| `feature/settings/SettingsView.kt`、`SettingsFeature.kt`；`feature/drawer/HomeFeature*.kt` | 设置 → **Синхронизация с ПК** 一行跳转到同步面板。 |
| `.../app/local/AndroidMcpServer.kt` | 应用内回环 MCP 服务器（`127.0.0.1:4097` 上的 legacy Streamable HTTP JSON-RPC，Bearer 令牌），暴露 Android 工具；通过 `OPENCODE_CONFIG_CONTENT` 注入本地 OpenCode（PC 配置同步不会删除它）。 |
| `.../app/local/AndroidTools.kt` | 31 个 `android_*` 工具：device_info、clipboard get/set、notifications list/notify、apps_list、open_url、launch_app、share_text、open_settings、media_control、vibrate、tts speak/stop、torch、contacts search、SMS list/send、calendar events、location、permissions_status、UI dump/tap/swipe/type、Python run/info/pip、JS run、C run、runtimes status。 |
| `.../app/local/PythonRuntime.kt`、`.../src/main/python/opencode_python.py` | 通过 Chaquopy 内嵌 CPython 3.14（JNI，进程内），为 `android_python_run` / `android_python_info` 捕获 stdout/stderr 并支持超时。 |
| `.../app/local/CliRuntimes.kt` | CLI 运行时支持：自编译 static-PIE QuickJS-NG（`jniLibs/arm64-v8a` 中的单个 `libqjs_cli.so`，无 `libqjs.so`），通过 `local-opencode/bin` 中的符号链接以 `qjs` 暴露在 `PATH` 中；`android_js_run` / `android_runtimes_status`。 |
| `.../app/local/AndroidNotificationListener.kt`、`AndroidAccessibilityService.kt`、`res/xml/accessibility_service_config.xml` | 可选的通知使用权 + 无障碍服务，支撑通知列表和 UI 自动化工具。 |
| `.../app/MainActivity.kt` | 应用启动时启动前台服务。 |
| `.../app/res/values*/strings.xml`、`colors.xml` | 英文 + 俄文的同步/本地服务器/工具服务字符串，应用名 `OpenCode Local`，青色启动器背景。 |

其余所有内容（会话 UI、对话记录、SSE 流式传输、模型、连接、权限、文件、语音等）
均来自上游官方 Android 应用。

## 工作原理

1. 应用启动时会启动内置服务器：

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   并带有：

   - `HOME = files/local-opencode/home`（配置、认证、SQLite 数据库、会话）
   - 该 HOME 下的 `XDG_*`，`TMPDIR = files/local-opencode/tmp`
   - 工作目录 / 默认项目 = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = 随机 32 字符密钥，保存在应用的私有 SharedPreferences 中
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so`（兼容 Android 的 ripgrep；服务器
     自行解压的 ripgrep 是 glibc 二进制，Android 无法运行）

2. 应用会自动以用户 `opencode` 和该密码连接到 `http://127.0.0.1:4096`，
   使用标准的 OpenCode v2 HTTP + SSE 客户端。服务器仅在回环地址上监听。

3. 模型/提供商：
   - 免费的 OpenCode 模型（默认 **Big Pickle**）无需账号即可立即使用。
   - **OpenCode Go API 密钥：** 设置 → Подключения → Добавить провайдера → OpenCode Go。
   - **OpenCode 账号登录（设备 OAuth）/ API 密钥：** 设置 → Подключения →
     Добавить провайдера → OpenCode → `OpenCode account` 或 `API key (service account)`。
   - 在输入框中键入 `/connect` 会直接打开“连接”页面。
   - 密钥和会话仅保存在手机上的应用私有数据目录中。

4. 内置代理工具在应用的私有工作区（`files/local-opencode/workspace`）内运行；grep/glob 使用内置的
   Android `rg`。在此之上，本分支还注册了一个 **Android MCP 服务器**（`android`），为模型提供
   `android_*` 手机工具：
   - 无需特殊权限：`android_device_info`、`android_clipboard_get/set`、`android_apps_list`、
     `android_open_url`、`android_launch_app`、`android_share_text`、`android_open_settings`、
     `android_media_control`、`android_vibrate`、`android_tts_speak/stop`、
     `android_permissions_status`；
   - 需运行时权限：`android_notify`（通知）、`android_torch`（相机）、
     `android_contacts_search`（通讯录）、`android_sms_list/send`、`android_calendar_events`、
     `android_location`；
   - 需系统服务：`android_notifications_list`（通知使用权）、`android_ui_dump/tap/swipe/type`
     （无障碍服务 — 在 设置 → 无障碍 → OpenCode Local 中启用）。
   缺失权限会返回带设置指引的可读错误；`android_open_settings` 可以打开所需设置页面。
   不包含 KDE Connect 工具。详见：
   [`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md)。

### 脚本运行时（混合：JNI + CLI，无需 Termux）

- **通过 JNI 的 Python 3.14**（Chaquopy，进程内 CPython）：`android_python_run` 带超时执行代码并返回含
  stdout/stderr/错误的 JSON；`android_python_info` 返回运行时信息。工作目录为代理 workspace，
  每次调用的全局变量不保留。
- **通过 CLI 的 QuickJS-NG 0.18**（自编译的单个 static-PIE `libqjs_cli.so`，位于 `jniLibs`，
  以 `qjs` 符号链接加入 `PATH`）：`android_js_run` 执行 JavaScript，代理 shell 也可直接运行
  `qjs script.js` 或 `qjs -e 'print(1+1)'`。`android_runtimes_status` 报告两种运行时。
- 更多运行时可以走任一路线：原生 wheel/代码 → JNI（或配套 APK），轻量独立解释器 → 放在
  `nativeLibraryDir` 并加入 `PATH` 的 CLI 可执行文件。

## 来自 PC 的后台同步

打开 **Настройки → Синхронизация с ПК** 并点击 **Подключить ПК**。配对方式与官方应用完全一致：
在 PC 上运行 `opencode pair --remote`（任意网络）或 `opencode pair`（同一 Wi‑Fi），然后扫描
二维码或粘贴链接（手动输入地址/服务器密码也可行）。

- 手机本地 Home 和本地服务器保持活动；PC 被保存为辅助同步来源，而不是取代手机服务器。
- 同步作为一个后台 IO 协程运行，**与本地服务器的启动/连接并行**，触发时机为应用启动、
  回到应用前台、配对完成后，以及点击 **Синхронизировать** 时。
- 运行时同步面板会显示实时进度：`Проверка связи с ПК…`、
  `Файлы конфигурации: N из M`、`Навыки: N из M`、`Подключения: N из M`、`Применение настроек…`。
- 从已配对的 PC 拉取的内容（使用已配对服务器的认证 HTTP API）：
  - `/api/config` 报告的 PC 全局配置目录树（例如 `~/.config/opencode`）：
    `opencode.json(c)`、`AGENTS.md`、`agents/`、`commands/`、`skills/`、`plugins/` 等。
    目录列表并发获取，随后文件并行下载（最多同时 8 个）。顶层的 `secrets/`、`cli.json`、
    `service.json`、`logs/`、`cache/`、数据库文件会被跳过，二进制资源/构建/依赖目录
    （`visuals/`、`screenshots/`、`images/`、`media/`、`bin/`、`node_modules/`、`.git/`、
    `dist/`、`build/`、`target/` 等）、二进制/媒体/归档扩展名，以及任何超过 1 MB 的文件
    也会被跳过。文件会对照 Content-Length / 以硬性上限流式读取检查，因此巨大的二进制文件
    （例如 `~/.opencode/bin/opencode`，271 MB）永远不会通过隧道下载；
  - PC 全局配置目录中用户创建技能，以及 PC 默认 `/api/skill` 位置报告的任何额外技能
    （全局 + 该位置已加载的项目），复制到手机的全局技能目录。其他项目位置**不会**被查询：
    在 PC 上启动它们会加载其插件/MCP 服务器，在项目较多的 PC 上可能要花几分钟；
  - `/api/credential` 中所有已保存的提供商凭据（API 密钥和 OAuth 登录，包括认证过的
    OpenCode v2 API 返回的密钥值）。本地缺失的 API 密钥会被创建；发生变化的 API 密钥会被更新；
    已存在的本地 OAuth 凭据保持原样；`external` 凭据来源引用会被跳过并计数；
  - 之后在本地服务器上调用 `POST /api/location/reload`，使配置/技能/提供商生效。
- 面板显示每个 PC 的状态和计数（`файлов / навыков / подключений`）、上次同步时间、
  PC 离线时的错误、**Синхронизировать**（手动重试）和 **Забыть**（忘记该 PC 来源；
  已复制的数据仍保留在手机上）。
- 整体 120 秒超时会以可读的错误终止卡住的同步，而不是无限转圈。
- 仅记录计数；密钥值从不会进入日志。同步是 PC → 手机的单向传输。
- 如果 PC 关机/无法访问，本地服务器和聊天仍可正常工作；该来源只会显示同步错误。

- **Python 打包与 C 编译器（`.11`）**：内置 `pip` 26.3.1、`setuptools` 84.2.1 和 `ensurepip` 兼容层；`android_python_pip` 运行 pip（`install …` 安装到 `<workspace>/.pydeps`，`python_run` 自动导入；纯 Python wheel 可用）。TinyCC 0.9.28（`tcc`）已加入 `PATH`，`android_c_run` 通过 `tcc -run` 在内存中编译运行 C；`tcc -c`/`tcc -o` 可生成文件，但 Android W^X 禁止直接执行刚链接到应用存储中的二进制文件。

- **GNU CLI 用户态工具（`.12`）**：bash 5.3、GNU coreutils 9.12、sed、gawk、findutils、tar、xz、zstd、diffutils、jq、git 2.98（含 https helper）、curl、wget、grep、gzip、bzip2 已加入 `PATH`。（最初来自 Termux bionic 软件包；自 `.16` 起全部从源码自行构建。）运行时 pip 现默认添加 `--only-binary=:all:`，避免 Android 构建隔离崩溃；预编译 wheel 可正常安装——已验证 `pip install numpy`（2.6.0rc1 android_arm64_v8a）并成功导入。

- **运行时修复（`.13`）**：本地 git remote（push/clone/fetch）和 tar 压缩器恢复正常（旧的 Termux `/bin/sh` 路径已改为 `/system/bin/sh`，补充 git-upload-pack/receive-pack 符号链接；`.16` 的自编译二进制直接内置 `/system/bin/sh`）；`python_run` 继承完整工具环境（包含 GNU 用户态工具的 PATH、LD_LIBRARY_PATH、tcc/git/SSL 变量）；dnspython 自动使用 Android DNS；freezegun 正常工作（超时钩子使用未打补丁的时钟且仅跟踪用户代码）。PyJWT HS256 可用；RS256 仍需 `cryptography`（尚无 cp314 Android wheel）。

- **附件图片保存为文件（`.14`）**：本地服务器以 `OPENCODE_FLAGS=media_blob` 运行，附加的照片/媒体会存入去重 blob 存储（`~/.local/share/opencode/blobs/<hash>`），模型上下文中会给出只读保存路径（“The attached file … is also saved at …”），代理可用文件工具打开。已用红色测试图片验证：模型识别颜色并报告了准确的 blob 路径。

- **自编译 OpenCode，APK 更小（`.15`）**：`libopencode_server.so` 现由上游 OpenCode 2.6.7 源码 + bionic 补丁自行构建（headless，无 Rune Web 归档、无内嵌 ripgrep、无多余 TUI 原生库）：二进制 199.2 MB → 159.0 MB，APK 153 MB → ~127 MB。可用 `scripts/build-opencode-android.sh` 复现；`scripts/fetch-native.sh` 默认使用它。曾尝试 zstd 加载器，但 Android 17 的 W^X/SELinux 禁止执行 memfd/应用存储中的二进制（Permission denied），因此停在自编译方案。

- **其余所有内置二进制均自编译（`.16`）**：`scripts/build-selfbuilt-userland.sh` 从源码编译所有内置 CLI 工具/库，`scripts/fetch-native.sh` 调用它，而不再下载 Termux deb 包。通过 Zig 0.17.1 构建的 static musl PIE：bash 5.3、coreutils 9.12 multicall（101 个 applet）、sed 4.10、gawk 5.4.2、findutils 4.11、xargs、tar 1.35、xz 5.8.5 + xzdec、zstd 1.6.0、diffutils 3.12（diff/diff3/sdiff/cmp）、grep 3.12（无 PCRE2）、gzip 1.15、bzip2 1.0.8、jq 1.8.2 + oniguruma 6.9.10，以及单个 static-PIE QuickJS-NG 0.18 `qjs`。NDK r28c bionic：zlib 1.3.1、OpenSSL 4.1.1、libcurl 8.24.0、curl、wget 1.25.0、git 2.98.0（+ `git-remote-http`、`git-sh-i18n--envsubst`）、TinyCC 0.9.28（`libtcc_cli.so` + wrapper；其 `libtcc1.a` 也是自编译的）和 ripgrep 16.0.0（Rust，无 PCRE2）。所有 static musl PIE 工具（QuickJS 除外）均以 `-flto` 编译；QuickJS 保持无 LTO（启用 LTO 后会大 ~26 KB）。LTO 使静态工具集节省 ~443 KB，最终 APK 为 `128,688,189` 字节（`.15`：`132,922,008`）。同时修复了 musl 的 `reallocarray(0)` 缺陷，该缺陷影响 GNU grep/sed 的 regexp。已移除过时的 `libpcre2-8.so`、`libqjs.so` 和 `libtcc.so`；TCC `-run`、文件链接与共享库、静态工具、qjs、curl/wget HTTPS 以及本地 git push/clone 均已在手机上验证。

## 构建

前提条件：Android SDK platform 37/build-tools 37（路径位于 `android/local.properties`）、
JDK 21（本分支的 `build-logic` 使用 `jvmToolchain(21)`；上游 CI 使用 17）。若要重新构建自编译原生载荷，还需要：
Zig 0.17.x、Android NDK r28c、带 `aarch64-linux-android` 目标的 Rust stable、clang、cmake、make、perl、patch 和 curl
（见 `scripts/build-selfbuilt-userland.sh`）。Chaquopy/CPython 与 AndroidX/WebRTC 原生库仍来自 Maven 依赖；
所有 CLI/runtime 载荷均从源码构建。

```sh
# 原生载荷不提交到 git；fetch-native.sh 会全部从源码构建：
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APK：

- `OpenCode-Local-0.9.11-local.16-arm64.apk`（128,688,189 字节；SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`；构建输出位于
  `android/app/build/outputs/apk/release/app-release.apk`；上一版本
  `v0.9.11-local.15` 的 SHA-256 为 `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`）
- debug：`android/app/build/outputs/apk/debug/app-debug.apk`

**原地**安装/更新（相同包名 + 签名密钥；保留所有应用数据和会话）：

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## 在已连接的 Realme GT Neo 6（Android 17）上完成的验证

- 纯本地构建：全新启动会在本地服务器上打开一个就绪会话；聊天/流式传输、标题生成、
  `bash` 和 `grep` 工具在私有工作区中均可正常工作。
- 更新始终通过 `adb install -r` 安装（未卸载、未清除数据）：现有会话和消息从
  `0.9.11-local` → `.2` → `.3` → `.4` 一路保留下来。
- PC 同步针对局域网中一个隔离的临时 PC OpenCode 服务器进行了测试，使用合成配置/
  agents/commands/skills（含一个项目本地技能）和合成 API 凭据：
  - 通过粘贴 `…/auth/connect/<code>` 链接配对成功，同时本地 Home 保持活动；
  - 同步报告了文件/技能/凭据；同步后的命令出现在 `/` 自动补全中，同步后的
    技能可通过模型的 skill 工具加载，同步后的凭据出现在 设置 →
    Подключения（OpenAI、OpenCode Go）中，并确实被本地提供商目录识别；
  - PC 在线时的冷启动会自动同步新添加的 PC 命令，与本地连接并行；
  - PC 服务器停止后，应用重新打开，显示本地会话并回复了一条新消息
    （`Offline check: reply OK` → `OK`），同时同步来源显示离线错误。
- 测试产物/假密钥随后已从手机上移除。
- 针对真实 PC 环境的同步（全局配置约 280 MB / 2600 个文件，包括 `m3-expressive`
  视觉资源和 271 MB 的 `~/.opencode/bin/opencode`，44 个项目，6 个已保存凭据），
  通过 OpenTunnel 地址进行：
  - 第一版卡住了，因为它试图下载超大文件并查询每个项目位置（启动 PC 插件/MCP 服务器）；
  - 在裁剪二进制/视觉目录并将技能发现限制为 PC 默认位置后，
    同步通过隧道大约 10–15 秒完成，带实时进度（`Файлы конфигурации:`
    49 из 57，随后 `Навыки…`、`Подключения…`、`Применение настроек…`），并以
    `Синхронизировано: файлов 57, навыков 10, подключений 6` 结束。
- Android 工具（`.9`）：原地安装并保留数据；在聊天中，免费模型调用了
  `android_device_info`（回复：手机 RMX3852/realme、Android 17、电量 89%）和
  `android_permissions_status`（列出已授予 POST_NOTIFICATIONS/CAMERA，缺失 contacts/SMS/
  calendar/location，通知监听/无障碍尚未启用）。受权限限制的工具在用户授予/启用前返回引导。
- 脚本运行时（`.10`）：原地安装并保留数据；模型调用了
  `android_python_run`（CPython 3.14.8 输出 42）、`android_js_run`（QuickJS 输出 42）、
  `android_runtimes_status`（Python JNI + PATH 中的 qjs 0.18.0），并运行 shell
  `qjs -e 'print(21+21)'` → 42。
- Python 打包与 TinyCC（`.11`）：原地安装并保留数据；验证了 `pip 26.3.1`、
  `setuptools 84.2.1`、`ensurepip 26.3.1`；`android_python_pip install six` → `.pydeps`，然后
  `android_python_run` 导入 `six 1.17.0`；`android_python_pip --version` 输出 pip 版本；
  `android_c_run` 输出 `C=42`；shell `tcc -run t.c` 输出 `T=42`；`tcc -o t t.c`
  编译成功，但 `./t` 被 Android W^X 阻止（请使用 `tcc -run`/`android_c_run`）。
- GNU 用户态工具 + pip 修复（`.12`）：原地安装并保留数据；bash 5.3.20、coreutils 9.12、
  sed 4.10、gawk 5.4.2、tar 1.35、xz 5.8.5、zstd 1.6.0、diff 3.12、grep 3.12、git 2.98.0
  init/add/commit/log、curl https → HTTP 200、wget example.com、gzip 往返均正常；`pip install
  numpy` → 2.6.0rc1 android_arm64_v8a 安装到 `.pydeps`，导入并计算出 15。
- 运行时修复（`.13`）：原地安装并保留数据；本地 git push/clone/push 可用；
  tar -czf/-xzf 往返可用；在 `python_run` 中通过子进程调用 bash/git/tcc 成功，且
  环境变量（LD_LIBRARY_PATH、GIT_EXEC_PATH、SSL_CERT_FILE、OPENCODE_TCC_BIN）均存在；
  `dns.resolver.resolve('example.com','A')` 返回 8.6.112.7；`freeze_time('2020-01-01')`
  瞬间完成且 `datetime.now().year == 2020`。
- 附件图片保存为文件（`.14`）：通过输入框附加一张红色 64×64 PNG；模型回答
  “solid red square” 并报告了保存的只读 blob 路径
  `/data/user/0/ai.opencode.mobilecode.local/files/local-opencode/home/.local/share/opencode/blobs/<hash>`。
- 自编译服务器（`.15`）：原地安装并保留数据；应用启动、聊天和 MCP 桥均正常
  （`android_runtimes_status` 回复 “SELF BUILD OK; Python … Chaquopy”）。APK 132,922,008 字节
  （约 127 MiB）。自定义 zstd 加载器测试：`memfd_create` + 从应用 UID 执行会以
  `PermissionError: [Errno 13] Permission denied: '/proc/self/fd/…'` 失败（Android W^X/SELinux），
  因此未集成。
- 其余所有二进制均自编译（`.16`）：原地安装并保留数据（现有会话得以保留）。`android_c_run` 输出
  `C=42`；shell `tcc` 编译出可链接的可执行文件和共享对象（`tcc -run` 也正常）；
  `qjs -e 'print(42)'` → 42；bash/sed/awk/tar/xz/zstd/diff/grep/jq 版本均输出；gzip/bzip2/xz/zstd
  往返和 diff 正常；curl HTTPS → HTTP 200，wget 获取 example.com；git 本地 init/commit/push/clone/log
  正常，HTTPS 的 `git ls-remote` 返回 GitHub HEAD；手机上以及 APK 内的二进制均验证了 `grep -E` 和 `sed s///`。APK 128,688,189 字节，SHA-256 见上。
- 最终构建（`.16`，不可调试）与未改动的官方应用（`ai.opencode.mobilecode`，0.9.15）
  同时安装；每次原地更新后所有应用数据和会话都得以保留。

## 来源 / 许可证

- 移动应用源码：[anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile)，MIT，
  克隆时为 `dev` 提交（2026‑12‑23）。
- `libopencode_server.so`：上游 OpenCode 2.6.7 源码 + [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
  v2.6.7 Android 补丁，经 `scripts/build-opencode-android.sh` 自编译为 headless 版本
  （MIT；bionic bun-termux 运行时）。
- 自编译 CLI/runtime 载荷（全部通过 `scripts/build-selfbuilt-userland.sh`）：bash（GPL-3.0）、
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget（GPL）、xz（0BSD/LGPL）、zstd
  （BSD/GPL）、bzip2（类 BSD）、jq（MIT）与 oniguruma（BSD）、QuickJS-NG（MIT）、ripgrep（MIT/
  Unlicense，Rust bionic，无 PCRE2）、OpenSSL 4.1.1（Apache-2.0）、zlib（zlib）、pcre2（BSD，静态链接
  进 wget）、libcurl/curl（curl）、TinyCC 0.9.28（LGPL-2.1）、git 2.98.0（GPL-2.0）。
  TCC 的 sysroot C 头文件和 Android CRT 目标文件来自 Termux `ndk-sysroot` 软件包
  （Android NDK 头文件），而 `tcc`、`libtcc1.a` 和 wrapper 均为自编译。
- Chaquopy/CPython 3.14、AndroidX 与 WebRTC/Jingle（`libpython3.14.so`、`libjingle_peerconnection_so.so`
  等）仍是来自 Gradle 依赖的第三方 Maven 产物，此处未重新构建。
- OpenCode 本身：<https://github.com/anomalyco/opencode>，MIT。

## 已知限制

- 仅内置 `arm64-v8a` 原生载荷（测试手机和几乎所有现代 Android 手机都是 arm64）。
- 服务器状态位于应用私有存储中；卸载应用会删除会话/密钥。手机共享存储不会
  作为工作区暴露。
- 后台响应能力依赖前台服务通知；强制停止应用会终止服务器，直到下次启动。
- PC 同步复制纯文本配置文件；大型二进制/媒体资源（技能的 `visuals/`、图片、
  归档、可执行文件）以及超过 1 MB 的文件会被跳过，以保持手机上同步快速。PC 专用的插件和
  MCP 二进制不会被传输；PC 默认位置之外的项目本地配置/agents/commands 不会被复制。
  机器专用的 `secrets/` 文件以及 `cli.json`/`service.json` 会被有意跳过。
- 本地已存在相同 ID 的 OAuth 凭据不会被覆盖（API 密钥会被覆盖）。
- 服务器会记录无害的 `watcher backend not supported` 错误，因为 Android 不支持
  基于 inotify 的目录监视；其他一切正常工作。
