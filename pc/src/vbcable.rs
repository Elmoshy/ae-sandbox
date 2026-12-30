use crate::{audio_in, log};
use serde_json::{Value, json};
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

static LAST_ERR: OnceLock<Mutex<Option<String>>> = OnceLock::new();

fn err_cell() -> &'static Mutex<Option<String>> {
    LAST_ERR.get_or_init(|| Mutex::new(None))
}

fn set_error(msg: Option<String>) {
    if let Ok(mut g) = err_cell().lock() {
        *g = msg;
    }
}

pub fn installer_path() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok()?;
    let dir = exe.parent()?;
    let x64 = dir.join("VBCABLE_Setup_x64.exe");
    if x64.exists() {
        return Some(x64);
    }
    let x86 = dir.join("VBCABLE_Setup.exe");
    if x86.exists() {
        return Some(x86);
    }
    None
}

pub fn is_installed() -> bool {
    audio_in::probe_devices_summary_fresh().has_vb_cable
}

pub fn status_json() -> Value {
    let err = err_cell().lock().ok().and_then(|g| g.clone());
    json!({
        "installed": audio_in::probe_devices_summary().has_vb_cable,
        "state": audio_in::probe_devices_summary().vb_state(),
        "error": err,
    })
}

#[cfg(windows)]
pub fn install_silent() -> Result<(), String> {
    use windows::Win32::Foundation::{CloseHandle, WAIT_OBJECT_0};
    use windows::Win32::System::Threading::{
        CREATE_NO_WINDOW, CreateProcessW, GetExitCodeProcess, PROCESS_INFORMATION, STARTUPINFOW,
        WaitForSingleObject,
    };
    use windows::core::{PCWSTR, PWSTR};

    if is_installed() {
        set_error(None);
        return Ok(());
    }

    let Some(installer) = installer_path() else {
        let msg = "vbcable installer not found".to_owned();
        log::log_error(&msg);
        set_error(Some(msg.clone()));
        return Err(msg);
    };

    log::log_info(&format!(
        "vbcable launching installer: {} -i -h",
        installer.to_string_lossy()
    ));

    let exe_wide: Vec<u16> = installer
        .to_string_lossy()
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let cmd_str = format!("\"{}\" -i -h", installer.to_string_lossy());
    let mut cmd_wide: Vec<u16> = cmd_str.encode_utf16().chain(std::iter::once(0)).collect();

    let exit_code = unsafe {
        let mut si = STARTUPINFOW::default();
        si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
        let mut pi = PROCESS_INFORMATION::default();
        let res = CreateProcessW(
            PCWSTR(exe_wide.as_ptr()),
            Some(PWSTR(cmd_wide.as_mut_ptr())),
            None,
            None,
            false,
            CREATE_NO_WINDOW,
            None,
            PCWSTR::null(),
            &si,
            &mut pi,
        );
        if let Err(e) = res {
            let msg = format!("vbcable install failed: {e}");
            log::log_error(&msg);
            set_error(Some(msg.clone()));
            return Err(msg);
        }
        let wait = WaitForSingleObject(pi.hProcess, 120_000);
        let mut code = 1u32;
        if wait == WAIT_OBJECT_0 {
            let _ = GetExitCodeProcess(pi.hProcess, &mut code);
        }
        let _ = CloseHandle(pi.hThread);
        let _ = CloseHandle(pi.hProcess);
        code
    };

    if exit_code != 0 {
        let msg = format!("vbcable install failed: exit code {exit_code}");
        log::log_error(&msg);
        set_error(Some(msg.clone()));
        return Err(msg);
    }

    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(30) {
        if is_installed() {
            log::log_info("vbcable installed");
            set_error(None);
            return Ok(());
        }
        std::thread::sleep(Duration::from_millis(1000));
    }

    let msg = "driver did not appear within 30 s".to_owned();
    log::log_error(&format!("vbcable install failed: {msg}"));
    set_error(Some(msg.clone()));
    Err(msg)
}

#[cfg(not(windows))]
pub fn install_silent() -> Result<(), String> {
    Err("non-windows".to_owned())
}
