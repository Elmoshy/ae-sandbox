use crate::log;
use serde_json::{Value, json};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

pub const TASK_NAME: &str = "AESpeakerV2Server";
const RUN_SUBKEY: &str = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
const CACHE_TTL: Duration = Duration::from_secs(60);

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum TaskState {
    Missing,
    Matches,
    Elsewhere(PathBuf),
    Disabled,
    Error(u32),
}

#[derive(Clone, Debug)]
pub struct AutostartStatus {
    pub enabled: bool,
    pub mechanism: String,
    pub path: Option<String>,
    pub error: Option<String>,
    pub needs_admin: bool,
    pub temp_path_refused: bool,
}

static QUERY_CACHE: OnceLock<Mutex<Option<(Instant, TaskState)>>> = OnceLock::new();
static STATUS_STATE: OnceLock<Mutex<AutostartStatus>> = OnceLock::new();

fn status_cell() -> &'static Mutex<AutostartStatus> {
    STATUS_STATE.get_or_init(|| {
        Mutex::new(AutostartStatus {
            enabled: false,
            mechanism: "none".to_owned(),
            path: None,
            error: None,
            needs_admin: false,
            temp_path_refused: false,
        })
    })
}

pub fn current_status() -> AutostartStatus {
    status_cell().lock().map(|g| g.clone()).unwrap_or(AutostartStatus {
        enabled: false,
        mechanism: "none".to_owned(),
        path: None,
        error: None,
        needs_admin: false,
        temp_path_refused: false,
    })
}

pub fn status_json() -> Value {
    let s = current_status();
    json!({
        "enabled": s.enabled,
        "mechanism": s.mechanism,
        "path": s.path,
        "error": s.error,
    })
}

fn update_status(f: impl FnOnce(&mut AutostartStatus)) {
    if let Ok(mut g) = status_cell().lock() {
        f(&mut g);
    }
}

pub fn is_temporary_path(exe: &Path) -> bool {
    let raw = exe.to_string_lossy().to_ascii_lowercase();
    if raw.contains("\\downloads\\")
        || raw.contains("\\temp\\")
        || raw.contains("\\appdata\\local\\temp\\")
    {
        return true;
    }
    if let Some(parent) = exe.parent().and_then(|p| p.file_name()) {
        let name = parent.to_string_lossy();
        if name.trim_end().ends_with(')') {
            return true;
        }
    }
    false
}

fn same_path(a: &Path, b: &Path) -> bool {
    let ca = std::fs::canonicalize(a).unwrap_or_else(|_| a.to_path_buf());
    let cb = std::fs::canonicalize(b).unwrap_or_else(|_| b.to_path_buf());
    let sa = ca.to_string_lossy();
    let sb = cb.to_string_lossy();
    let sa = sa.strip_prefix("\\\\?\\").unwrap_or(&sa);
    let sb = sb.strip_prefix("\\\\?\\").unwrap_or(&sb);
    sa.eq_ignore_ascii_case(sb)
}

fn extract_tag(xml: &str, tag: &str) -> Option<String> {
    let open = format!("<{tag}>");
    let close = format!("</{tag}>");
    let start = xml.find(&open)? + open.len();
    let end = xml[start..].find(&close)? + start;
    Some(xml[start..end].trim().to_owned())
}

fn unescape_xml(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
}

fn escape_xml(s: &str) -> String {
    s.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
}

