use crate::{audio_in, autostart, guard, log, logview, photo, vbcable};
use std::collections::HashSet;
use std::path::PathBuf;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

#[cfg(windows)]
use std::sync::{Mutex, OnceLock};
#[cfg(windows)]
use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, POINT, WPARAM};
#[cfg(windows)]
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
#[cfg(windows)]
use windows::Win32::UI::Shell::{
    NIF_ICON, NIF_INFO, NIF_MESSAGE, NIF_TIP, NIIF_INFO, NIIF_WARNING, NIM_ADD, NIM_DELETE, NIM_MODIFY,
    NOTIFYICONDATAW, ShellExecuteW, Shell_NotifyIconW,
};
#[cfg(windows)]
use windows::Win32::UI::WindowsAndMessaging::{
    AppendMenuW, CreatePopupMenu, CreateWindowExW, DefWindowProcW, DestroyMenu, DispatchMessageW,
    GetCursorPos, GetMessageW, LoadIconW, MF_CHECKED, MF_GRAYED, MF_SEPARATOR, MF_STRING, MSG,
    PostMessageW, PostQuitMessage, RegisterClassW, SW_SHOWNORMAL, SetForegroundWindow,
    TPM_RETURNCMD, TPM_RIGHTBUTTON, TrackPopupMenu, TranslateMessage, WINDOW_EX_STYLE,
    WM_CONTEXTMENU, WM_DESTROY, WM_NULL, WM_RBUTTONUP, WM_USER, WNDCLASSW, WS_OVERLAPPED,
};
#[cfg(windows)]
use windows::core::{PCWSTR, w};

#[cfg(windows)]
const WM_TRAY: u32 = WM_USER + 1;
#[cfg(windows)]
const MENU_STATUS: u32 = 1001;
#[cfg(windows)]
const MENU_OPEN_LOG: u32 = 1002;
#[cfg(windows)]
const MENU_QUIT: u32 = 1003;
#[cfg(windows)]
const MENU_AUTOSTART: u32 = 1004;
#[cfg(windows)]
const MENU_INSTALL_VB: u32 = 1005;
#[cfg(windows)]
const MENU_LOG_PATH: u32 = 1006;
#[cfg(windows)]
const MENU_RESTART: u32 = 1007;
#[cfg(windows)]
const MENU_OPEN_PICTURES: u32 = 1008;

#[cfg(windows)]
struct TrayState {
    hwnd: isize,
    stop: Arc<AtomicBool>,
    log_path: PathBuf,
    status_path: PathBuf,
    exe_path: PathBuf,
    on_restart: Option<Box<dyn Fn() + Send + 'static>>,
    shown_balloons: HashSet<String>,
}

#[cfg(windows)]
static TRAY_STATE: OnceLock<Mutex<TrayState>> = OnceLock::new();

#[cfg(windows)]
fn copy_wide<const N: usize>(dst: &mut [u16; N], text: &str) {
    dst.fill(0);
    for (i, u) in text.encode_utf16().take(N - 1).enumerate() {
        dst[i] = u;
    }
}

#[cfg(windows)]
fn to_wide_null(text: &str) -> Vec<u16> {
    text.encode_utf16().chain(std::iter::once(0)).collect()
}

#[cfg(windows)]
pub fn open_path_public(path: &PathBuf) {
    open_path(path);
}

#[cfg(not(windows))]
pub fn open_path_public(_path: &PathBuf) {}

#[cfg(windows)]
fn open_path(path: &PathBuf) {
    let wide = to_wide_null(&path.to_string_lossy());
    unsafe {
        let _ = ShellExecuteW(
            None,
            w!("open"),
            PCWSTR(wide.as_ptr()),
            None,
            None,
            SW_SHOWNORMAL,
        );
    }
}

#[cfg(windows)]
pub fn update_tooltip(text: &str) {
    let Some(state_lock) = TRAY_STATE.get() else {
        return;
    };
    let Ok(state) = state_lock.lock() else {
        return;
    };
    if state.hwnd == 0 {
        return;
    }
    let mut nid = NOTIFYICONDATAW::default();
    nid.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
    nid.hWnd = HWND(state.hwnd as *mut _);
    nid.uID = 1;
    nid.uFlags = NIF_TIP;
    copy_wide(&mut nid.szTip, text);
    unsafe {
        let _ = Shell_NotifyIconW(NIM_MODIFY, &nid);
    }
}

