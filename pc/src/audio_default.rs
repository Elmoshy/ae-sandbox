use std::sync::{Mutex, OnceLock};

static SAVED_DEFAULT: OnceLock<Mutex<Option<String>>> = OnceLock::new();

fn saved_cell() -> &'static Mutex<Option<String>> {
    SAVED_DEFAULT.get_or_init(|| Mutex::new(None))
}

#[cfg(windows)]
fn is_vb_cable_name(name: &str) -> bool {
    let lower = name.to_ascii_lowercase();
    lower.contains("cable output") || lower.contains("vb-audio virtual cable")
}

#[cfg(windows)]
#[derive(Clone)]
struct CaptureDevice {
    name: String,
    id: String,
    is_vb: bool,
}

#[cfg(windows)]
fn capture_devices() -> Vec<CaptureDevice> {
    use wasapi::{DeviceEnumerator, Direction};
    let _ = wasapi::initialize_mta();
    let mut out: Vec<CaptureDevice> = Vec::new();
    let Ok(enumerator) = DeviceEnumerator::new() else {
        crate::log::log_error("audio_default DeviceEnumerator failed");
        return out;
    };
    let Ok(collection) = enumerator.get_device_collection(Direction::Capture) else {
        crate::log::log_error("audio_default cannot list capture devices");
        return out;
    };
    let count = collection.get_nbr_devices().unwrap_or(0);
    for i in 0..count {
        if let Ok(dev) = collection.get_device_at_index(i) {
            let name = dev.get_friendlyname().unwrap_or_default();
            let id = dev.get_id().unwrap_or_default();
            out.push(CaptureDevice {
                is_vb: is_vb_cable_name(&name),
                name,
                id,
            });
        }
    }
    let names: Vec<String> = out
        .iter()
        .map(|d| format!("{} [{}]", d.name, d.id))
        .collect();
    crate::log::log_info(&format!(
        "audio_default capture devices listed: {}/{} -> {}",
        out.len(),
        count,
        names.join(" | ")
    ));
    out
}

#[cfg(windows)]
fn default_capture_id() -> Option<String> {
    use wasapi::{DeviceEnumerator, Direction};
    let _ = wasapi::initialize_mta();
    let Ok(enumerator) = DeviceEnumerator::new() else {
        crate::log::log_error("audio_default DeviceEnumerator failed for default mic");
        return None;
    };
    match enumerator.get_default_device(Direction::Capture) {
        Ok(dev) => match dev.get_id() {
            Ok(id) => {
                crate::log::log_info(&format!("audio_default current default mic: {id}"));
                Some(id)
            }
            Err(e) => {
                crate::log::log_error(&format!("audio_default default mic id failed: {e:?}"));
                None
            }
        },
        Err(e) => {
            crate::log::log_error(&format!("audio_default no default capture device: {e:?}"));
            None
        }
    }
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
            crate::log::log_info(&format!(
                "audio_default set default role {role} for {id}: hr=0x{hr:08X}"
            ));
            if hr < 0 {
                ok = false;
            }
        }
    }
    ok
}

#[cfg(windows)]
fn fallback_mic(devices: &[CaptureDevice]) -> Option<String> {
    let non_vb: Vec<&CaptureDevice> = devices.iter().filter(|d| !d.is_vb).collect();
    if non_vb.is_empty() {
        crate::log::log_warn("audio_default no non-VB-CABLE capture device to fall back to");
        return None;
    }
    let pick = non_vb
        .iter()
        .find(|d| d.name.to_ascii_lowercase().contains("microphone"))
        .copied()
        .unwrap_or(non_vb[0]);
    crate::log::log_info(&format!(
        "audio_default fallback mic candidate: {} [{}]",
        pick.name, pick.id
    ));
    Some(pick.id.clone())
}

pub fn switch_to_vb_cable() -> bool {
    #[cfg(windows)]
    {
        let devices = capture_devices();
        let Some(target) = devices.iter().find(|d| d.is_vb).cloned() else {
            crate::log::log_warn(
                "audio_default CABLE Output capture device not found, default mic left unchanged",
            );
            return false;
        };
        crate::log::log_info(&format!(
            "audio_default target mic: {} [{}]",
            target.name, target.id
        ));
        let current = default_capture_id();
        let already = current.as_deref() == Some(target.id.as_str());
        let have_saved = saved_cell().lock().map(|g| g.is_some()).unwrap_or(false);
        if !have_saved {
            let pick = match current.as_ref() {
                Some(cur) if cur != &target.id => Some(cur.clone()),
                _ => fallback_mic(&devices),
            };
            match pick {
                Some(id) => {
                    if let Ok(mut g) = saved_cell().lock() {
                        if g.is_none() {
                            *g = Some(id.clone());
                        }
                    }
                    crate::log::log_info(&format!("audio_default saved mic to restore: {id}"));
                }
                None => {
                    crate::log::log_warn("audio_default no mic to save, restore will use fallback");
                }
            }
        } else {
            crate::log::log_info("audio_default mic already saved, keeping it");
        }
        if already {
            crate::log::log_info("audio_default default mic is already CABLE Output");
            return true;
        }
        if set_default_capture(&target.id) {
            crate::log::log_info("default mic -> CABLE Output");
            true
        } else {
            crate::log::log_error("audio_default switching default mic to CABLE Output failed");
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
        match saved {
            Some(id) => {
                crate::log::log_info(&format!("audio_default restoring mic {id}"));
                if set_default_capture(&id) {
                    crate::log::log_info("default mic restored");
                } else {
                    crate::log::log_error("audio_default restore failed, trying fallback mic");
                    restore_fallback();
                }
            }
            None => {
                crate::log::log_info("audio_default nothing to restore");
                restore_fallback();
            }
        }
    }
}

#[cfg(windows)]
fn restore_fallback() {
    let devices = capture_devices();
    let current = default_capture_id();
    let stuck = match current.as_deref() {
        Some(cur) => devices.iter().any(|d| d.id == cur && d.is_vb),
        None => false,
    };
    if !stuck {
        crate::log::log_info("audio_default default mic is not VB-CABLE, left unchanged");
        return;
    }
    crate::log::log_warn("audio_default default mic stuck on VB-CABLE, restoring fallback");
    if let Some(id) = fallback_mic(&devices) {
        if set_default_capture(&id) {
            crate::log::log_info("default mic restored");
        } else {
            crate::log::log_error("audio_default fallback restore failed");
        }
    }
}