#[cfg(windows)]
fn run_schtasks(args: &str) -> Result<(u32, String), String> {
    use std::ffi::c_void;
    use windows::Win32::Foundation::{CloseHandle, HANDLE, WAIT_OBJECT_0};
    use windows::Win32::Security::SECURITY_ATTRIBUTES;
    use windows::Win32::Storage::FileSystem::ReadFile;
    use windows::Win32::System::Pipes::CreatePipe;
    use windows::Win32::System::Threading::{
        CREATE_NO_WINDOW, CREATE_UNICODE_ENVIRONMENT, CreateProcessW, GetExitCodeProcess,
        PROCESS_INFORMATION, STARTF_USESTDHANDLES, STARTUPINFOW, TerminateProcess,
        WaitForSingleObject,
    };
    use windows::core::{PCWSTR, PWSTR};

    let sysroot = std::env::var("SystemRoot").unwrap_or_else(|_| "C:\\Windows".to_owned());
    let exe_path = format!("{sysroot}\\System32\\schtasks.exe");
    let cmd_str = format!("\"{exe_path}\" {args}");
    let mut cmd_wide: Vec<u16> = cmd_str.encode_utf16().chain(std::iter::once(0)).collect();
    let exe_wide: Vec<u16> = exe_path.encode_utf16().chain(std::iter::once(0)).collect();

    unsafe {
        let sa = SECURITY_ATTRIBUTES {
            nLength: std::mem::size_of::<SECURITY_ATTRIBUTES>() as u32,
            lpSecurityDescriptor: std::ptr::null_mut::<c_void>(),
            bInheritHandle: true.into(),
        };
        let mut read_pipe = HANDLE::default();
        let mut write_pipe = HANDLE::default();
        if CreatePipe(&mut read_pipe, &mut write_pipe, Some(&sa), 0).is_err() {
            return Err("CreatePipe failed".to_owned());
        }

        let mut si = STARTUPINFOW::default();
        si.cb = std::mem::size_of::<STARTUPINFOW>() as u32;
        si.dwFlags = STARTF_USESTDHANDLES;
        si.hStdOutput = write_pipe;
        si.hStdError = write_pipe;
        let mut pi = PROCESS_INFORMATION::default();

        let created = CreateProcessW(
            PCWSTR(exe_wide.as_ptr()),
            Some(PWSTR(cmd_wide.as_mut_ptr())),
            None,
            None,
            true,
            CREATE_NO_WINDOW | CREATE_UNICODE_ENVIRONMENT,
            None,
            None,
            &si,
            &mut pi,
        );
        let _ = CloseHandle(write_pipe);
        if let Err(e) = created {
            let _ = CloseHandle(read_pipe);
            log::log_error(&format!("schtasks spawn failed: {e}"));
            return Err(format!("schtasks spawn failed: {e}"));
        }

        let mut output = Vec::new();
        let mut buf = [0u8; 4096];
        let start = Instant::now();
        loop {
            let mut read = 0u32;
            let ok = ReadFile(read_pipe, Some(&mut buf), Some(&mut read), None);
            if ok.is_err() || read == 0 {
                break;
            }
            output.extend_from_slice(&buf[..read as usize]);
            if start.elapsed() > Duration::from_secs(5) {
                let _ = TerminateProcess(pi.hProcess, 1);
                break;
            }
        }
        let wait = WaitForSingleObject(pi.hProcess, 5000);
        if wait != WAIT_OBJECT_0 {
            let _ = TerminateProcess(pi.hProcess, 1);
        }
        let mut code = 1u32;
        let _ = GetExitCodeProcess(pi.hProcess, &mut code);
        let _ = CloseHandle(read_pipe);
        let _ = CloseHandle(pi.hThread);
        let _ = CloseHandle(pi.hProcess);

        let text = if output.len() >= 2 && output[1] == 0 {
            let u16s: Vec<u16> = output
                .chunks_exact(2)
                .map(|c| u16::from_le_bytes([c[0], c[1]]))
                .collect();
            String::from_utf16_lossy(&u16s)
        } else {
            String::from_utf8_lossy(&output).into_owned()
        };
        Ok((code, text))
    }
}

#[cfg(not(windows))]
fn run_schtasks(_args: &str) -> Result<(u32, String), String> {
    Err("non-windows".to_owned())
}

