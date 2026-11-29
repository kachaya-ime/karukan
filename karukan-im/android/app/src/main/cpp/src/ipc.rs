use jni::JNIEnv;
use jni::objects::{JObject, JValue};
use karukan_im::core::engine::{EngineAction, EngineResult};
use karukan_im::core::keycode::{KeyEvent, KeyModifiers, Keysym};
use karukan_im::core::preedit::AttributeType;
use serde::{Deserialize, Serialize};

/// IPC request sent from Kotlin frontend (`KarukanEngine.kt`) to native engine.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum IpcRequest {
    /// Ensure the engine is initialized.
    Init,
    /// Process a key event and return the resulting UI actions.
    ProcessKey {
        keysym: u32,
        modifiers: IpcKeyModifiers,
        is_press: bool,
    },
    /// Commit any active composition and return cleanup/commit actions.
    Commit,
    /// Reset the engine state to `Empty`.
    Reset,
    /// Update surrounding text context around the cursor.
    SetSurroundingContext {
        left: String,
        right: String,
    },
    /// Persist any dirty learning cache entries to disk.
    SaveLearning,
    /// Reload settings and learning cache in the engine.
    ReloadSettings,
    /// Reload learning cache from disk.
    ReloadLearning,
    /// Shutdown/reset the engine.
    Shutdown,
}

impl IpcRequest {
    pub fn from_key_event(event: &KeyEvent) -> Self {
        Self::ProcessKey {
            keysym: event.keysym.0,
            modifiers: IpcKeyModifiers::from(event.modifiers),
            is_press: event.is_press,
        }
    }

    pub fn to_key_event(&self) -> Option<KeyEvent> {
        match self {
            Self::ProcessKey {
                keysym,
                modifiers,
                is_press,
            } => Some(KeyEvent::new(
                Keysym(*keysym),
                KeyModifiers::from(*modifiers),
                *is_press,
            )),
            _ => None,
        }
    }
}

/// IPC response returned from native engine to Kotlin.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum IpcResponse {
    /// Acknowledge request without payload.
    Ack {
        is_empty: bool,
        preedit_text: String,
    },
    /// Result of `ProcessKey` or `Commit`.
    EngineResult {
        consumed: bool,
        actions: Vec<IpcAction>,
        is_empty: bool,
        preedit_text: String,
    },
    /// Error message if a request failed.
    Error {
        message: String,
    },
}