#[cfg(windows)]
pub fn show_balloon(title: &str, message: &str) {
    let Some(state_lock) = TRAY_STATE.get() else {
        return;
    };
    let hwnd = state_lock.lock().map(|s| s.hwnd).unwrap_or(0);
    if hwnd == 0 {
        return;
    }
    let mut nid = NOTIFYICONDATAW::default();
    nid.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
    nid.hWnd = HWND(hwnd as *mut _);
    nid.uID = 1;
    nid.uFlags = NIF_INFO;
    nid.dwInfoFlags = NIIF_INFO;
    copy_wide(&mut nid.szInfoTitle, title);
    copy_wide(&mut nid.szInfo, message);
    unsafe {
        let _ = Shell_NotifyIconW(NIM_MODIFY, &nid);
    }
}

#[cfg(windows)]
pub fn show_balloon_once(key: &str, message: &str) {
    let Some(state_lock) = TRAY_STATE.get() else {
        return;
    };
    let hwnd = {
        let Ok(mut state) = state_lock.lock() else {
            return;
        };
        if state.hwnd == 0 || !state.shown_balloons.insert(key.to_owned()) {
            return;
        }
        state.hwnd
    };
    let mut nid = NOTIFYICONDATAW::default();
    nid.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
    nid.hWnd = HWND(hwnd as *mut _);
    nid.uID = 1;
    nid.uFlags = NIF_INFO;
    nid.dwInfoFlags = NIIF_WARNING;
    copy_wide(&mut nid.szInfoTitle, "Æ SANDBOX");
    copy_wide(&mut nid.szInfo, message);
    unsafe {
        let _ = Shell_NotifyIconW(NIM_MODIFY, &nid);
    }
}

