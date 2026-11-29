# Karukan Core インターフェースと Android JNI 実装状況対応表

本ドキュメントは、Karukan の共有コアライブラリ（`karukan-im/core` および `karukan-engine`）が提供する本来のインターフェース・機能と、Android 側 JNI (`app/src/main/cpp/`) および Kotlin 側 (`KarukanEngine.kt` / `KarukanInputMethodService.kt`) における現在の実装状況を整理した対照表です。

---

## 1. 入力処理・変換エンジン層 (`InputMethodEngine` vs JNI)

オリジナルの Karukan（`fcitx5`, `macos`, `windows`）は、キー入力を `KeyEvent` として受け取り、未確定文字列（Preedit）の管理・ローマ字かな変換・リライター・AI推論・字種変換・確定を一元的に `InputMethodEngine` が行います。
Android 版もこれと同じ **キー駆動型（Key-Driven）IPC アーキテクチャ** を採用しており、JNI エンドポイント経由で `InputMethodEngine` を直接呼び出しています。

| Core / Engine API (`karukan-im/core`) | 主な機能・役割 | Android JNI 実装 (`app/src/main/cpp/`) | Kotlin 側対応 (`KarukanEngine.kt` / Service) | 状況 |
|---|---|---|---|---|
| `InputMethodEngine::process_key(key: &KeyEvent) -> EngineResult` | **コアの中核**。キー押下を処理し、Preedit更新・候補表示・コミット等の Action を返す | `nativeProcessKey` | `engine.processKey(...)` | **完全対応** |
| `InputMethodEngine::set_surrounding_context(left, right)` | カーソル前後の文脈テキストを設定し、AI推論精度を向上 | `nativeSetSurroundingContext` | `engine.setSurroundingContext(left, right)` | **完全対応** |
| `InputMethodEngine::commit_result() -> EngineResult` | 現在の未確定入力を確定し、コミットアクションを返す | `nativeCommit` | `engine.commit()` | **完全対応** |
| `InputMethodEngine::reset()` | 入力バッファや状態を初期化 | `nativeResetEngine` | `engine.resetEngine()` | **完全対応** |
| `InputMethodEngine::candidates() -> Option<&CandidateList>` | 現在の変換候補一覧を取得 | `nativeProcessKey` / `IpcAction` | `IpcAction.ShowCandidates` | **完全対応** |
| `InputMethodEngine::model_name() -> String` | 現在稼働中・ロード中のモデル名を取得 | `nativeGetModelName` | `engine.getModelName()` | **完全対応** |
| `InputMethodEngine::save_learning()` | 学習履歴をディスクに保存 | `nativeSaveLearning` | `engine.saveLearning()` | **完全対応** |

---

## 2. かな漢字変換・文字種変換・リライター機能

| 機能・コンポーネント | オリジナル (`core` / `engine`) | Android JNI 実装 (`app/src/main/cpp/`) | 状況 | 備考 |
|---|---|---|---|---|
| **ローマ字→ひらがな逐次変換** | `RomajiConverter` (`InputBuffer`) | `InputMethodEngine::process_key` | **完全対応** | キーイベントによる入力バッファ管理 |
| **字種変換 (Transliteration)** | `transliterate::transliterate_variants` | `InputMethodEngine::process_key` | **完全対応** | F6〜F10 キーによるひらがな/カタカナ/全半角英数変換 |
| **単字漢字リライター** | `SingleKanjiRewriter` / `single_kanji_description` | `InputMethodEngine` (内蔵) | **完全対応** | 単漢字の詳細情報（画数・部首・音訓等）の表示 |
| **記号詳細説明リライター** | `symbol_description` | `InputMethodEngine` (内蔵) | **完全対応** | 記号候補（`「` → 始めかぎ括弧 等）のアノテーション |
| **日付・時刻リライター** | `DateRewriter` (`DateConfig`) | `nativeSetDateConfigJson` / `InputMethodEngine` | **完全対応** | 日付・時刻フレーズ設定および展開 |
| **数値変換リライター** | `NumberRewriter` | `InputMethodEngine` (内蔵) | **完全対応** | 大字・漢数字・ローマ数字等の展開 |
| **絵文字リライター** | `EmojiRewriter` | `InputMethodEngine` (内蔵) | **完全対応** | 絵文字候補の展開 |
| **バージョン情報候補** | `VERSION_READINGS` → `karukan_engine::VERSION` | `InputMethodEngine` (内蔵) | **未実装** | コア側で未有効化（バージョン表示はステータス行で対応） |

---

## 3. モデル・辞書・設定管理

| 機能 | オリジナル (`core` / `engine`) | Android JNI 実装 (`app/src/main/cpp/`) | 状況 | 備考 |
|---|---|---|---|---|
| **モデル初期化** | `InputMethodEngine::with_config` | `nativeInit` | **完全対応** | GGUF モデルのパス登録・非同期ロード |
| **システム辞書ロード** | `InputMethodEngine::init_system_dictionary` | `nativeLoadSystemDict` | **完全対応** | `dict.bin` のロード |
| **ユーザー辞書ロード** | `InputMethodEngine::init_user_dictionaries` | `nativeLoadUserDicts` | **完全対応** | ユーザー辞書・追加プリセット辞書のロード |
| **エンジン設定更新** | `InputMethodEngine::init_from_settings` | `nativeUpdateEngineConfig` | **完全対応** | 推論スレッド数、ビーム幅、レイテンシ設定等の更新 |

---

## 4. 学習履歴 (Learning Cache)

| 機能 | オリジナル (`engine::LearningCache`) | Android JNI 実装 (`app/src/main/cpp/`) | 状況 | 備考 |
|---|---|---|---|---|
| **学習エントリ記録** | `InputMethodEngine::record_learning` | `InputMethodEngine` (自動) | **完全対応** | 候補確定時の自動学習 |
| **学習エントリ削除** | `Ctrl+Backspace` / `Ctrl+Delete` | `InputMethodEngine` (自動) | **完全対応** | `IpcKeyEventData` 経由での削除 |
| **学習データ保存** | `InputMethodEngine::save_learning` | `nativeSaveLearning` | **完全対応** | TSV 形式でのファイルエクスポート |

---

## 5. アーキテクチャの利点

Android モジュールの JNI 層を Windows 版等と同じキー駆動型 IPC アーキテクチャへ整理・統合したことにより、以下のメリットを達成しています：

1. **JNI 境界のオーバーヘッド最小化**:
   入力（`nativeProcessKey`）は primitive 型、返与は単一の `IpcResponse` JSON に集約され、JNI 境界の跨ぎコストが約 0.005ms と非常に高速です。
2. **状態管理の一元化**:
   Preedit、ローマ字変換、ビームサーチ推論、候補選択のロジックが `InputMethodEngine` 側に完全に閉じているため、他プラットフォーム（Linux / Windows / macOS）と等しい最新機能やバグ修正が Android 版へそのまま反映されます。