#[cfg(windows)]
pub fn is_elevated() -> bool {
    use std::ffi::c_void;
    use windows::Win32::Foundation::{CloseHandle, HANDLE};
    use windows::Win32::Security::{
        GetTokenInformation, TOKEN_ELEVATION, TOKEN_QUERY, TokenElevation,
    };
    use windows::Win32::System::Threading::{GetCurrentProcess, OpenProcessToken};
    unsafe {
        let mut token = HANDLE::default();
        if OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &mut token).is_err() {
            return false;
        }
        let mut elev = TOKEN_ELEVATION::default();
        let mut ret_len = 0u32;
        let ok = GetTokenInformation(
            token,
            TokenElevation,
            Some(&mut elev as *mut _ as *mut c_void),
            std::mem::size_of::<TOKEN_ELEVATION>() as u32,
            &mut ret_len,
        );
        let _ = CloseHandle(token);
        ok.is_ok() && elev.TokenIsElevated != 0
    }
}

#[cfg(not(windows))]
pub fn is_elevated() -> bool {
    false
}

#[cfg(windows)]
pub fn launch_elevated_setup(exe: &Path) -> Result<(), u32> {
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::SW_HIDE;
    use windows::core::{PCWSTR, w};
    let wide: Vec<u16> = exe
        .to_string_lossy()
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
    let res = unsafe {
        ShellExecuteW(
            None,
            w!("runas"),
            PCWSTR(wide.as_ptr()),
            w!("--elevated-setup"),
            None,
            SW_HIDE,
        )
    };
    let code = res.0 as isize;
    if code <= 32 {
        let c = code.max(0) as u32;
        log::log_warn(&format!("elevation cancelled code={c}"));
        Err(c)
    } else {
        Ok(())
    }
}

#[cfg(not(windows))]
pub fn launch_elevated_setup(_exe: &Path) -> Result<(), u32> {
    Err(0)
}

#[cfg(windows)]
pub fn read_run_key() -> Option<String> {
    use std::ffi::c_void;
    use windows::Win32::System::Registry::{HKEY_CURRENT_USER, RRF_RT_REG_SZ, RegGetValueW};
    use windows::core::{PCWSTR, w};
    let subkey: Vec<u16> = RUN_SUBKEY.encode_utf16().chain(std::iter::once(0)).collect();
    let mut buf = [0u16; 1024];
    let mut size = (buf.len() * 2) as u32;
    let st = unsafe {
        RegGetValueW(
            HKEY_CURRENT_USER,
            PCWSTR(subkey.as_ptr()),
            w!("AESpeakerV2Server"),
            RRF_RT_REG_SZ,
            None,
            Some(buf.as_mut_ptr() as *mut c_void),
            Some(&mut size),
        )
    };
    if st.is_err() {
        return None;
    }
    let len = ((size as usize) / 2).saturating_sub(1).min(buf.len());
    let val = String::from_utf16_lossy(&buf[..len])
        .trim()
        .trim_matches('"')
        .to_owned();
    if val.is_empty() { None } else { Some(val) }
}

#[cfg(not(windows))]
pub fn read_run_key() -> Option<String> {
    None
}

#[cfg(windows)]
pub fn write_run_key(exe: &Path) -> Result<(), String> {
    use std::ffi::c_void;
    use windows::Win32::System::Registry::{HKEY_CURRENT_USER, REG_SZ, RegSetKeyValueW};
    use windows::core::{PCWSTR, w};
    let subkey: Vec<u16> = RUN_SUBKEY.encode_utf16().chain(std::iter::once(0)).collect();
    let val = format!("\"{}\"", exe.to_string_lossy());
    let wide: Vec<u16> = val.encode_utf16().chain(std::iter::once(0)).collect();
    let st = unsafe {
        RegSetKeyValueW(
            HKEY_CURRENT_USER,
            PCWSTR(subkey.as_ptr()),
            w!("AESpeakerV2Server"),
            REG_SZ.0,
            Some(wide.as_ptr() as *const c_void),
            (wide.len() * 2) as u32,
        )
    };
    if st.is_err() {
        Err(format!("RegSetKeyValueW failed: {}", st.0))
    } else {
        Ok(())
    }
}

