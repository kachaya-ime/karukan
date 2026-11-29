use std::cell::RefCell;
use std::mem::ManuallyDrop;
use std::rc::Rc;

use karukan_im::core::keycode::{KeyEvent, KeyModifiers, Keysym};
use windows::core::{implement, Interface, GUID};
use windows::Win32::System::Variant::{VARIANT, VARIANT_0, VARIANT_0_0, VARIANT_0_0_0, VT_I4};
use windows::Win32::UI::TextServices::{
    GUID_COMPARTMENT_EMPTYCONTEXT, GUID_COMPARTMENT_KEYBOARD_DISABLED,
    GUID_COMPARTMENT_KEYBOARD_OPENCLOSE, ITfCompartmentEventSink, ITfCompartmentEventSink_Impl,
    ITfCompartmentMgr, ITfContext, ITfLangBarItemSink, ITfThreadMgr,
};

use crate::engine_client::EngineClient;
use crate::{
    GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION, TF_CONVERSIONMODE_ALPHANUMERIC,
    TF_CONVERSIONMODE_FULLSHAPE, TF_CONVERSIONMODE_KATAKANA, TF_CONVERSIONMODE_NATIVE,
    TF_CONVERSIONMODE_ROMAN,
};

#[implement(ITfCompartmentEventSink)]
pub(crate) struct CompartmentSink {
    pub(crate) engine: Rc<EngineClient>,
    pub(crate) thread_mgr: ITfThreadMgr,
    pub(crate) lang_bar_sink: Rc<RefCell<Option<ITfLangBarItemSink>>>,
}

impl ITfCompartmentEventSink_Impl for CompartmentSink_Impl {
    fn OnChange(&self, rguid: *const GUID) -> windows::core::Result<()> {
        if rguid.is_null() {
            return Ok(());
        }
        let guid = unsafe { *rguid };
        tracing::info!("CompartmentSink::OnChange called, guid={guid:?}");
        if guid == GUID_COMPARTMENT_KEYBOARD_OPENCLOSE {
            if let Ok(open) = get_ime_openclose(&self.thread_mgr) {
                tracing::info!("CompartmentSink: OPENCLOSE changed to {open}");
                if !open {
                    self.engine.reset();
                }
            }
        } else if guid == GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION {
            if let Ok(conversion) = get_input_mode_conversion(&self.thread_mgr) {
                tracing::info!("CompartmentSink: INPUTMODE_CONVERSION changed to 0x{conversion:04X}");
                if !self.engine.is_empty() {
                    if (conversion & TF_CONVERSIONMODE_KATAKANA) != 0 {
                        let ctrl_k = KeyEvent {
                            keysym: Keysym::KEY_K,
                            modifiers: KeyModifiers {
                                control_key: true,
                                shift_key: false,
                                alt_key: false,
                                super_key: false,
                            },
                            is_press: true,
                        };
                        let _ = self.engine.process_key(&ctrl_k);
                    } else if (conversion & TF_CONVERSIONMODE_NATIVE) != 0 {
                        let event = KeyEvent::new(Keysym::HENKAN, KeyModifiers::default(), true);
                        let _ = self.engine.process_key(&event);
                    }
                }
            }
        } else if guid == GUID_COMPARTMENT_KEYBOARD_DISABLED
            || guid == GUID_COMPARTMENT_EMPTYCONTEXT
        {
            if is_keyboard_disabled(&self.thread_mgr, None) {
                tracing::info!("CompartmentSink: keyboard disabled / empty context");
                self.engine.reset();
            }
        }
        if let Some(sink) = self.lang_bar_sink.borrow().as_ref() {
            tracing::info!("CompartmentSink notifying LangBarItemSink OnUpdate");
            let _ = unsafe { sink.OnUpdate(0x001F) };
        }
        Ok(())
    }
}

pub(crate) fn get_ime_openclose(thread_mgr: &ITfThreadMgr) -> windows::core::Result<bool> {
    let global = unsafe { thread_mgr.GetGlobalCompartment()? };
    let compartment = unsafe { global.GetCompartment(&GUID_COMPARTMENT_KEYBOARD_OPENCLOSE)? };
    let current = unsafe { compartment.GetValue()? };
    let value = unsafe { &*current.Anonymous.Anonymous };
    if value.vt != VT_I4 {
        return Ok(true);
    }
    Ok(unsafe { value.Anonymous.lVal != 0 })
}

pub(crate) fn set_ime_openclose(
    thread_mgr: &ITfThreadMgr,
    client_id: u32,
    open: bool,
) -> windows::core::Result<()> {
    let global = unsafe { thread_mgr.GetGlobalCompartment()? };
    let compartment = unsafe { global.GetCompartment(&GUID_COMPARTMENT_KEYBOARD_OPENCLOSE)? };
    let next = VARIANT {
        Anonymous: VARIANT_0 {
            Anonymous: ManuallyDrop::new(VARIANT_0_0 {
                vt: VT_I4,
                wReserved1: 0,
                wReserved2: 0,
                wReserved3: 0,
                Anonymous: VARIANT_0_0_0 { lVal: open as i32 },
            }),
        },
    };
    unsafe { compartment.SetValue(client_id, &next) }
}