#[cfg(windows)]
unsafe extern "system" fn wndproc(hwnd: HWND, msg: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    if msg == WM_TRAY {
        let ev = (lparam.0 & 0xFFFF) as u32;
        if ev == WM_RBUTTONUP || ev == WM_CONTEXTMENU {
            if let Ok(menu) = CreatePopupMenu() {
                let (exe_path, log_str) = TRAY_STATE
                    .get()
                    .and_then(|l| l.lock().ok())
                    .map(|s| (s.exe_path.clone(), s.log_path.to_string_lossy().into_owned()))
                    .unwrap_or_default();

                let auto_st = autostart::current_status();
                let auto_enabled = autostart::is_enabled_cached(&exe_path);
                let auto_label = if auto_st.temp_path_refused {
                    "Move the exe out of Downloads first"
                } else if auto_st.needs_admin && !auto_enabled {
                    "Start with Windows (needs admin)"
                } else {
                    "Start with Windows"
                };
                let auto_wide = to_wide_null(auto_label);
                let auto_flags = if auto_enabled {
                    MF_STRING | MF_CHECKED
                } else {
                    MF_STRING
                };
                let _ = AppendMenuW(menu, auto_flags, MENU_AUTOSTART as usize, PCWSTR(auto_wide.as_ptr()));

                if !audio_in::probe_devices_summary().has_vb_cable {
                    let _ = AppendMenuW(menu, MF_STRING, MENU_INSTALL_VB as usize, w!("Install VB-CABLE"));
                }

                let _ = AppendMenuW(menu, MF_SEPARATOR, 0, None);
                let log_wide = to_wide_null(&log_str);
                let _ = AppendMenuW(menu, MF_STRING | MF_GRAYED, MENU_LOG_PATH as usize, PCWSTR(log_wide.as_ptr()));
                let _ = AppendMenuW(menu, MF_STRING, MENU_OPEN_PICTURES as usize, w!("Open Pictures"));
                let _ = AppendMenuW(menu, MF_STRING, MENU_OPEN_LOG as usize, w!("Live log"));
                let _ = AppendMenuW(menu, MF_STRING, MENU_STATUS as usize, w!("Status"));

                if guard::safe_mode() {
                    let _ = AppendMenuW(menu, MF_SEPARATOR, 0, None);
                    let _ = AppendMenuW(menu, MF_STRING, MENU_RESTART as usize, w!("Restart"));
                }

                let _ = AppendMenuW(menu, MF_SEPARATOR, 0, None);
                let _ = AppendMenuW(menu, MF_STRING, MENU_QUIT as usize, w!("Quit"));

                let mut pt = POINT::default();
                let _ = GetCursorPos(&mut pt);
                let _ = SetForegroundWindow(hwnd);
                let cmd = TrackPopupMenu(
                    menu,
                    TPM_RETURNCMD | TPM_RIGHTBUTTON,
                    pt.x,
                    pt.y,
                    Some(0),
                    hwnd,
                    None,
                );
                let _ = PostMessageW(Some(hwnd), WM_NULL, WPARAM(0), LPARAM(0));
                let _ = DestroyMenu(menu);
                let choice = cmd.0 as u32;

                match choice {
                    MENU_AUTOSTART => {
                        let currently = autostart::is_enabled_cached(&exe_path);
                        if currently {
                            let _ = autostart::set_enabled(false, &exe_path);
                        } else if autostart::is_temporary_path(&exe_path) {
                            let _ = autostart::set_enabled(true, &exe_path);
                            show_balloon_once("temp_path", "انقل الملف لفولدر ثابت الأول");
                        } else if autostart::is_elevated() {
                            if autostart::set_enabled(true, &exe_path).is_err() {
                                show_balloon_once(
                                    "autostart_err",
                                    "تعذر تسجيل بدء التشغيل التلقائي. شغّل البرنامج كمسؤول مرة واحدة",
                                );
                            }
                        } else if autostart::launch_elevated_setup(&exe_path).is_err() {
                            if autostart::set_enabled(true, &exe_path).is_err() {
                                show_balloon_once(
                                    "autostart_err",
                                    "تعذر تسجيل بدء التشغيل التلقائي. شغّل البرنامج كمسؤول مرة واحدة",
                                );
                            }
                        }
                    }
                    MENU_INSTALL_VB => {
                        if autostart::is_elevated() {
                            if vbcable::install_silent().is_err() {
                                if vbcable::installer_path().is_none() {
                                    show_balloon_once(
                                        "vb_missing",
                                        "ملف تثبيت VB-CABLE مش موجود جنب البرنامج",
                                    );
                                } else {
                                    show_balloon_once(
                                        "vb_failed",
                                        "تثبيت VB-CABLE فشل. البرنامج شغال بس المايك مش هيتوفر",
                                    );
                                }
                            }
                        } else if vbcable::installer_path().is_none() {
                            log::log_error("vbcable installer not found");
                            show_balloon_once(
                                "vb_missing",
                                "ملف تثبيت VB-CABLE مش موجود جنب البرنامج",
                            );
                        } else {
                            let _ = autostart::launch_elevated_setup(&exe_path);
                        }
                    }
                    MENU_STATUS => {
                        if let Some(st) = TRAY_STATE.get().and_then(|l| l.lock().ok()) {
                            open_path(&st.status_path);
                        }
                    }
                    MENU_OPEN_PICTURES => {
                        let dir = photo::pictures_dir(&photo::last_folder());
                        let _ = std::fs::create_dir_all(&dir);
                        open_path(&dir);
                    }
                    MENU_OPEN_LOG => {
                        if crate::loghttp::available() {
                            open_path_public(&PathBuf::from(format!(
                                "http://127.0.0.1:{}/",
                                crate::loghttp::LOG_HTTP_PORT
                            )));
                        } else if let Some(st) = TRAY_STATE.get().and_then(|l| l.lock().ok()) {
                            logview::open(&st.log_path);
                        }
                    }
                    MENU_RESTART => {
                        guard::clear_attempts();
                        if let Some(st) = TRAY_STATE.get().and_then(|l| l.lock().ok()) {
                            if let Some(cb) = st.on_restart.as_ref() {
                                cb();
                            }
                        }
                    }
                    MENU_QUIT => {
                        if let Some(st) = TRAY_STATE.get().and_then(|l| l.lock().ok()) {
                            st.stop.store(true, Ordering::Relaxed);
                        }
                        let mut nid = NOTIFYICONDATAW::default();
                        nid.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
                        nid.hWnd = hwnd;
                        nid.uID = 1;
                        let _ = Shell_NotifyIconW(NIM_DELETE, &nid);
                        PostQuitMessage(0);
                    }
                    _ => {}
                }
            }
            return LRESULT(0);
        }
    } else if msg == WM_DESTROY {
        PostQuitMessage(0);
        return LRESULT(0);
    }
    DefWindowProcW(hwnd, msg, wparam, lparam)
}