impl IpcResponse {
    pub fn from_engine_result(result: EngineResult, is_empty: bool, preedit_text: String) -> Self {
        Self::EngineResult {
            consumed: result.consumed,
            actions: result.actions.into_iter().map(Into::into).collect(),
            is_empty,
            preedit_text,
        }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct IpcKeyModifiers {
    pub shift_key: bool,
    pub control_key: bool,
    pub alt_key: bool,
    pub super_key: bool,
}

impl From<KeyModifiers> for IpcKeyModifiers {
    fn from(m: KeyModifiers) -> Self {
        Self {
            shift_key: m.shift_key,
            control_key: m.control_key,
            alt_key: m.alt_key,
            super_key: m.super_key,
        }
    }
}

impl From<IpcKeyModifiers> for KeyModifiers {
    fn from(m: IpcKeyModifiers) -> Self {
        Self {
            shift_key: m.shift_key,
            control_key: m.control_key,
            alt_key: m.alt_key,
            super_key: m.super_key,
        }
    }
}

/// Serializable mirror of [`EngineAction`].
#[derive(Debug, Clone, Serialize, Deserialize)]
pub enum IpcAction {
    UpdatePreedit {
        text: String,
        caret: usize,
        attributes: Vec<IpcPreeditAttribute>,
    },
    ShowCandidates {
        candidates: Vec<IpcCandidate>,
        cursor: usize,
    },
    HideCandidates,
    Commit(String),
    UpdateAuxText(String),
    HideAuxText,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum IpcAttributeType {
    Underline,
    UnderlineDouble,
    Highlight,
    Reverse,
}

impl From<AttributeType> for IpcAttributeType {
    fn from(t: AttributeType) -> Self {
        match t {
            AttributeType::Underline => Self::Underline,
            AttributeType::UnderlineDouble => Self::UnderlineDouble,
            AttributeType::Highlight => Self::Highlight,
            AttributeType::Reverse => Self::Reverse,
        }
    }
}

impl From<IpcAttributeType> for AttributeType {
    fn from(t: IpcAttributeType) -> Self {
        match t {
            IpcAttributeType::Underline => Self::Underline,
            IpcAttributeType::UnderlineDouble => Self::UnderlineDouble,
            IpcAttributeType::Highlight => Self::Highlight,
            IpcAttributeType::Reverse => Self::Reverse,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct IpcPreeditAttribute {
    pub start: usize,
    pub end: usize,
    pub attr_type: IpcAttributeType,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct IpcCandidate {
    pub text: String,
    pub reading: Option<String>,
    pub description: Option<String>,
}

impl From<EngineAction> for IpcAction {
    fn from(action: EngineAction) -> Self {
        match action {
            EngineAction::UpdatePreedit(preedit) => Self::UpdatePreedit {
                text: preedit.text().to_string(),
                caret: preedit.caret(),
                attributes: preedit
                    .attributes()
                    .iter()
                    .map(|a| IpcPreeditAttribute {
                        start: a.start,
                        end: a.end,
                        attr_type: a.attr_type.into(),
                    })
                    .collect(),
            },
            EngineAction::ShowCandidates(list) => Self::ShowCandidates {
                candidates: list
                    .candidates()
                    .iter()
                    .map(|c| IpcCandidate {
                        text: c.text.clone(),
                        reading: c.reading.clone(),
                        description: c.description.clone(),
                    })
                    .collect(),
                cursor: list.cursor(),
            },
            EngineAction::HideCandidates => Self::HideCandidates,
            EngineAction::Commit(text) => Self::Commit(text),
            EngineAction::UpdateAuxText(text) => Self::UpdateAuxText(text),
            EngineAction::HideAuxText => Self::HideAuxText,
        }
    }
}

pub fn to_kotlin_ipc_response<'a>(
    env: &mut JNIEnv<'a>,
    res: &IpcResponse,
) -> Result<JObject<'a>, jni::errors::Error> {
    match res {
        IpcResponse::Ack { is_empty, preedit_text } => {
            let ack_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Ack")?;
            let preedit_jstr = env.new_string(preedit_text)?;
            env.new_object(
                &ack_class,
                "(ZLjava/lang/String;)V",
                &[(*is_empty).into(), (&preedit_jstr).into()],
            )
        }
        IpcResponse::Error { message } => {
            let err_class = env.find_class("io/github/kachaya/karukan/IpcResponse$Error")?;
            let msg_jstr = env.new_string(message)?;
            env.new_object(
                &err_class,
                "(Ljava/lang/String;)V",
                &[(&msg_jstr).into()],
            )
        }
        IpcResponse::EngineResult { consumed, actions, is_empty, preedit_text } => {
            let array_list_class = env.find_class("java/util/ArrayList")?;
            let actions_list = env.new_object(&array_list_class, "()V", &[])?;

            for action in actions {
                let action_obj = to_kotlin_ipc_action(env, action)?;
                env.call_method(
                    &actions_list,
                    "add",
                    "(Ljava/lang/Object;)Z",
                    &[JValue::Object(&action_obj)],
                )?;
            }

            let preedit_jstr = env.new_string(preedit_text)?;
            let res_class = env.find_class("io/github/kachaya/karukan/IpcResponse$EngineResult")?;
            env.new_object(
                &res_class,
                "(ZLjava/util/List;ZLjava/lang/String;)V",
                &[
                    (*consumed).into(),
                    (&actions_list).into(),
                    (*is_empty).into(),
                    (&preedit_jstr).into(),
                ],
            )
        }
    }
}

pub fn to_kotlin_ipc_action<'a>(
    env: &mut JNIEnv<'a>,
    action: &IpcAction,
) -> Result<JObject<'a>, jni::errors::Error> {
    match action {
        IpcAction::UpdatePreedit { text, caret, attributes } => {
            let text_jstr = env.new_string(text)?;
            let array_list_class = env.find_class("java/util/ArrayList")?;
            let attrs_list = env.new_object(&array_list_class, "()V", &[])?;

            let attr_class = env.find_class("io/github/kachaya/karukan/IpcPreeditAttribute")?;

            for attr in attributes {
                let attr_type_str = env.new_string(match attr.attr_type {
                    IpcAttributeType::Underline => "Underline",
                    IpcAttributeType::UnderlineDouble => "UnderlineDouble",
                    IpcAttributeType::Highlight => "Highlight",
                    IpcAttributeType::Reverse => "Reverse",
                })?;
                let attr_obj = env.new_object(
                    &attr_class,
                    "(IILjava/lang/String;)V",
                    &[
                        (attr.start as i32).into(),
                        (attr.end as i32).into(),
                        (&attr_type_str).into(),
                    ],
                )?;
                env.call_method(
                    &attrs_list,
                    "add",
                    "(Ljava/lang/Object;)Z",
                    &[JValue::Object(&attr_obj)],
                )?;
            }

            let class = env.find_class("io/github/kachaya/karukan/IpcAction$UpdatePreedit")?;
            env.new_object(
                &class,
                "(Ljava/lang/String;ILjava/util/List;)V",
                &[
                    (&text_jstr).into(),
                    (*caret as i32).into(),
                    (&attrs_list).into(),
                ],
            )
        }
        IpcAction::ShowCandidates { candidates, cursor } => {
            let array_list_class = env.find_class("java/util/ArrayList")?;
            let cands_list = env.new_object(&array_list_class, "()V", &[])?;

            let cand_class = env.find_class("io/github/kachaya/karukan/IpcCandidate")?;

            for cand in candidates {
                let text_jstr = env.new_string(&cand.text)?;
                let reading_jobj: JObject = match &cand.reading {
                    Some(r) => env.new_string(r)?.into(),
                    None => JObject::null(),
                };
                let desc_jobj: JObject = match &cand.description {
                    Some(d) => env.new_string(d)?.into(),
                    None => JObject::null(),
                };

                let cand_obj = env.new_object(
                    &cand_class,
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
                    &[
                        (&text_jstr).into(),
                        (&reading_jobj).into(),
                        (&desc_jobj).into(),
                    ],
                )?;
                env.call_method(
                    &cands_list,
                    "add",
                    "(Ljava/lang/Object;)Z",
                    &[JValue::Object(&cand_obj)],
                )?;
            }

            let class = env.find_class("io/github/kachaya/karukan/IpcAction$ShowCandidates")?;
            env.new_object(
                &class,
                "(Ljava/util/List;I)V",
                &[
                    (&cands_list).into(),
                    (*cursor as i32).into(),
                ],
            )
        }
        IpcAction::HideCandidates => {
            let field = env.get_static_field(
                "io/github/kachaya/karukan/IpcAction$HideCandidates",
                "INSTANCE",
                "Lio/github/kachaya/karukan/IpcAction$HideCandidates;",
            )?;
            field.l()
        }
        IpcAction::Commit(text) => {
            let text_jstr = env.new_string(text)?;
            let class = env.find_class("io/github/kachaya/karukan/IpcAction$Commit")?;
            env.new_object(
                &class,
                "(Ljava/lang/String;)V",
                &[(&text_jstr).into()],
            )
        }
        IpcAction::UpdateAuxText(text) => {
            let text_jstr = env.new_string(text)?;
            let class = env.find_class("io/github/kachaya/karukan/IpcAction$UpdateAuxText")?;
            env.new_object(
                &class,
                "(Ljava/lang/String;)V",
                &[(&text_jstr).into()],
            )
        }
        IpcAction::HideAuxText => {
            let field = env.get_static_field(
                "io/github/kachaya/karukan/IpcAction$HideAuxText",
                "INSTANCE",
                "Lio/github/kachaya/karukan/IpcAction$HideAuxText;",
            )?;
            field.l()
        }
    }
}
