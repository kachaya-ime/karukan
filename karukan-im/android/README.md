# karukan-im (Android)

Android 向け Karukan IME フロントエンドモジュールです。  
`karukan-engine` (Rust) を JNI (`libkarukan_android.so`) 経由で呼び出し、オンデバイスで動作する言語モデルを用いたかな漢字変換機能を提供します。

## ドキュメント

- [アーキテクチャ設計書 (DESIGN.md)](DESIGN.md) - 全体設計、レイヤー構成、データフロー、スレッドモデル、およびメモリ管理
- [機能・インターフェース仕様書 (SPECIFICATION.md)](SPECIFICATION.md) - 入力方式、変換・推論、学習・辞書、および JNI インターフェース一覧
- [実装仕様・キーバインド詳細 (IMPLEMENTATION.md)](IMPLEMENTATION.md) - 物理キーボードショートカット、他プラットフォーム比較、および手書き認識（Graffiti）エンジン詳細
- [ユーザーマニュアル (MANUAL.md)](MANUAL.md) - 各種キーボードレイアウト、設定、辞書管理、AIペルソナ、バックアップ・復元の手順

## 機能仕様

- **入力インターフェース**:
  - QWERTY ソフトウェアキーボード（ローマ字入力対応、ワンタップ記号切替）
  - タブレットレイアウト（フルキーボード型）
  - ビルトインキーボード（内蔵物理キーボード向け記号補助レイアウト）
  - *(※上記標準グリッドレイアウトは `JsonKeyboardLayoutParser` により `assets/layouts/*.json` から動的構築)*
  - ニコタッチ入力（12キー配列、通常・数字専用モード）
  - グラフィティ手書き入力（Palm OS Graffiti unistroke 手書き認識・テンプレートマッチング）
  - 絵文字・記号パレット (`EmojiPaletteController`, ViewPager2 によるカテゴリ別グリッド描画)
  - 物理キーボード / エミュレータからの KeyEvent (`onKeyDown` / ショートカット) サポート
- **変換処理**:
  - ローマ字→ひらがな変換 (`RomajiConverter`)
  - GGUF モデルによるビームサーチ推論 (`KanaKanjiConverter`)
  - クエリキャンセル (`cancelQuery`)
  - 候補バーおよびフローティング候補表示、全画面多段展開表示
- **辞書・学習・拡張機能**:
  - システム辞書 (`dict.bin`)、追加プリセット辞書、ユーザー辞書の管理
  - 選択候補の学習履歴記録および学習削除 (`Ctrl+Backspace` / `Ctrl+Delete`)
  - 学習データの TSV 形式によるバックアップ・復元
  - AIペルソナ管理 (`PersonaListActivity`)、日付・時刻フレーズ設定 (`DatePhraseListActivity`)、キーショートカット自由カスタマイズ (`KeyShortcutListActivity`)
- **システム対応**:
  - Android 15 (API レベル 35 / compileSdk 37) Edge-to-Edge 仕様に準拠 (`WindowInsetsCompat` によるシステムバー領域のインセット調整)
- **設定およびライセンス表示**:
  - 設定画面 (`SettingsActivity` / `PreferenceFragmentCompat`)
  - アセットから読み込むサードパーティライセンス (`THIRD_PARTY_LICENSES`) および MIT / Apache 2.0 ライセンス表示

## ビルドタスク (Gradle Tasks)

`app/build.gradle.kts` にて以下の自動ビルドタスクが実行されます。

- **`downloadAssets`**: HuggingFace から GGUF モデル (`jinen-v2-xsmall-Q8_0.gguf`) および `tokenizer.json` を取得
- **`downloadDict`**: 公式システム辞書アーカイブ (`dict.tgz`) を取得・展開
- **`copyUserDicts`**: ユーザー辞書領域の初期化
- **`generateEmojiList`**: `unicode.org` から `emoji-test.txt` を取得・処理し、カテゴリ別絵文字リスト (`emoji_categories.txt`) を生成
- **`copyLegalInfo`**: リポジトリルートからライセンスファイルを `src/main/assets/legal/` に同期
- **`buildRust`**: NDK を利用した Rust コード (`src/lib.rs`) の自動クロスコンパイル

## ディレクトリ構成

```text
android/
├── app/                      # Android アプリケーションモジュール (Kotlin & C++/Rust)
│   ├── src/main/java/        # IME サービス、エンジンブリッジ、設定アクティビティ、キーボードUI・手書き認識
│   ├── src/main/cpp/         # JNI ブリッジ用 Rust ソースコード (lib.rs, ipc.rs, config.rs, Cargo.toml)
│   ├── src/main/res/         # レイアウト XML、Preference XML、各種リソース
│   └── build.gradle.kts      # モジュールレベル Gradle ビルドスクリプト
├── build.ps1                 # Rust NDK クロスコンパイル用 PowerShell スクリプト
└── .gitignore                # モジュール専用 Git 除外設定
```

## ビルド環境および必要なツール (Build Prerequisites & Tools)