#[cfg(not(windows))]
pub fn write_run_key(_exe: &Path) -> Result<(), String> {
    Err("non-windows".to_owned())
}

#[cfg(windows)]
pub fn delete_run_key() {
    use windows::Win32::System::Registry::{HKEY_CURRENT_USER, RegDeleteKeyValueW};
    use windows::core::{PCWSTR, w};
    let subkey: Vec<u16> = RUN_SUBKEY.encode_utf16().chain(std::iter::once(0)).collect();
    unsafe {
        let _ = RegDeleteKeyValueW(
            HKEY_CURRENT_USER,
            PCWSTR(subkey.as_ptr()),
            w!("AESpeakerV2Server"),
        );
    }
}

#[cfg(not(windows))]
pub fn delete_run_key() {}

pub fn query_fresh(exe: &Path) -> TaskState {
    let Ok((code, out)) = run_schtasks(&format!("/Query /TN {TASK_NAME} /XML")) else {
        return TaskState::Error(1);
    };
    if code != 0 {
        let lower = out.to_ascii_lowercase();
        if lower.contains("cannot find") || lower.contains("file specified") || code == 1 {
            return TaskState::Missing;
        }
        return TaskState::Error(code);
    }
    if let Some(enabled) = extract_tag(&out, "Enabled") {
        if enabled.eq_ignore_ascii_case("false") {
            return TaskState::Disabled;
        }
    }
    let cmd = extract_tag(&out, "Command").map(|s| unescape_xml(&s));
    let args = extract_tag(&out, "Arguments").unwrap_or_default();
    let Some(cmd_str) = cmd else {
        return TaskState::Error(2);
    };
    let cmd_path = PathBuf::from(cmd_str.trim_matches('"'));
    if same_path(&cmd_path, exe) && args.trim().is_empty() {
        TaskState::Matches
    } else {
        TaskState::Elsewhere(cmd_path)
    }
}

pub fn query(exe: &Path) -> TaskState {
    let cache = QUERY_CACHE.get_or_init(|| Mutex::new(None));
    if let Ok(g) = cache.lock() {
        if let Some((at, ref st)) = *g {
            if at.elapsed() < CACHE_TTL {
                return st.clone();
            }
        }
    }
    let fresh = query_fresh(exe);
    if let Ok(mut g) = cache.lock() {
        *g = Some((Instant::now(), fresh.clone()));
    }
    fresh
}

pub fn invalidate_cache() {
    if let Some(cache) = QUERY_CACHE.get() {
        if let Ok(mut g) = cache.lock() {
            *g = None;
        }
    }
}

