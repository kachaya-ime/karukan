pub mod config;
pub mod ipc;

use ipc::*;
use jni::JNIEnv;
use jni::objects::{JClass, JObject, JString};
use jni::sys::{jboolean, jint};
use karukan_engine::{BracketStyle, PunctuationStyle, SlashStyle, Width};
use karukan_im::config::settings::CandidateWindow;
use karukan_im::config::Settings;
use karukan_im::core::engine::{EngineConfig, InputMethodEngine};
use karukan_im::core::keycode::{KeyEvent, KeyModifiers, Keysym};
use std::path::PathBuf;
use std::sync::Mutex;

pub struct EngineWrapper(pub InputMethodEngine);
unsafe impl Send for EngineWrapper {}

pub static ENGINE: Mutex<Option<EngineWrapper>> = Mutex::new(None);
pub static CURRENT_MODEL_PATH: Mutex<Option<String>> = Mutex::new(None);
pub static CURRENT_DICT_PATH: Mutex<Option<String>> = Mutex::new(None);

struct LogcatWriter;
impl std::io::Write for LogcatWriter {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        let msg = String::from_utf8_lossy(buf);
        #[cfg(target_os = "android")]
        {
            use std::ffi::CString;
            if let (Ok(tag), Ok(c_msg)) = (CString::new("KarukanNative"), CString::new(msg.trim_end())) {
                unsafe {
                    unsafe extern "C" {
                        fn __android_log_print(prio: i32, tag: *const std::os::raw::c_char, fmt: *const std::os::raw::c_char, ...) -> i32;
                    }
                    __android_log_print(3, tag.as_ptr(), c_msg.as_ptr());
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            eprint!("{}", msg);
        }
        Ok(buf.len())
    }
    fn flush(&mut self) -> std::io::Result<()> { Ok(()) }
}

fn init_native_logging() {
    let _ = tracing_subscriber::fmt()
        .with_writer(|| LogcatWriter)
        .with_ansi(false)
        .try_init();
}

fn engine_status(engine: &InputMethodEngine) -> (bool, String) {
    let is_empty = engine.state().is_empty();
    let preedit_text = engine
        .preedit()
        .map(|p| p.text().to_string())
        .unwrap_or_default();
    (is_empty, preedit_text)
}

fn report_progress(env: &mut JNIEnv, listener: &JObject, message: &str, percent: i32) {
    if listener.is_null() {
        return;
    }
    if let Ok(msg_jstring) = env.new_string(message) {
        let _ = env.call_method(
            listener,
            "onProgress",
            "(Ljava/lang/String;I)V",
            &[(&msg_jstring).into(), percent.into()],
        );
        let _ = env.delete_local_ref(JObject::from(msg_jstring));
    }
}

// -------------------------------------------------------------------------------------------------
// Region: Native Initialization & Dict Loading
// -------------------------------------------------------------------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeInit<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    model_path: JString<'a>,
) -> jboolean {
    init_native_logging();

    let path_str: String = match env.get_string(&model_path) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };

    tracing::info!("[KarukanNative] nativeInit called with model_path: {:?}", path_str);

    if let Ok(mut path_guard) = CURRENT_MODEL_PATH.lock() {
        *path_guard = Some(path_str.clone());
    }

    let mut settings = Settings::load_or_default();
    settings.display.candidate_window = CandidateWindow::Always;
    settings.conversion.n_threads = 4;
    settings.conversion.strategy = karukan_im::config::settings::StrategyMode::Main;

    if let Ok(dict_guard) = CURRENT_DICT_PATH.lock() {
        if let Some(ref d_path) = *dict_guard {
            settings.conversion.dict_path = Some(d_path.clone());
        }
    }

    if !path_str.is_empty() {
        let path_buf = PathBuf::from(&path_str);
        let clean_path = path_buf.to_string_lossy().replace('\\', "/");
        let model_name = path_buf
            .file_name()
            .and_then(|n| n.to_str())
            .unwrap_or("jinen-v2-small-Q8_0.gguf")
            .to_string();

        if let Ok(model_def) = serde_json::from_value(serde_json::Value::String(clean_path.clone())) {
            settings.models.insert(model_name.clone(), model_def);
            settings.conversion.model = model_name.clone();
            settings.conversion.light_model = model_name.clone();
            tracing::info!("[KarukanNative] Registered model '{}' -> {}", model_name, clean_path);
        } else {
            tracing::error!("[KarukanNative] Failed to parse ModelDef for path: {}", clean_path);
        }
    }

    let mut engine = InputMethodEngine::with_config(EngineConfig::from_settings(&settings));
    if let Err(e) = engine.init_from_settings(&settings) {
        tracing::error!("[KarukanNative] Failed to init InputMethodEngine: {e:#}");
        return 0;
    }

    let mut guard = ENGINE.lock().unwrap();
    *guard = Some(EngineWrapper(engine));
    1
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeLoadSystemDict<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    dict_path: JString<'a>,
    progress_listener: JObject<'a>,
) -> jboolean {
    let path_str: String = match env.get_string(&dict_path) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };

    report_progress(&mut env, &progress_listener, "システム辞書をロード中...", 50);

    let path_buf = PathBuf::from(&path_str);
    if !path_buf.exists() || !path_buf.is_file() {
        report_progress(&mut env, &progress_listener, "システム辞書ファイルが存在しません", 100);
        return 0;
    }

    if let Ok(mut path_guard) = CURRENT_DICT_PATH.lock() {
        *path_guard = Some(path_str.clone());
    }

    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        wrapper.0.init_system_dictionary(Some(&path_str));
        report_progress(&mut env, &progress_listener, "システム辞書のロード完了", 100);
        1
    } else {
        report_progress(&mut env, &progress_listener, "エンジンが初期化されていません", 100);
        0
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeLoadUserDicts<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    dict_dir_path: JString<'a>,
    progress_listener: JObject<'a>,
) -> jboolean {
    let dir_str: String = match env.get_string(&dict_dir_path) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };

    report_progress(&mut env, &progress_listener, "追加辞書ファイルを確認中...", 5);

    let dir_path = PathBuf::from(dir_str);
    if !dir_path.exists() || !dir_path.is_dir() {
        report_progress(&mut env, &progress_listener, "追加辞書ディレクトリが存在しません", 100);
        return 1;
    }

    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        wrapper.0.init_user_dictionaries();
        report_progress(&mut env, &progress_listener, "追加辞書データのロード完了", 100);
        1
    } else {
        report_progress(&mut env, &progress_listener, "エンジンが初期化されていません", 100);
        0
    }
}