pub(crate) fn get_input_mode_conversion(thread_mgr: &ITfThreadMgr) -> windows::core::Result<u32> {
    let global = unsafe { thread_mgr.GetGlobalCompartment()? };
    let compartment =
        unsafe { global.GetCompartment(&GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION)? };
    let current = unsafe { compartment.GetValue()? };
    let value = unsafe { &*current.Anonymous.Anonymous };
    if value.vt != VT_I4 {
        return Ok(TF_CONVERSIONMODE_NATIVE | TF_CONVERSIONMODE_FULLSHAPE | TF_CONVERSIONMODE_ROMAN);
    }
    Ok(unsafe { value.Anonymous.lVal as u32 })
}

pub(crate) fn set_input_mode_conversion(
    thread_mgr: &ITfThreadMgr,
    client_id: u32,
    mode: u32,
) -> windows::core::Result<()> {
    let global = unsafe { thread_mgr.GetGlobalCompartment()? };
    let compartment =
        unsafe { global.GetCompartment(&GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION)? };
    let next = VARIANT {
        Anonymous: VARIANT_0 {
            Anonymous: ManuallyDrop::new(VARIANT_0_0 {
                vt: VT_I4,
                wReserved1: 0,
                wReserved2: 0,
                wReserved3: 0,
                Anonymous: VARIANT_0_0_0 { lVal: mode as i32 },
            }),
        },
    };
    unsafe { compartment.SetValue(client_id, &next) }
}

pub(crate) fn toggle_ime_openclose(thread_mgr: &ITfThreadMgr, client_id: u32) -> windows::core::Result<()> {
    let is_open = get_ime_openclose(thread_mgr).unwrap_or(false);
    if is_open {
        set_input_mode_conversion(thread_mgr, client_id, TF_CONVERSIONMODE_ALPHANUMERIC)?;
        set_ime_openclose(thread_mgr, client_id, false)
    } else {
        set_ime_openclose(thread_mgr, client_id, true)?;
        set_input_mode_conversion(
            thread_mgr,
            client_id,
            TF_CONVERSIONMODE_NATIVE | TF_CONVERSIONMODE_FULLSHAPE | TF_CONVERSIONMODE_ROMAN,
        )
    }
}

fn compartment_is_nonzero(mgr: &ITfCompartmentMgr, guid: &GUID) -> bool {
    unsafe {
        let Ok(compartment) = mgr.GetCompartment(guid) else {
            return false;
        };
        let Ok(current) = compartment.GetValue() else {
            return false;
        };
        let value = &*current.Anonymous.Anonymous;
        value.vt == VT_I4 && value.Anonymous.lVal != 0
    }
}

/// Returns `true` if `context` (or the currently focused document/context in `thread_mgr`)
/// is non-editable or has IME disabled (e.g. Explorer file list view, no focused document,
/// `GUID_COMPARTMENT_KEYBOARD_DISABLED`, `GUID_COMPARTMENT_EMPTYCONTEXT`, or `TF_SD_READONLY`).
pub(crate) fn is_keyboard_disabled(
    thread_mgr: &ITfThreadMgr,
    context: Option<&ITfContext>,
) -> bool {
    // 1. Thread-level and global compartments
    if let Ok(mgr) = thread_mgr.cast::<ITfCompartmentMgr>() {
        if compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_KEYBOARD_DISABLED)
            || compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_EMPTYCONTEXT)
        {
            return true;
        }
    }
    if let Ok(global) = unsafe { thread_mgr.GetGlobalCompartment() } {
        if compartment_is_nonzero(&global, &GUID_COMPARTMENT_KEYBOARD_DISABLED)
            || compartment_is_nonzero(&global, &GUID_COMPARTMENT_EMPTYCONTEXT)
        {
            return true;
        }
    }

    // 2. Resolve active context (use passed context or fall back to thread_mgr.GetFocus().GetTop())
    let owned_context;
    let active_context = if let Some(ctx) = context {
        Some(ctx)
    } else {
        let doc_mgr = unsafe { thread_mgr.GetFocus().ok() };
        let Some(doc_mgr) = doc_mgr else {
            // No document manager has focus -> no text input target
            return true;
        };
        // Check document manager compartments as well
        if let Ok(mgr) = doc_mgr.cast::<ITfCompartmentMgr>() {
            if compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_KEYBOARD_DISABLED)
                || compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_EMPTYCONTEXT)
            {
                return true;
            }
        }
        owned_context = unsafe { doc_mgr.GetTop().ok() };
        owned_context.as_ref()
    };

    let Some(ctx) = active_context else {
        return true;
    };

    // 3. Context-level compartments
    if let Ok(mgr) = ctx.cast::<ITfCompartmentMgr>() {
        if compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_KEYBOARD_DISABLED)
            || compartment_is_nonzero(&mgr, &GUID_COMPARTMENT_EMPTYCONTEXT)
        {
            return true;
        }
    }

    // 4. Context status (TF_SD_READONLY = 1, TF_SD_LOADING = 2)
    if let Ok(status) = unsafe { ctx.GetStatus() } {
        const TF_SD_READONLY_MASK: u32 = 0x1;
        if (status.dwDynamicFlags & TF_SD_READONLY_MASK) != 0 {
            return true;
        }
    }

    false
}