#[cfg(windows)]
pub fn run_tray(
    stop: Arc<AtomicBool>,
    log_path: PathBuf,
    status_path: PathBuf,
    exe_path: PathBuf,
    initial_tip: &str,
    on_restart: Option<Box<dyn Fn() + Send + 'static>>,
) {
    unsafe {
        let hinst = match GetModuleHandleW(None) {
            Ok(h) => h,
            Err(_) => {
                while !stop.load(Ordering::Relaxed) {
                    std::thread::sleep(std::time::Duration::from_millis(200));
                }
                return;
            }
        };
        let cls = WNDCLASSW {
            lpfnWndProc: Some(wndproc),
            hInstance: hinst.into(),
            lpszClassName: w!("AeSandboxTray"),
            ..Default::default()
        };
        let _ = RegisterClassW(&cls);
        let Ok(hwnd) = CreateWindowExW(
            WINDOW_EX_STYLE(0),
            w!("AeSandboxTray"),
            w!("Æ SANDBOX"),
            WS_OVERLAPPED,
            0,
            0,
            0,
            0,
            None,
            None,
            Some(hinst.into()),
            None,
        ) else {
            return;
        };

        let _ = TRAY_STATE.set(Mutex::new(TrayState {
            hwnd: hwnd.0 as isize,
            stop,
            log_path,
            status_path,
            exe_path,
            on_restart,
            shown_balloons: HashSet::new(),
        }));

        let mut nid = NOTIFYICONDATAW::default();
        nid.cbSize = std::mem::size_of::<NOTIFYICONDATAW>() as u32;
        nid.hWnd = hwnd;
        nid.uID = 1;
        nid.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
        nid.uCallbackMessage = WM_TRAY;
        if let Ok(icon) = LoadIconW(Some(hinst.into()), PCWSTR(1 as *const u16)) {
            nid.hIcon = icon;
        }
        copy_wide(&mut nid.szTip, initial_tip);
        let _ = Shell_NotifyIconW(NIM_ADD, &nid);

        let st = autostart::current_status();
        if st.temp_path_refused {
            show_balloon_once("temp_path", "انقل الملف لفولدر ثابت الأول");
        } else if st.needs_admin {
            show_balloon_once(
                "autostart_admin",
                "تعذر تسجيل بدء التشغيل التلقائي. شغّل البرنامج كمسؤول مرة واحدة",
            );
        }
        if guard::safe_mode() {
            show_balloon_once("safe_mode", "البرنامج اتوقف بعد أعطال متكررة. افتح اللوج");
        }

        let mut msg = MSG::default();
        while GetMessageW(&mut msg, None, 0, 0).as_bool() {
            let _ = TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }

        let _ = Shell_NotifyIconW(NIM_DELETE, &nid);
    }
}

#[cfg(not(windows))]
pub fn update_tooltip(_text: &str) {}

#[cfg(not(windows))]
pub fn show_balloon(_title: &str, _message: &str) {}

#[cfg(not(windows))]
pub fn show_balloon_once(_key: &str, _message: &str) {}

#[cfg(not(windows))]
pub fn run_tray(
    stop: Arc<AtomicBool>,
    _log_path: PathBuf,
    _status_path: PathBuf,
    _exe_path: PathBuf,
    _initial_tip: &str,
    _on_restart: Option<Box<dyn Fn() + Send + 'static>>,
) {
    while !stop.load(Ordering::Relaxed) {
        std::thread::sleep(std::time::Duration::from_millis(200));
    }
}
