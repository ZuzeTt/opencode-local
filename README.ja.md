# OpenCode Local — Android 向けスタンドアロン OpenCode + PC とのバックグラウンド同期

[English](README.md) | [Русский](README.ru.md) | [Español](README.es.md) | [Deutsch](README.de.md) | [Français](README.fr.md) | [中文](README.zh-CN.md) | **日本語**

公式の [OpenCode Mobile](https://github.com/anomalyco/opencode-mobile) Android アプリのフォークで、
電話をコンピュータのリモートとして使うのではなく、**電話上で完全な OpenCode サーバーを実行**します。
OpenCode を載せた PC もペアリングしている場合、アプリは電話のローカルサーバーを第一のバックエンド
として維持し、**PC の設定、API 接続、スキルをバックグラウンドで**ローカル接続と並行して**取り込みます**。

- **パッケージ:** `ai.opencode.mobilecode.local` (デバッグビルド: `ai.opencode.mobilecode.local.debug`)
- **ラベル:** `OpenCode Local` — 公式の OpenCode アプリと**並んで**インストールされ (別のパッケージ ID、別のティール色アイコン)、
  公式アプリを置き換えたり変更したりしません。
- **現在のビルド:** `0.9.11-local.16` (versionCode 16、GitHub の最新リリース)、Android 13 (API 33) 以上、arm64-v8a。
- **GitHub のソース:** <https://github.com/ZuzeTt/opencode-local>

## 変更点

| ファイル / 領域 | 変更内容 |
| --- | --- |
| `android/build-logic/.../OpenCodePlugins.kt` | `jvmToolchain(21)` により、JDK 17 を要求せず、ローカルに存在する JDK 21 でビルドできるようにしました。 |
| `android/app/build.gradle.kts` | application id を `ai.opencode.mobilecode.local` に、事前ビルド済みネイティブライブラリ用に `useLegacyPackaging` + `keepDebugSymbols`、リリースはローカル debug keystore で署名。 |
| `android/app/src/main/AndroidManifest.xml` | `extractNativeLibs`、フォアグラウンドサービスの権限、`LocalServerService` (`specialUse`)。 |
| `android/app/src/main/jniLibs/arm64-v8a/` | すべての CLI/ランタイムペイロードを `scripts/fetch-native.sh` でソースから自前ビルド: `libopencode_server.so` (OpenCode 2.6.7)、`libcli_*.so`/`libul_*.so` (GNU ユーザーランド + ネットワークツール)、`libqjs_cli.so` (QuickJS-NG 0.18 の static-PIE)、`librg.so` (ripgrep 16.0.0 bionic)、`libtcc_cli.so`/`libtcc_wrap.so` (TinyCC 0.9.28)。 |
| `.../app/local/LocalServerRuntime.kt` | 同梱サーバーを loopback 上で起動/再利用、プライベートな HOME/XDG/workspace ディレクトリ、インストールごとのランダムな Basic-auth パスワード、ヘルスチェック `/api/info`。 |
| `.../app/local/LocalServerService.kt` | バックグラウンド作業中もアプリのプロセス/サーバーを維持するフォアグラウンドサービス (`specialUse`)。 |
| `.../app/sync/PcSync.kt` | ペアリング済み PC サーバーの HTTP API からローカルサーバーへ設定ファイル、ユーザースキル、保存済みプロバイダー認証情報を取り込み、リアルタイム進捗コールバック、並列ダウンロード (8 ワーカー)、サイズ/種類/ディレクトリによる除外、全体タイムアウトを実装し、その後ローカルサーバーを再読み込み。 |
| `.../app/AppFeaturePcSync.kt` | 進捗を含む同期 UI 状態、バックグラウンド同期エフェクト、起動時/フォアグラウンド復帰時およびペアリング後の自動同期; ペアリング済み PC はローカルを有効のまま二次ソースとして保存。 |
| `.../app/AppFeature.kt`, `AppFeaturePairing.kt`, `AppFeatureResonance.kt` | `Action.Task` でローカルサーバー起動と保存済み PC の同期を並行実行; ローカル Home 経由のペアリング/サーバー追加は、電話から切り替えずに同期ソースのペアリングとして横取り; 初回のコンピューター向けオンボーディングは非表示のまま。 |
| `.../app/AppSyncSheet.kt`, `AppView.kt` | PC との同期シート: ソース一覧、状態/件数、今すぐ同期、忘れる、PC を接続; ローカル起動/エラー画面。 |
| `feature/settings/SettingsView.kt`, `SettingsFeature.kt`; `feature/drawer/HomeFeature*.kt` | 設定 → **Синхронизация с ПК** 行が同期シートへ遷移。 |
| `.../app/MainActivity.kt` | アプリ起動時にフォアグラウンドサービスを開始。 |
| `.../app/res/values*/strings.xml`, `colors.xml` | 同期/ローカルサーバー用の英語 + ロシア語文字列、アプリ名 `OpenCode Local`、ティール色のランチャー背景。 |

それ以外 (セッション UI、トランスクリプト、SSE ストリーミング、モデル、接続、権限、ファイル、
音声など) は上流の公式 Android アプリのままです。

## 動作の仕組み

1. 起動時にアプリが同梱サーバーを開始します:

   ```
   libopencode_server.so serve --hostname 127.0.0.1 --port 4096
   ```

   その設定は:

   - `HOME = files/local-opencode/home` (設定、認証、SQLite DB、セッション)
   - その HOME 配下の `XDG_*`、`TMPDIR = files/local-opencode/tmp`
   - 作業ディレクトリ / 既定プロジェクト = `files/local-opencode/workspace`
   - `OPENCODE_PASSWORD` = アプリのプライベート SharedPreferences に保存されるランダムな 32 文字のシークレット
   - `OPENCODE_RIPGREP_PATH = nativeLibraryDir/librg.so` (Android 互換の ripgrep。サーバー自身が
     展開する ripgrep は glibc バイナリで Android では実行できない)

2. アプリはそのパスワードを使ってユーザー `opencode` として `http://127.0.0.1:4096` に自動接続し、
   通常の OpenCode v2 HTTP + SSE クライアントを使用します。サーバーは loopback のみで待ち受けます。

3. モデル/プロバイダー:
   - 無料の OpenCode モデル (既定は **Big Pickle**) はアカウントなしですぐに動作します。
   - **OpenCode Go API キー:** 設定 → 接続 → プロバイダーを追加 → OpenCode Go。
   - **OpenCode アカウントへのサインイン (device OAuth) / API キー:** 設定 → 接続 →
     プロバイダーを追加 → OpenCode → `OpenCode account` または `API key (service account)`。
   - コンポーザーで `/connect` と入力すると接続画面が直接開きます。
   - キーとセッションは電話のアプリのプライベートデータディレクトリにのみ保存されます。

4. ツールはアプリのプライベート workspace (`files/local-opencode/workspace`) 内で実行され、
   grep/glob には同梱の Android 版 `rg` が使われます。

## PC とのバックグラウンド同期

**Настройки → Синхронизация с ПК** を開き、**Подключить ПК** をタップします。ペアリングは公式アプリと
同じ手順です: PC で `opencode pair --remote` (任意のネットワーク) または `opencode pair` (同じ Wi‑Fi) を
実行し、QR コードをスキャンするかリンクを貼り付けます (手動でアドレス/サーバーパスワードを入力しても
動作します)。

- 電話のローカル Home とローカルサーバーは有効のままで、PC は電話サーバーの置き換えではなく二次的な
  同期ソースとして保存されます。
- 同期はバックグラウンドの IO コルーチンとして**ローカルサーバーの起動/接続と並行に**、アプリ起動時、
  アプリへの復帰時、ペアリング直後、および **Синхронизировать** で実行されます。
- 実行中は同期シートにライブ進捗が表示されます: `Проверка связи с ПК…`、
  `Файлы конфигурации: N из M`、`Навыки: N из M`、`Подключения: N из M`、`Применение настроек…`。
- ペアリング済み PC から取り込む内容 (ペアリング済みサーバーの認証済み HTTP API を使用):
  - `/api/config` が報告する PC のグローバル設定ディレクトリツリー (例:
    `~/.config/opencode`): `opencode.json(c)`、`AGENTS.md`、`agents/`、`commands/`、`skills/`、
    `plugins/` など。ディレクトリ一覧は並行取得し、その後ファイルは並列にダウンロードされます
    (最大 8 件同時)。トップレベルの `secrets/`、`cli.json`、`service.json`、`logs/`、`cache/`、DB ファイル
    はスキップされ、バイナリアセット/ビルド/依存ディレクトリ (`visuals/`、`screenshots/`、
    `images/`、`media/`、`bin/`、`node_modules/`、`.git/`、`dist/`、`build/`、`target/`、…) とバイナリ/
    メディア/アーカイブ拡張子、1 MB を超えるファイルもスキップされます。ファイルは Content-Length で
    確認されるか、厳密な上限付きでストリームされるため、巨大なバイナリ (例: `~/.opencode/bin/opencode`、
    271 MB) がトンネル経由でダウンロードされることは決してありません。
  - PC のグローバル設定ディレクトリ内のユーザー作成スキル、および PC の既定の `/api/skill` 場所が
    報告する追加スキル (グローバル + その場所がすでに読み込んでいるプロジェクト) が電話のグローバル
    スキルディレクトリにコピーされます。他のプロジェクトの場所は**照会されません**: PC でそれらを
    起動するとプラグイン/MCP サーバーが読み込まれ、プロジェクトの多い PC では数分かかることが
    あります。
  - `/api/credential` からの保存済みプロバイダー認証情報すべて (API キーと OAuth サインイン、認証済み
    OpenCode v2 API が返すシークレット値を含む)。ローカルに存在しない API キーは作成され、変更された
    API キーは更新され、既存のローカル OAuth 認証情報はそのまま残され、`external` 認証情報ソースの
    参照はスキップされてカウントされます。
  - その後、設定/スキル/プロバイダーを反映させるためローカルサーバーで `POST /api/location/reload` を
    呼び出します。
- シートには PC ごとの状態と件数 (`файлов / навыков / подключений`)、最終同期時刻、PC がオフラインの
  ときのエラー、**Синхронизировать** (手動リトライ)、**Забыть** (PC ソースを忘れるが、既にコピーされた
  データは電話に残る) が表示されます。
- 全体の 120 秒タイムアウトにより、無限に回り続けるのではなく、明確なエラー付きで固まった同期を
  停止します。
- ログに記録されるのは件数だけです。シークレット値がログに到達することはありません。同期は PC → 電話の
  一方向です。
- PC がオフ/到達不能でもローカルサーバーとチャットは動作し続け、ソースには同期エラーが表示される
  だけです。

## エージェント向け Android ツール（`.9`）

アプリにローカル MCP ブリッジ（`AndroidMcpServer` + `AndroidTools`）を内蔵し、モデルに `android_*` ツールを提供します：

- 特別な権限不要：`android_device_info`、`android_clipboard_get/set`、`android_apps_list`、`android_open_url`、`android_launch_app`、`android_share_text`、`android_open_settings`、`android_media_control`、`android_vibrate`、`android_tts_speak/stop`、`android_permissions_status`；
- 実行時権限が必要：`android_notify`、`android_torch`、`android_contacts_search`、`android_sms_list/send`、`android_calendar_events`、`android_location`；
- システムサービスが必要：`android_notifications_list`（通知アクセス）と `android_ui_dump/tap/swipe/type`（ユーザー補助 → OpenCode Local）。

ブリッジは `127.0.0.1` のみでランダムトークン付きで待ち受け、`OPENCODE_CONFIG_CONTENT` でローカルサーバーに注入されるため、PC 設定同期でも削除されません。KDE Connect は未対応です。詳細：[`docs/local/TOOLS_EXTENSIONS.md`](docs/local/TOOLS_EXTENSIONS.md)。

## エージェント向けスクリプトランタイム（`.10`、JNI + CLI、Termux 不要）

- **JNI 経由の Python 3.14**（Chaquopy、プロセス内 CPython）：`android_python_run` はタイムアウト付きでコードを実行し stdout/stderr/エラーを JSON で返します。`android_python_info` はランタイム情報を返します。作業ディレクトリはエージェントの workspace で、グローバル変数は呼び出し間で保持されません。
- **CLI 経由の QuickJS-NG 0.18**（自前ビルドの単一 static-PIE `libqjs_cli.so` を `jniLibs` に格納、`PATH` の `qjs` シンボリックリンク。`libqjs.so` なし）：`android_js_run` で JavaScript を実行でき、エージェントの shell から `qjs script.js` や `qjs -e 'print(1+1)'` を直接呼べます。`android_runtimes_status` は両方を報告します。
- ハイブリッド方式：ネイティブ拡張が必要なランタイムは JNI/Chaquopy、軽量な単体インタプリタは `nativeLibraryDir` の CLI 実行ファイルとして配置し `PATH` に追加。Termux アプリは不要です。

- **Python パッケージングと C コンパイラ（`.11`）**：`pip` 26.3.1、`setuptools` 84.2.1、`ensurepip` シムを内蔵。`android_python_pip` で pip を実行でき（`install …` は `<workspace>/.pydeps` に導入し、`python_run` が自動で import、pure-Python wheel に対応）、TinyCC 0.9.28（`tcc`）は `PATH` にあり、`android_c_run` が `tcc -run` でメモリ上で C をコンパイル・実行します。`tcc -c`/`tcc -o` はファイルを生成しますが、Android の W^X によりアプリ領域の新規リンク済みバイナリの直接実行は拒否されます。

- **GNU CLI ユーザーランド（`.12`）**：bash 5.3、GNU coreutils 9.12、sed、gawk、findutils、tar、xz、zstd、diffutils、jq、git 2.98（https ヘルパー付き）、curl、wget、grep、gzip、bzip2 を `PATH` に追加。（当初は Termux bionic パッケージを `jniLibs` に格納していましたが、`.16` 以降はすべてソースから自前ビルド。）ランタイム pip は既定で `--only-binary=:all:` を付けるようになり、Android の build-isolation クラッシュを回避。ビルド済み wheel が動作し、`pip install numpy`（2.6.0rc1 android_arm64_v8a）と import を確認済み。

- **ランタイム修正（`.13`）**：ローカル git remote（push/clone/fetch）と tar の圧縮器が動作（旧 Termux バイナリの `/bin/sh` パスを `/system/bin/sh` にパッチし、git-upload-pack/receive-pack の symlink を追加；`.16` の自前ビルドバイナリは `/system/bin/sh` をビルド時に埋め込み済み）；`python_run` が完全なツール環境を継承（GNU ユーザーランド入り PATH、LD_LIBRARY_PATH、tcc/git/SSL 変数）；dnspython は Android の DNS を自動設定；freezegun が動作（タイムアウトフックは未パッチのクロックを使い、ユーザーコードのみをトレース）。PyJWT HS256 は動作、RS256 は引き続き `cryptography` が必要（cp314 Android wheel は未提供）。

- **添付画像をファイルとして保存（`.14`）**：ローカルサーバーを `OPENCODE_FLAGS=media_blob` で起動するため、添付した写真/メディアは重複排除された blob ストア（`~/.local/share/opencode/blobs/<hash>`）に保存され、モデルのコンテキストに読み取り専用パス（“The attached file … is also saved at …”）が示されます。エージェントはファイルツールで開けます。赤いテスト画像で検証：モデルが色を認識し、正確な blob パスを報告しました。

- **OpenCode を自前ビルドして APK を軽量化（`.15`）**：`libopencode_server.so` を上流 OpenCode 2.6.7 ソース + bionic パッチから自前ビルド（headless、Rune Web アーカイブなし、内蔵 ripgrep なし、不要な TUI ネイティブライブラリなし）に変更。バイナリ 199.2 MB → 159.0 MB、APK 153 MB → 約 127 MB。`scripts/build-opencode-android.sh` で再現可能、`scripts/fetch-native.sh` が既定で使用。zstd ローダーも試したが、Android 17 の W^X/SELinux が memfd/アプリ領域のバイナリ実行を拒否（Permission denied）するため、自前ビルドのみで停止。

- **残りの同梱バイナリもすべて自前ビルド（`.16`、リリース）**：`scripts/build-selfbuilt-userland.sh` が同梱の CLI ツール/ライブラリをすべてソースからビルドし、`scripts/fetch-native.sh` は Termux deb のダウンロードの代わりにこれを呼び出します。Zig 0.17.1 による static musl PIE: bash 5.3、coreutils 9.12 multicall (101 アプレット)、sed 4.10、gawk 5.4.2、findutils 4.11、xargs、tar 1.35、xz 5.8.5 + xzdec、zstd 1.6.0、diffutils 3.12 (diff/diff3/sdiff/cmp)、grep 3.12 (PCRE2 なし)、gzip 1.15、bzip2 1.0.8、jq 1.8.2 + oniguruma 6.9.10、単一 static-PIE の QuickJS-NG 0.18 `qjs`。NDK r28c bionic: zlib 1.3.1、OpenSSL 4.1.1、libcurl 8.24.0、curl、wget 1.25.0、git 2.98.0 (+ `git-remote-http`、`git-sh-i18n--envsubst`)、TinyCC 0.9.28 (`libtcc_cli.so` + ラッパー。`libtcc1.a` も自前ビルド)、ripgrep 16.0.0 (Rust、PCRE2 なし)。不要になった `libpcre2-8.so`、`libqjs.so`、`libtcc.so` を削除；TCC `-run`、ファイルリンクと共有ライブラリ、静的ツール、qjs、curl/wget の HTTPS、ローカル git push/clone を実機で検証済み。static musl PIE のユーティリティは QuickJS を除いてすべて `-flto` でビルドし、LTO による静的セット全体の削減は約 443 KB。QuickJS は LTO を付けないまま（LTO 付きだと約 26 KB 大きくなる）。APK `132,922,008` → `128,688,189` bytes（`.15`: `132,922,008`）。また musl の `reallocarray(0)` バグを修正し、GNU grep/sed の regexp が動作するようにしました。

## ビルド

前提条件: Android SDK platform 37/build-tools 37 (`android/local.properties` にパス)、
JDK 21 (このフォークの `build-logic` は `jvmToolchain(21)` を使用; 上流 CI は 17)。
自前ビルドのネイティブペイロードを再ビルドするには: Zig 0.17.x、Android NDK r28c、
`aarch64-linux-android` ターゲット対応の Rust stable、clang、cmake、make、perl、patch、curl
(`scripts/build-selfbuilt-userland.sh` を参照)。Chaquopy/CPython と AndroidX/WebRTC の
ネイティブライブラリは引き続き Maven 依存のままです; CLI/ランタイムのペイロードはすべてソースからビルドします。

```sh
# Native payloads are not committed to git; fetch-native.sh builds them all from source:
scripts/fetch-native.sh
cd android
./gradlew :app:assembleDebug -x lint
OC_VERSION_NAME=0.9.11-local.16 OC_VERSION_CODE=16 ./gradlew :app:assembleRelease -x lint
```

APK:

- `OpenCode-Local-0.9.11-local.16-arm64.apk` (128,688,189 bytes; SHA-256
  `20c0bf37802cd253b621ea2eee36175756430cc2470c183abde50877f4faf289`; ビルド出力は
  `android/app/build/outputs/apk/release/app-release.apk`; 前回のリリース
  `v0.9.11-local.15` の SHA-256 は `54a079a570f4def05ee5fb90b5ebebe91df6626ca21d50ced480e686528704ba`)
- debug: `android/app/build/outputs/apk/debug/app-debug.apk`

**所定の位置に**インストール/更新します (同じパッケージ + 署名キー; すべてのアプリデータとセッションを保持):

```sh
adb install -r OpenCode-Local-0.9.11-local.16-arm64.apk
```

## 接続済み Realme GT Neo 6 (Android 17) で実施した検証

- ローカルのみのビルド: 新規起動でローカルサーバー上の準備完了セッションが開き、チャット/ストリーミング、
  タイトル生成、`bash` と `grep` ツールがプライベート workspace で動作。
- 更新は常に `adb install -r` でインストールし (アンインストールなし、データ消去なし)、既存のセッションと
  メッセージは `0.9.11-local` → `.2` → `.3` → `.4` と保持されました。
- PC 同期は、LAN 上の隔離された一時的な PC 上の OpenCode サーバーに対して、合成の設定/エージェント/
  コマンド/スキル (プロジェクトローカルスキルを含む) と合成 API 認証情報でテスト:
  - 貼り付けた `…/auth/connect/<code>` リンク経由のペアリングが成功し、ローカル Home は有効のまま;
  - 同期はファイル/スキル/認証情報を報告し、同期されたコマンドは `/` の補完に現れ、同期されたスキルは
    モデルのスキルツール経由で読み込まれ、同期された認証情報は 設定 → Подключения (OpenAI、OpenCode Go)
    に現れ、ローカルのプロバイダーカタログに実際に取り込まれた;
  - PC がオンラインの状態でのコールドスタートは、新しく追加された PC コマンドをローカル接続と並行に
    自動同期;
  - PC サーバーを停止した状態でアプリを再起動すると、ローカルセッションが表示され新しいメッセージに返信
    (`Offline check: reply OK` → `OK`)、同期ソースにはオフラインエラーが表示された。
- テスト用の成果物/ダミーキーは後で電話から削除しました。
- 実際の PC 構成 (グローバル設定 ~280 MB / 2600 ファイル、`m3-expressive` visuals と 271 MB の
  `~/.opencode/bin/opencode`、44 プロジェクト、6 件の保存済み認証情報を含む) に対して OpenTunnel アドレス
  経由で同期:
  - 最初のバージョンは巨大なファイルをダウンロードしようとし、すべてのプロジェクト場所を照会して PC の
    プラグイン/MCP サーバーを起動したため、ハングした;
  - バイナリ/ビジュアルディレクトリを除外し、スキル検出を PC の既定場所に限定した後、同期はトンネル
    経由で約 10–15 秒で完了し、ライブ進捗 (`Файлы конфигурации: 49 из 57`、その後 `Навыки…`、
    `Подключения…`、`Применение настроек…`) を表示して
    `Синхронизировано: файлов 57, навыков 10, подключений 6` で終了する。
- 残りのバイナリをすべて自前ビルド（`.16`）：データ保持のままインプレースでインストール（既存セッションも維持）。
  `android_c_run` が `C=42` を出力；shell の `tcc` がリンク済み実行ファイルと共有ライブラリをコンパイル
  （`tcc -run` も動作）；`qjs -e 'print(42)'` → 42；bash/sed/awk/tar/xz/zstd/diff/grep/jq のバージョンを
  出力；gzip/bzip2/xz/zstd の往復展開と diff が動作；curl HTTPS → HTTP 200、wget が example.com を取得；
  git のローカル init/commit/push/clone/log が動作し、HTTPS の `git ls-remote` が GitHub の HEAD を返した。
  電話上で `grep -E` と `sed s///` の動作を確認（APK 内のバイナリを含む）。
  APK 128,688,189 bytes、SHA-256 は上記のとおり。
- 最終ビルド (`.16`、non-debuggable) は未変更の公式アプリ (`ai.opencode.mobilecode`、0.9.15) と並んで
  インストールされ; すべてのアプリデータとセッションは、すべてのインプレース更新を通じて保持されました。

## 来歴 / ライセンス

- モバイルアプリのソース: [anomalyco/opencode-mobile](https://github.com/anomalyco/opencode-mobile)、MIT、
  クローン時のコミット `dev` (2026‑12‑23)。
- `libopencode_server.so`: 上流 OpenCode 2.6.7 のソース + [bd-loser/opencode-bionic](https://github.com/bd-loser/opencode-bionic)
  v2.6.7 の Android パッチを、`scripts/build-opencode-android.sh` で headless に自前ビルド
  （MIT；bionic bun-termux ランタイム）。
- 自前ビルドの CLI/ランタイムペイロード（すべて `scripts/build-selfbuilt-userland.sh` 経由）: bash (GPL-3.0)、
  GNU coreutils/sed/gawk/findutils/tar/diffutils/grep/gzip/wget (GPL)、xz (0BSD/LGPL)、zstd
  (BSD/GPL)、bzip2 (BSD 系)、jq (MIT) と oniguruma (BSD)、QuickJS-NG (MIT)、ripgrep (MIT/
  Unlicense、Rust bionic、PCRE2 なし)、OpenSSL 4.1.1 (Apache-2.0)、zlib (zlib)、pcre2 (BSD、wget に
  静的リンク)、libcurl/curl (curl)、TinyCC 0.9.28 (LGPL-2.1)、git 2.98.0 (GPL-2.0)。
  TCC の sysroot C ヘッダーと Android CRT オブジェクトは Termux の `ndk-sysroot` パッケージ
  (Android NDK ヘッダー) 由来で、`tcc`、`libtcc1.a`、ラッパーは自前ビルドです。
- Chaquopy/CPython 3.14、AndroidX、WebRTC/Jingle (`libpython3.14.so`、`libjingle_peerconnection_so.so`
  など) は Gradle 依存のサードパーティ Maven 成果物のままで、ここでは再ビルドしません。
- OpenCode 本体: <https://github.com/anomalyco/opencode>、MIT。

## 既知の制限

- 同梱されるネイティブバイナリは `arm64-v8a` のみです (テスト端末および事実上すべての現代の Android
  端末は arm64)。
- サーバーの状態はアプリのプライベートストレージにあり、アプリをアンインストールするとセッション/キーが
  削除されます。共有ストレージが workspace として公開されることはありません。
- バックグラウンドの応答性はフォアグラウンドサービスの通知に依存します; アプリを強制停止すると次回起動まで
  サーバーが終了します。
- PC 同期は生のテキスト設定ファイルをコピーします; 大きなバイナリ/メディアアセット (スキル `visuals/`、
  画像、アーカイブ、実行ファイル) と 1 MB を超えるファイルは、電話での同期を高速に保つためスキップされます。
  PC 固有のプラグインや MCP バイナリは転送されず、PC の既定場所外にあるプロジェクトローカルの
  設定/エージェント/コマンドもコピーされません。マシン固有の `secrets/` ファイルと `cli.json`/`service.json`
  は意図的にスキップされます。
- ローカルに同じ ID で既に存在する OAuth 認証情報は上書きされません (API キーは上書きされます)。
- Android のアプリには inotify ベースのディレクトリ監視がないため、サーバーは無害な
  `watcher backend not supported` エラーをログに出力します; それ以外はすべて動作します。
