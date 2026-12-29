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
mod policy {
    use windows::Win32::System::Com::{CLSCTX_ALL, CoCreateInstance};
    use windows::core::{GUID, IUnknown, Interface, PCWSTR};

    const CLSID_POLICY_CONFIG_CLIENT: GUID =
        GUID::from_u128(0x870af99c_171d_4f9e_af0d_e63df40c2bc9);
    const IID_POLICY_CONFIG: GUID = GUID::from_u128(0xf8679f50_850a_41cf_9c72_430f290290c8);
    const CLSID_POLICY_CONFIG_VISTA_CLIENT: GUID =
        GUID::from_u128(0x294935ce_f637_4e7c_a41b_ab255460b862);
    const IID_POLICY_CONFIG_VISTA: GUID = GUID::from_u128(0x568b9108_44bf_40b4_9006_86afe5b5a620);

    type QueryInterfaceFn =
        unsafe extern "system" fn(*mut core::ffi::c_void, *const GUID, *mut *mut core::ffi::c_void) -> i32;
    type SetDefaultEndpointFn =
        unsafe extern "system" fn(*mut core::ffi::c_void, PCWSTR, i32) -> i32;

    unsafe fn query_interface(raw: *mut core::ffi::c_void, iid: &GUID) -> Option<IUnknown> {
        let vtbl = *(raw as *const *const *const core::ffi::c_void);
        let query: QueryInterfaceFn = core::mem::transmute(*vtbl);
        let mut out: *mut core::ffi::c_void = core::ptr::null_mut();
        let hr = query(raw, iid, &mut out);
        if hr != 0 || out.is_null() {
            None
        } else {
            Some(IUnknown::from_raw(out))
        }
    }

    unsafe fn call_slot(
        raw: *mut core::ffi::c_void,
        slot: usize,
        wide: &[u16],
        role: i32,
    ) -> i32 {
        let vtbl = *(raw as *const *const *const core::ffi::c_void);
        let set_default: SetDefaultEndpointFn = core::mem::transmute(*vtbl.add(slot));
        set_default(raw, PCWSTR(wide.as_ptr()), role)
    }

    fn try_pair(
        name: &str,
        clsid: &GUID,
        iid: &GUID,
        slot: usize,
        wide: &[u16],
    ) -> Result<String, String> {
        let _ = wasapi::initialize_mta();
        let base: IUnknown = unsafe { CoCreateInstance(clsid, None, CLSCTX_ALL) }
            .map_err(|e| format!("{name}: CoCreateInstance failed: {e}"))?;
        let Some(iface) = (unsafe { query_interface(base.as_raw(), iid) }) else {
            return Err(format!("{name}: QueryInterface failed"));
        };
        let mut failed = false;
        let mut detail = String::new();
        for role in [0i32, 2i32] {
            let hr = unsafe { call_slot(iface.as_raw(), slot, wide, role) };
            detail.push_str(&format!(" role{role}=0x{hr:08X}"));
            if hr != 0 {
                failed = true;
            }
        }
        crate::log::log_info(&format!("audio_default {name} slot{slot}{detail}"));
        if failed {
            Err(format!("{name}:{detail}"))
        } else {
            Ok(format!("{name} slot{slot}"))
        }
    }

    pub fn set_default(id: &str) -> Result<String, String> {
        let wide: Vec<u16> = id.encode_utf16().chain(std::iter::once(0)).collect();
        match try_pair(
            "IPolicyConfig",
            &CLSID_POLICY_CONFIG_CLIENT,
            &IID_POLICY_CONFIG,
            13,
            &wide,
        ) {
            Ok(how) => return Ok(how),
            Err(e) => crate::log::log_warn(&format!("audio_default attempt failed: {e}")),
        }
        match try_pair(
            "IPolicyConfigVista",
            &CLSID_POLICY_CONFIG_VISTA_CLIENT,
            &IID_POLICY_CONFIG_VISTA,
            12,
            &wide,
        ) {
            Ok(how) => Ok(how),
            Err(e) => {
                crate::log::log_warn(&format!("audio_default attempt failed: {e}"));
                Err(e)
            }
        }
    }
}

#[cfg(windows)]
fn set_default_capture(id: &str) -> bool {
    match policy::set_default(id) {
        Ok(how) => {
            let now = default_capture_id();
            if now.as_deref() == Some(id) {
                crate::log::log_info(&format!(
                    "audio_default default mic verified as {id} (via {how})"
                ));
                true
            } else {
                crate::log::log_warn(&format!(
                    "audio_default {how} reported success but default mic is {:?}",
                    now
                ));
                false
            }
        }
        Err(e) => {
            crate::log::log_error(&format!("audio_default set default mic failed: {e}"));
            false
        }
    }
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
        crate::log::log_info(&format!(
            "audio_default switching default mic, elevated={}",
            crate::autostart::is_elevated()
        ));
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
