use std::sync::{Mutex, OnceLock};

static SAVED_DEFAULT: OnceLock<Mutex<Option<String>>> = OnceLock::new();

fn saved_cell() -> &'static Mutex<Option<String>> {
    SAVED_DEFAULT.get_or_init(|| Mutex::new(None))
}

#[cfg(windows)]
fn is_vb_cable_capture(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.contains("cable output") || lower.contains("vb-audio virtual cable")
}

#[cfg(windows)]
fn vb_cable_capture_id() -> Option<String> {
    use wasapi::{DeviceEnumerator, Direction};
    let _ = wasapi::initialize_mta();
    let enumerator = DeviceEnumerator::new().ok()?;
    let collection = enumerator.get_device_collection(Direction::Capture).ok()?;
    let count = collection.get_nbr_devices().unwrap_or(0);
    for i in 0..count {
        if let Ok(dev) = collection.get_device_at_index(i) {
            let name = dev.get_friendlyname().unwrap_or_default();
            if is_vb_cable_capture(&name) {
                if let Ok(id) = dev.get_id() {
                    return Some(id);
                }
            }
        }
    }
    None
}

#[cfg(windows)]
fn default_capture_id() -> Option<String> {
    use wasapi::{DeviceEnumerator, Direction};
    let _ = wasapi::initialize_mta();
    let enumerator = DeviceEnumerator::new().ok()?;
    enumerator
        .get_default_device(Direction::Capture)
        .ok()?
        .get_id()
        .ok()
}

#[cfg(windows)]
fn set_default_capture(id: &str) -> bool {
    use windows::Win32::System::Com::{CLSCTX_ALL, CoCreateInstance};
    use windows::core::{GUID, IUnknown, Interface, PCWSTR};

    const CLSID_POLICY_CONFIG_CLIENT: GUID = GUID::from_u128(0x870af99c_171d_4f9e_af0d_e63df40c2bc9);
    type SetDefaultEndpointFn = unsafe extern "system" fn(*mut core::ffi::c_void, PCWSTR, i32) -> i32;

    let _ = wasapi::initialize_mta();
    let policy: IUnknown =
        match unsafe { CoCreateInstance(&CLSID_POLICY_CONFIG_CLIENT, None, CLSCTX_ALL) } {
            Ok(p) => p,
            Err(e) => {
                crate::log::log_error(&format!("audio_default policy config unavailable: {e}"));
                return false;
            }
        };
    let wide: Vec<u16> = id.encode_utf16().chain(std::iter::once(0)).collect();
    let mut ok = true;
    unsafe {
        let this = policy.as_raw();
        let vtbl = *(this as *const *const *const core::ffi::c_void);
        let set_default: SetDefaultEndpointFn = core::mem::transmute(*vtbl.add(13));
        for role in [0i32, 2i32] {
            let hr = set_default(this, PCWSTR(wide.as_ptr()), role);
            if hr < 0 {
                crate::log::log_error(&format!("audio_default set role {role} failed: 0x{hr:08X}"));
                ok = false;
            }
        }
    }
    ok
}

pub fn switch_to_vb_cable() -> bool {
    #[cfg(windows)]
    {
        let Some(target) = vb_cable_capture_id() else {
            return false;
        };
        let current = default_capture_id();
        if current.as_deref() == Some(target.as_str()) {
            return true;
        }
        if let Some(cur) = current {
            if let Ok(mut g) = saved_cell().lock() {
                if g.is_none() {
                    *g = Some(cur);
                }
            }
        }
        if set_default_capture(&target) {
            crate::log::log_info("default mic -> CABLE Output");
            true
        } else {
            crate::log::log_error("default mic switch failed");
            false
        }
    }
    #[cfg(not(windows))]
    {
        false
    }
}

pub fn restore_default() {
    #[cfg(windows)]
    {
        let saved = match saved_cell().lock() {
            Ok(mut g) => g.take(),
            Err(_) => None,
        };
        if let Some(id) = saved {
            if set_default_capture(&id) {
                crate::log::log_info("default mic restored");
            } else {
                crate::log::log_error("default mic restore failed");
            }
        }
    }
}