// -------------------------------------------------------------------------------------------------
// Region: Native Engine Request & Key Dispatch (IPC)
// -------------------------------------------------------------------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeProcessRequest<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    request_json: JString<'a>,
) -> JObject<'a> {
    let req_str: String = match env.get_string(&request_json) {
        Ok(s) => s.into(),
        Err(_) => {
            let err_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Error").unwrap();
            let msg = env.new_string("Invalid request string").unwrap();
            return env.new_object(&err_class, "(Ljava/lang/String;)V", &[(&msg).into()]).unwrap();
        }
    };

    let req: IpcRequest = match serde_json::from_str(&req_str) {
        Ok(r) => r,
        Err(e) => {
            let res = IpcResponse::Error { message: e.to_string() };
            return to_kotlin_ipc_response(&mut env, &res).unwrap();
        }
    };

    let mut guard = ENGINE.lock().unwrap();
    let response = if let Some(ref mut wrapper) = *guard {
        let engine = &mut wrapper.0;
        match req {
            IpcRequest::Init => {
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
            IpcRequest::ProcessKey { .. } => {
                if let Some(event) = req.to_key_event() {
                    let result = engine.process_key(&event);
                    let (is_empty, preedit_text) = engine_status(engine);
                    IpcResponse::from_engine_result(result, is_empty, preedit_text)
                } else {
                    IpcResponse::Error { message: "Invalid key event".into() }
                }
            }
            IpcRequest::Commit => {
                let result = engine.commit_result();
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::from_engine_result(result, is_empty, preedit_text)
            }
            IpcRequest::Reset => {
                engine.reset();
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
            IpcRequest::SetSurroundingContext { left, right } => {
                engine.set_surrounding_context(&left, &right);
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
            IpcRequest::SaveLearning => {
                engine.save_learning();
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
            IpcRequest::ReloadSettings | IpcRequest::ReloadLearning => {
                engine.save_learning();
                let settings = Settings::load_or_default();
                let _ = engine.init_from_settings(&settings);
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
            IpcRequest::Shutdown => {
                engine.save_learning();
                engine.reset();
                let (is_empty, preedit_text) = engine_status(engine);
                IpcResponse::Ack { is_empty, preedit_text }
            }
        }
    } else {
        IpcResponse::Error { message: "Engine not initialized".into() }
    };

    to_kotlin_ipc_response(&mut env, &response).unwrap_or_else(|e| {
        let err_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Error").unwrap();
        let msg = env.new_string(format!("JNI conversion error: {e}")).unwrap();
        env.new_object(&err_class, "(Ljava/lang/String;)V", &[(&msg).into()]).unwrap()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeProcessKey<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    keysym: jint,
    shift: jboolean,
    ctrl: jboolean,
    alt: jboolean,
    super_key: jboolean,
    is_press: jboolean,
) -> JObject<'a> {
    let modifiers = KeyModifiers {
        shift_key: shift != 0,
        control_key: ctrl != 0,
        alt_key: alt != 0,
        super_key: super_key != 0,
    };
    let event = KeyEvent::new(Keysym(keysym as u32), modifiers, is_press != 0);

    tracing::info!(
        "[KarukanNative] nativeProcessKey: keysym=0x{:04x} ('{}') press={} shift={} ctrl={}",
        keysym,
        event.to_char().unwrap_or('?'),
        is_press != 0,
        shift != 0,
        ctrl != 0
    );

    let mut guard = ENGINE.lock().unwrap();
    let response = if let Some(ref mut wrapper) = *guard {
        let result = wrapper.0.process_key(&event);
        let (is_empty, preedit_text) = engine_status(&wrapper.0);
        tracing::info!(
            "[KarukanNative] nativeProcessKey -> consumed={} actions_len={} preedit='{}' model='{}'",
            result.consumed,
            result.actions.len(),
            preedit_text,
            wrapper.0.model_name()
        );
        IpcResponse::from_engine_result(result, is_empty, preedit_text)
    } else {
        tracing::error!("[KarukanNative] nativeProcessKey failed: Engine not initialized");
        IpcResponse::Error { message: "Engine not initialized".into() }
    };

    to_kotlin_ipc_response(&mut env, &response).unwrap_or_else(|e| {
        tracing::error!("[KarukanNative] nativeProcessKey JNI conversion error: {e}");
        let err_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Error").unwrap();
        let msg = env.new_string(format!("JNI conversion error: {e}")).unwrap();
        env.new_object(&err_class, "(Ljava/lang/String;)V", &[(&msg).into()]).unwrap()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeGetModelName<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    let mut guard = ENGINE.lock().unwrap();
    let name = if let Some(ref mut wrapper) = *guard {
        wrapper.0.model_name()
    } else {
        "not_initialized".to_string()
    };
    env.new_string(name).unwrap_or_else(|_| env.new_string("").unwrap())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeCommit<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JObject<'a> {
    let mut guard = ENGINE.lock().unwrap();
    let response = if let Some(ref mut wrapper) = *guard {
        let result = wrapper.0.commit_result();
        let (is_empty, preedit_text) = engine_status(&wrapper.0);
        IpcResponse::from_engine_result(result, is_empty, preedit_text)
    } else {
        IpcResponse::Error { message: "Engine not initialized".into() }
    };

    to_kotlin_ipc_response(&mut env, &response).unwrap_or_else(|e| {
        tracing::error!("[KarukanNative] nativeCommit JNI conversion error: {e}");
        let err_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Error").unwrap();
        let msg = env.new_string(format!("JNI conversion error: {e}")).unwrap();
        env.new_object(&err_class, "(Ljava/lang/String;)V", &[(&msg).into()]).unwrap()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeResetEngine<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        wrapper.0.reset();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeSetSurroundingContext<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    left: JString<'a>,
    right: JString<'a>,
) {
    let left_str: String = env.get_string(&left).map(|s| s.into()).unwrap_or_default();
    let right_str: String = env.get_string(&right).map(|s| s.into()).unwrap_or_default();

    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        wrapper.0.set_surrounding_context(&left_str, &right_str);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeSaveLearning<'a>(
    _env: JNIEnv<'a>,
    _class: JClass<'a>,
) {
    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        wrapper.0.save_learning();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeUpdateEngineConfig<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    n_threads: jni::sys::jint,
    strategy: JString<'a>,
    max_latency_ms: jni::sys::jint,
    chunk_chars: jni::sys::jint,
    chunk_symbols: jni::sys::jint,
    chunk_digits: jni::sys::jint,
    chunk_alphabets: jni::sys::jint,
    beam_width: jni::sys::jint,
    beam_chars: jni::sys::jint,
    persona: JString<'a>,
    context_chars: jni::sys::jint,
    use_context: jboolean,
    punctuation: JString<'a>,
    bracket: JString<'a>,
    slash: JString<'a>,
    _space: JString<'a>,
    kana_symbol_width: JString<'a>,
    ascii_symbol_width: JString<'a>,
    digit_width: JString<'a>,
    max_learning_entries: jni::sys::jint,
    max_learning_surface_chars: jni::sys::jint,
    is_learning_enabled: jboolean,
    is_date_conversion_enabled: jboolean,
) {
    let mut guard = ENGINE.lock().unwrap();
    if let Some(ref mut wrapper) = *guard {
        let engine = &mut wrapper.0;

        let strat_str: String = env
            .get_string(&strategy)
            .map(|s| s.into())
            .unwrap_or_else(|_| "main".to_string());
        let persona_str: String = env
            .get_string(&persona)
            .map(|s| s.into())
            .unwrap_or_default();
        let p_str: String = env.get_string(&punctuation).map(|s| s.into()).unwrap_or_default();
        let b_str: String = env.get_string(&bracket).map(|s| s.into()).unwrap_or_default();
        let sl_str: String = env.get_string(&slash).map(|s| s.into()).unwrap_or_default();
        let kw_str: String = env.get_string(&kana_symbol_width).map(|s| s.into()).unwrap_or_default();
        let aw_str: String = env.get_string(&ascii_symbol_width).map(|s| s.into()).unwrap_or_default();
        let dw_str: String = env.get_string(&digit_width).map(|s| s.into()).unwrap_or_default();

        let mut settings = Settings::load_or_default();
        settings.display.candidate_window = CandidateWindow::Always;
        settings.conversion.n_threads = if n_threads > 0 { n_threads as u32 } else { 4 };

        if let Ok(dict_guard) = CURRENT_DICT_PATH.lock() {
            if let Some(ref d_path) = *dict_guard {
                settings.conversion.dict_path = Some(d_path.clone());
            }
        }

        if let Ok(path_guard) = CURRENT_MODEL_PATH.lock() {
            if let Some(ref path_str) = *path_guard {
                if !path_str.is_empty() {
                    let path_buf = PathBuf::from(path_str);
                    let clean_path = path_buf.to_string_lossy().replace('\\', "/");
                    let model_name = path_buf
                        .file_name()
                        .and_then(|n| n.to_str())
                        .unwrap_or("jinen-v2-small-Q8_0.gguf")
                        .to_string();

                    if let Ok(model_def) = serde_json::from_value(serde_json::Value::String(clean_path)) {
                        settings.models.insert(model_name.clone(), model_def);
                        settings.conversion.model = model_name.clone();
                        settings.conversion.light_model = model_name;
                    }
                }
            }
        }

        settings.conversion.strategy = match strat_str.as_str() {
            "light" => karukan_im::config::settings::StrategyMode::Light,
            "adaptive" => karukan_im::config::settings::StrategyMode::Adaptive,
            _ => karukan_im::config::settings::StrategyMode::Main,
        };
        settings.conversion.max_latency_ms = max_latency_ms as u64;
        settings.conversion.chunk_chars = chunk_chars as usize;
        settings.conversion.chunk_symbols = chunk_symbols as usize;
        settings.conversion.chunk_digits = chunk_digits as usize;
        settings.conversion.chunk_alphabets = chunk_alphabets as usize;
        settings.conversion.beam_width = beam_width as usize;
        settings.conversion.beam_chars = beam_chars as usize;
        settings.conversion.persona = persona_str;
        settings.conversion.use_context = use_context != 0;
        settings.conversion.context_chars = if use_context != 0 { context_chars as usize } else { 0 };

        settings.learning.enabled = is_learning_enabled != 0;
        if max_learning_entries > 0 {
            settings.learning.max_entries = max_learning_entries as usize;
        }
        if max_learning_surface_chars > 0 {
            settings.learning.max_surface_chars = max_learning_surface_chars as usize;
        }

        settings.symbol.punctuation = match p_str.as_str() {
            "comma_period" => PunctuationStyle::CommaPeriod,
            _ => PunctuationStyle::KutenTouten,
        };
        settings.symbol.bracket = match b_str.as_str() {
            "square" => BracketStyle::Square,
            _ => BracketStyle::Corner,
        };
        settings.symbol.slash = match sl_str.as_str() {
            "slash" => SlashStyle::Slash,
            _ => SlashStyle::MiddleDot,
        };

        let parse_width = |s: &str| match s {
            "half" => Width::Half,
            _ => Width::Full,
        };
        settings.width.kana_symbol = parse_width(&kw_str);
        settings.width.ascii_symbol = parse_width(&aw_str);
        settings.width.digit = parse_width(&dw_str);

        if is_date_conversion_enabled == 0 {
            settings.date.phrases.clear();
        }

        let _ = engine.init_from_settings(&settings);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_kachaya_karukan_KarukanEngine_nativeSetDateConfigJson<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    date_config_json: JString<'a>,
) {
    let json_str: String = env
        .get_string(&date_config_json)
        .map(|s| s.into())
        .unwrap_or_default();
    if json_str.is_empty() { return; }
    if let Ok(date_cfg) = serde_json::from_str(&json_str) {
        let mut guard = ENGINE.lock().unwrap();
        if let Some(ref mut wrapper) = *guard {
            let mut settings = Settings::load_or_default();
            settings.date = date_cfg;
            let _ = wrapper.0.init_from_settings(&settings);
        }
    }
}