pub fn register(exe: &Path) -> Result<(), String> {
    if is_temporary_path(exe) {
        let msg = format!(
            "autostart refused: temporary path {} (move aespeaker-server.exe to a permanent folder such as C:\\AESpeaker and start it again)",
            exe.to_string_lossy()
        );
        log::log_error(&msg);
        update_status(|s| {
            s.enabled = false;
            s.mechanism = "none".to_owned();
            s.path = Some(exe.to_string_lossy().into_owned());
            s.error = Some(msg.clone());
            s.temp_path_refused = true;
            s.needs_admin = false;
        });
        return Err(msg);
    }

    let exe_str = exe.to_string_lossy();
    let work_dir = exe
        .parent()
        .map(|p| p.to_string_lossy().into_owned())
        .unwrap_or_default();
    let xml = format!(
        "<?xml version=\"1.0\" encoding=\"UTF-16\"?>\r\n\
<Task version=\"1.2\" xmlns=\"http://schemas.microsoft.com/windows/2004/02/mit/task\">\r\n\
  <Triggers>\r\n\
    <LogonTrigger>\r\n\
      <Enabled>true</Enabled>\r\n\
    </LogonTrigger>\r\n\
  </Triggers>\r\n\
  <Principals>\r\n\
    <Principal id=\"Author\">\r\n\
      <LogonType>InteractiveToken</LogonType>\r\n\
      <RunLevel>LeastPrivilege</RunLevel>\r\n\
    </Principal>\r\n\
  </Principals>\r\n\
  <Settings>\r\n\
    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>\r\n\
    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>\r\n\
    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>\r\n\
    <RestartOnFailure>\r\n\
      <Interval>PT1M</Interval>\r\n\
      <Count>999</Count>\r\n\
    </RestartOnFailure>\r\n\
    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>\r\n\
    <Enabled>true</Enabled>\r\n\
    <Hidden>true</Hidden>\r\n\
  </Settings>\r\n\
  <Actions Context=\"Author\">\r\n\
    <Exec>\r\n\
      <Command>{}</Command>\r\n\
      <WorkingDirectory>{}</WorkingDirectory>\r\n\
    </Exec>\r\n\
  </Actions>\r\n\
</Task>\r\n",
        escape_xml(&exe_str),
        escape_xml(&work_dir),
    );

    let xml_path = log::data_dir().join("task.xml");
    let _ = std::fs::create_dir_all(log::data_dir());
    let mut bytes = Vec::with_capacity(xml.len() * 2 + 2);
    bytes.extend_from_slice(&[0xFF, 0xFE]);
    for u in xml.encode_utf16() {
        bytes.extend_from_slice(&u.to_le_bytes());
    }
    std::fs::write(&xml_path, &bytes).map_err(|e| e.to_string())?;

    let args = format!(
        "/Create /TN {TASK_NAME} /XML \"{}\" /F",
        xml_path.to_string_lossy()
    );
    let res = run_schtasks(&args);
    let _ = std::fs::remove_file(&xml_path);
    invalidate_cache();

    match res {
        Ok((0, _)) => {
            update_status(|s| {
                s.enabled = true;
                s.mechanism = "task".to_owned();
                s.path = Some(exe_str.into_owned());
                s.error = None;
                s.needs_admin = false;
                s.temp_path_refused = false;
            });
            Ok(())
        }
        Ok((code, out)) => {
            let msg = format!(
                "autostart register failed code={code} {} (move aespeaker-server.exe to a permanent folder and run it once as administrator, then enable Start with Windows again)",
                out.trim()
            );
            log::log_error(&msg);
            update_status(|s| {
                s.error = Some(msg.clone());
                s.needs_admin = true;
            });
            Err(msg)
        }
        Err(e) => {
            update_status(|s| {
                s.error = Some(e.clone());
                s.needs_admin = true;
            });
            Err(e)
        }
    }
}

pub fn unregister() -> Result<(), String> {
    let _ = run_schtasks(&format!("/Delete /TN {TASK_NAME} /F"));
    delete_run_key();
    invalidate_cache();
    update_status(|s| {
        s.enabled = false;
        s.mechanism = "none".to_owned();
        s.error = None;
        s.needs_admin = false;
    });
    log::log_info("autostart disabled");
    Ok(())
}