本プロジェクトのビルド（Kotlin フロントエンドおよび Rust ネイティブ JNI ライブラリのクロスコンパイル）には、以下のツール群が必要です。

### 1. 必須ツール一覧
- **JDK (Java Development Kit)**: JDK 17 以上（または Android Studio 同梱の OpenJDK）
- **Rust Toolchain**:
  - **`rustc`**: Rust コンパイラ (1.75 以上推奨)
  - **`cargo`**: Rust パッケージマネージャー & ビルドツール
  - **`rustup`**: Rust ツールチェーンおよびターゲット管理ツール
  - **ARM64 ターゲット (`aarch64-linux-android`)**: Android 向け NDK クロスコンパイルターゲット
    ```powershell
    rustup target add aarch64-linux-android
    ```
- **Android SDK & ツール群**:
  - **Android SDK**: API レベル 35 以上 (compileSdk / targetSdk 37)
  - **Android NDK**: NDK r25 以上推奨（環境変数 `ANDROID_NDK_HOME` または `ANDROID_NDK_ROOT` の設定）
  - **Platform-tools (`adb`)**: 実機・エミュレータへの APK インストール用
- **シェルスプリクト環境**:
  - **PowerShell 5.1+** (Windows 環境): `build.ps1` スクリプト経由での Cargo クロスコンパイル実行用
  - **bash / zsh** (Linux / macOS 環境): Gradle スクリプト実行用
- **Git**: ソースコードおよびサードパーティライセンスアセット管理

---

### Windows でのビルド手順

#### 1. PowerShell / CMD でのコマンドラインビルド

1. モジュールディレクトリへ移動:
   ```powershell
   cd karukan-im/android
   ```

2. (任意) Rust JNI ライブラリ単体のクロスコンパイルテスト (`cargo` / `build.ps1` の動作確認):
   ```powershell
   powershell.exe -ExecutionPolicy Bypass -File .\build.ps1
   ```

3. デバッグ用 APK のビルド (`buildRust` タスクにより `cargo` クロスコンパイルおよび Gradle ビルドが自動実行されます):
   ```powershell
   .\gradlew.bat assembleDebug
   ```

4. 接続中の実機 / エミュレータへのインストール:
   ```powershell
   .\gradlew.bat installDebug
   ```

#### 2. Android Studio (Windows) でのビルド

1. Android Studio を起動し、`karukan-im/android` ディレクトリを Gradle プロジェクトとして開きます。
2. SDK Manager から **Android SDK 35/37** および **Android NDK** がインストールされていることを確認します。
3. 端末またはエミュレータを選択し、`Run 'app'` (`Shift + F10`) を実行します。Gradle ビルド時に `buildRust` タスクが自動実行され、`build.ps1` を通じて Rust ライブラリのビルドと APK の生成・インストールが行われます。

---

### Linux / macOS でのビルド手順

1. モジュールディレクトリへ移動:
   ```bash
   cd karukan-im/android
   ```

2. デバッグ用 APK のビルド:
   ```bash
   ./gradlew assembleDebug
   ```

3. ターゲット端末へのインストール:
   ```bash
   ./gradlew installDebug
   ```

## ライセンス

本 Android アプリモジュール（フロントエンド・UI）は、オリジナルプロジェクト（Karukan）のライセンス規定およびデュアルライセンスに準拠します。

- **Karukan (本体・エンジン)**: Copyright (c) togatoga, MIT License / Apache License 2.0 (デュアルライセンス)
- **Karukan IME (Android フロントエンド・UI・インテグレーション)**: Copyright (c) kachaya, MIT License / Apache License 2.0 (デュアルライセンス)
- **サードパーティデータ・素材**:
  - Mozc 由来の辞書データ・記号ルールに関する著作権表記については `THIRD_PARTY_LICENSES` を参照してください。
  - **ニコタッチ方式 (Niko Touch)**: パナソニック株式会社の携帯電話等で採用されていた「ニコタッチ」入力方式に基づくレイアウト・マッピング仕様を採用しています（詳細は `THIRD_PARTY_LICENSES` を参照）。
  - **グラフィティ手書き入力 (Graffiti)**: Palm OS の Graffiti (unistroke) 手書き認識仕様に基づいています。
  - **商標について**: 「Palm」「Palm V」「Graffiti®」および「Graffiti® for Android™」は、該当する権利者（株式会社ACCESS等）の商標または登録商標です。
  - **アプリアイコン (Android Robot)**: Android ロボットは、Google が作成および提供している作品から複製または変更したものであり、クリエイティブ・コモンズ 3.0 表示ライセンス (CC BY 3.0) に記載された条件に従って使用しています。

## 免責事項

Palm、Palm OS、および Graffiti はそれぞれの権利者に帰属する
商標または登録商標です。

本アプリは Palm、PalmSource、ACCESS の公式製品ではありません。
本アプリは独自実装であり、これらの企業との提携・認証・承認を
受けているものではありません。

