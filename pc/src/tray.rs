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
    NIF_ICON, NIF_MESSAGE, NIF_TIP, NIM_ADD, NIM_DELETE, NIM_MODIFY, NOTIFYICONDATAW,
    ShellExecuteW, Shell_NotifyIconW,
};
#[cfg(windows)]
use windows::Win32::UI::WindowsAndMessaging::{
    AppendMenuW, CreatePopupMenu, CreateWindowExW, DefWindowProcW, DestroyMenu, DispatchMessageW,
    GetCursorPos, GetMessageW, LoadIconW, MF_STRING, MSG, PostMessageW, PostQuitMessage,
    RegisterClassW, SW_SHOWNORMAL, SetForegroundWindow, TPM_RETURNCMD, TPM_RIGHTBUTTON,
    TrackPopupMenu, TranslateMessage, WINDOW_EX_STYLE, WM_CONTEXTMENU, WM_DESTROY, WM_NULL,
    WM_RBUTTONUP, WM_USER, WNDCLASSW, WS_OVERLAPPED,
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
struct TrayState {
    hwnd: isize,
    stop: Arc<AtomicBool>,
    log_path: PathBuf,
    status_path: PathBuf,
}

#[cfg(windows)]
static TRAY_STATE: OnceLock<Mutex<TrayState>> = OnceLock::new();

#[cfg(windows)]
fn copy_tip(dst: &mut [u16; 128], text: &str) {
    dst.fill(0);
    for (i, u) in text.encode_utf16().take(127).enumerate() {
        dst[i] = u;
    }
}

#[cfg(windows)]
fn open_path(path: &PathBuf) {
    let wide: Vec<u16> = path
        .to_string_lossy()
        .encode_utf16()
        .chain(std::iter::once(0))
        .collect();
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
    copy_tip(&mut nid.szTip, text);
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
                let _ = AppendMenuW(menu, MF_STRING, MENU_STATUS as usize, w!("Status"));
                let _ = AppendMenuW(menu, MF_STRING, MENU_OPEN_LOG as usize, w!("Open log"));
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
                if let Some(lock) = TRAY_STATE.get() {
                    if let Ok(st) = lock.lock() {
                        match choice {
                            MENU_STATUS => open_path(&st.status_path),
                            MENU_OPEN_LOG => open_path(&st.log_path),
                            MENU_QUIT => {
                                st.stop.store(true, Ordering::Relaxed);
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
pub fn run_tray(stop: Arc<AtomicBool>, log_path: PathBuf, status_path: PathBuf, initial_tip: &str) {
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
            lpszClassName: w!("AESpeakerTray"),
            ..Default::default()
        };
        let _ = RegisterClassW(&cls);
        let Ok(hwnd) = CreateWindowExW(
            WINDOW_EX_STYLE(0),
            w!("AESpeakerTray"),
            w!("ÆSpeaker"),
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
        copy_tip(&mut nid.szTip, initial_tip);
        let _ = Shell_NotifyIconW(NIM_ADD, &nid);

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
pub fn run_tray(stop: Arc<AtomicBool>, _log_path: PathBuf, _status_path: PathBuf, _initial_tip: &str) {
    while !stop.load(Ordering::Relaxed) {
        std::thread::sleep(std::time::Duration::from_millis(200));
    }
}