pub fn verify_on_start(exe: &Path) -> TaskState {
    if is_temporary_path(exe) {
        log::log_error(&format!(
            "autostart refused: temporary path {}",
            exe.to_string_lossy()
        ));
        update_status(|s| {
            s.enabled = false;
            s.mechanism = "none".to_owned();
            s.path = Some(exe.to_string_lossy().into_owned());
            s.error = Some("temporary path".to_owned());
            s.temp_path_refused = true;
        });
        return TaskState::Error(0);
    }

    let elevated = is_elevated();
    let state = query_fresh(exe);
    if let Some(cache) = QUERY_CACHE.get_or_init(|| Mutex::new(None)).lock().ok().as_deref_mut() {
        *cache = Some((Instant::now(), state.clone()));
    }

    match state {
        TaskState::Matches => {
            log::log_info(&format!("autostart ok path={}", exe.to_string_lossy()));
            update_status(|s| {
                s.enabled = true;
                s.mechanism = "task".to_owned();
                s.path = Some(exe.to_string_lossy().into_owned());
                s.error = None;
                s.needs_admin = false;
                s.temp_path_refused = false;
            });
            TaskState::Matches
        }
        TaskState::Elsewhere(ref old) => {
            if elevated {
                if register(exe).is_ok() {
                    log::log_info(&format!(
                        "autostart repaired old={} new={}",
                        old.to_string_lossy(),
                        exe.to_string_lossy()
                    ));
                    return TaskState::Matches;
                }
            } else {
                log::log_warn(&format!(
                    "autostart points elsewhere old={} current={} (needs admin)",
                    old.to_string_lossy(),
                    exe.to_string_lossy()
                ));
                update_status(|s| {
                    s.enabled = false;
                    s.mechanism = "task".to_owned();
                    s.path = Some(old.to_string_lossy().into_owned());
                    s.needs_admin = true;
                });
            }
            state
        }
        TaskState::Missing => {
            if elevated {
                if register(exe).is_ok() {
                    log::log_info(&format!("autostart created path={}", exe.to_string_lossy()));
                    return TaskState::Matches;
                }
            } else if let Some(run_val) = read_run_key() {
                let p = PathBuf::from(&run_val);
                let ok = same_path(&p, exe);
                update_status(|s| {
                    s.enabled = ok;
                    s.mechanism = "run_key".to_owned();
                    s.path = Some(run_val);
                    s.needs_admin = false;
                });
                if ok {
                    log::log_info("autostart ok via HKCU Run");
                }
            } else {
                log::log_warn("autostart missing (needs admin)");
                update_status(|s| {
                    s.enabled = false;
                    s.mechanism = "none".to_owned();
                    s.needs_admin = true;
                });
            }
            state
        }
        TaskState::Disabled => {
            if elevated {
                if register(exe).is_ok() {
                    log::log_info("autostart re-enabled");
                    return TaskState::Matches;
                }
            } else {
                log::log_warn("autostart disabled (needs admin)");
                update_status(|s| {
                    s.enabled = false;
                    s.mechanism = "task".to_owned();
                    s.needs_admin = true;
                });
            }
            state
        }
        TaskState::Error(c) => {
            log::log_error(&format!("autostart query failed code={c}"));
            update_status(|s| {
                s.error = Some(format!("query failed code={c}"));
            });
            state
        }
    }
}

pub fn is_enabled_cached(exe: &Path) -> bool {
    if query(exe) == TaskState::Matches {
        return true;
    }
    if let Some(val) = read_run_key() {
        return same_path(Path::new(&val), exe);
    }
    false
}

pub fn set_enabled(on: bool, exe: &Path) -> Result<(), String> {
    if !on {
        return unregister();
    }
    if is_temporary_path(exe) {
        let msg = format!(
            "autostart refused: temporary path {} (move aespeaker-server.exe to a permanent folder such as C:\\AESpeaker and start it again)",
            exe.to_string_lossy()
        );
        log::log_error(&msg);
        update_status(|s| {
            s.temp_path_refused = true;
            s.error = Some(msg.clone());
        });
        return Err(msg);
    }
    if register(exe).is_ok() {
        log::log_info(&format!("autostart enabled via task path={}", exe.to_string_lossy()));
        return Ok(());
    }
    match write_run_key(exe) {
        Ok(()) => {
            log::log_info(&format!("autostart enabled via HKCU Run path={}", exe.to_string_lossy()));
            update_status(|s| {
                s.enabled = true;
                s.mechanism = "run_key".to_owned();
                s.path = Some(exe.to_string_lossy().into_owned());
                s.error = None;
                s.needs_admin = false;
            });
            invalidate_cache();
            Ok(())
        }
        Err(e) => {
            log::log_error(&format!("autostart run_key fallback failed: {e}"));
            Err(e)
        }
    }
}
