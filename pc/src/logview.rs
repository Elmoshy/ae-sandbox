use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicIsize, AtomicU64, Ordering};
use std::sync::OnceLock;

use crate::log;

const TIMER_ID: usize = 1;
const EM_SETSEL: u32 = 0x00B1;
const EM_REPLACESEL: u32 = 0x00C2;
const EM_SETLIMITTEXT: u32 = 0x00C5;
const CLEAR_ID: u32 = 2001;
const MAX_VIEW_BYTES: u64 = 2 * 1024 * 1024;

static LOG_HWND: AtomicIsize = AtomicIsize::new(0);
static LOG_EDIT: AtomicIsize = AtomicIsize::new(0);
static LOG_INFO: AtomicIsize = AtomicIsize::new(0);
static LOG_OFFSET: AtomicU64 = AtomicU64::new(0);
static LOG_CLASS_READY: AtomicBool = AtomicBool::new(false);
static LOG_PATH: OnceLock<PathBuf> = OnceLock::new();

fn path() -> PathBuf {
    LOG_PATH.get().cloned().unwrap_or_else(log::log_path)
}

fn read_whole() -> String {
    let Ok(mut f) = File::open(path()) else {
        return String::new();
    };
    let len = f.metadata().map(|m| m.len()).unwrap_or(0);
    if len > MAX_VIEW_BYTES {
        let _ = f.seek(SeekFrom::Start(len - MAX_VIEW_BYTES));
    }
    let mut buf = Vec::new();
    let _ = f.read_to_end(&mut buf);
    String::from_utf8_lossy(&buf).into_owned()
}

fn read_delta(offset: u64) -> Option<String> {
    let mut f = File::open(path()).ok()?;
    let len = f.metadata().ok()?.len();
    if len < offset {
        return None;
    }
    if len == offset {
        return Some(String::new());
    }
    f.seek(SeekFrom::Start(offset)).ok()?;
    let mut buf = Vec::new();
    f.read_to_end(&mut buf).ok()?;
    Some(String::from_utf8_lossy(&buf).into_owned())
}

fn size_line() -> String {
    let mb = |b: u64| (b as f64) / (1024.0 * 1024.0);
    let cap = mb(log::MAX_LOG_BYTES);
    format!(
        "{}   |   {:.2} MB of {:.2} MB   |   {} files max, {:.2} MB total",
        path().display(),
        mb(log::current_size()),
        cap,
        log::MAX_LOG_FILES,
        cap * (log::MAX_LOG_FILES as f64)
    )
}

pub fn open(log_path: &PathBuf) {
    let _ = LOG_PATH.set(log_path.clone());
    #[cfg(windows)]
    unsafe {
        open_window();
    }
}

#[cfg(windows)]
unsafe fn hwnd_of(value: isize) -> windows::Win32::Foundation::HWND {
    windows::Win32::Foundation::HWND(value as *mut core::ffi::c_void)
}

#[cfg(windows)]
unsafe fn edit_hwnd() -> Option<windows::Win32::Foundation::HWND> {
    let e = LOG_EDIT.load(Ordering::Relaxed);
    if e == 0 { None } else { Some(hwnd_of(e)) }
}

#[cfg(windows)]
unsafe fn open_window() {
    use windows::core::w;
    use windows::Win32::Foundation::{HWND, WPARAM};
    use windows::Win32::System::LibraryLoader::GetModuleHandleW;
    use windows::Win32::UI::WindowsAndMessaging::{
        CreateWindowExW, IsWindow, RegisterClassW, SendMessageW, SetForegroundWindow, SetTimer,
        ShowWindow, WINDOW_EX_STYLE, WNDCLASSW, WS_OVERLAPPEDWINDOW, SW_SHOWNORMAL,
    };

    let existing = LOG_HWND.load(Ordering::Relaxed);
    if existing != 0 {
        let hwnd = HWND(existing as *mut core::ffi::c_void);
        if IsWindow(Some(hwnd)).as_bool() {
            let _ = ShowWindow(hwnd, SW_SHOWNORMAL);
            let _ = SetForegroundWindow(hwnd);
            return;
        }
        LOG_HWND.store(0, Ordering::Relaxed);
    }
    let Ok(hinst) = GetModuleHandleW(None) else {
        return;
    };
    if !LOG_CLASS_READY.swap(true, Ordering::Relaxed) {
        let cls = WNDCLASSW {
            lpfnWndProc: Some(wndproc),
            hInstance: hinst.into(),
            lpszClassName: w!("AESandboxLog"),
            ..Default::default()
        };
        let _ = RegisterClassW(&cls);
    }
    let Ok(hwnd) = CreateWindowExW(
        WINDOW_EX_STYLE(0),
        w!("AESandboxLog"),
        w!("Æ SANDBOX · Live log"),
        WS_OVERLAPPEDWINDOW,
        140,
        120,
        920,
        640,
        None,
        None,
        Some(hinst.into()),
        None,
    ) else {
        return;
    };

    build_children(hwnd, hinst.into());
    let _ = ShowWindow(hwnd, SW_SHOWNORMAL);
    let _ = SetForegroundWindow(hwnd);
    let _ = SetTimer(Some(hwnd), TIMER_ID, 700, None);
    if let Some(edit) = edit_hwnd() {
        let _ = SendMessageW(edit, EM_SETLIMITTEXT, Some(WPARAM(4 * 1024 * 1024)), None);
    }
    reload();
}

#[cfg(windows)]
unsafe fn build_children(
    hwnd: windows::Win32::Foundation::HWND,
    hinst: windows::Win32::Foundation::HINSTANCE,
) {
    use windows::core::{PCWSTR, w};
    use windows::Win32::UI::WindowsAndMessaging::{
        BS_PUSHBUTTON, CreateWindowExW, ES_AUTOVSCROLL, ES_MULTILINE, ES_READONLY, HMENU,
        WINDOW_EX_STYLE, WINDOW_STYLE, WS_BORDER, WS_CHILD, WS_TABSTOP, WS_VISIBLE, WS_VSCROLL,
    };

    let info_text = size_line();
    let info_wide = wide(&info_text);
    let clear_wide = wide("Clear");
    let edit_style = WINDOW_STYLE((ES_MULTILINE | ES_AUTOVSCROLL | ES_READONLY) as u32);

    if let Ok(info) = CreateWindowExW(
        WINDOW_EX_STYLE(0),
        w!("STATIC"),
        PCWSTR(info_wide.as_ptr()),
        WS_CHILD | WS_VISIBLE,
        14,
        10,
        870,
        20,
        Some(hwnd),
        None,
        Some(hinst),
        None,
    ) {
        LOG_INFO.store(info.0 as isize, Ordering::Relaxed);
    }
    if let Ok(edit) = CreateWindowExW(
        WINDOW_EX_STYLE(0),
        w!("EDIT"),
        w!(""),
        WS_CHILD | WS_VISIBLE | WS_VSCROLL | WS_BORDER | edit_style,
        14,
        36,
        870,
        500,
        Some(hwnd),
        None,
        Some(hinst),
        None,
    ) {
        LOG_EDIT.store(edit.0 as isize, Ordering::Relaxed);
    }
    let _ = CreateWindowExW(
        WINDOW_EX_STYLE(0),
        w!("BUTTON"),
        PCWSTR(clear_wide.as_ptr()),
        WS_CHILD | WS_VISIBLE | WS_TABSTOP | WINDOW_STYLE(BS_PUSHBUTTON as u32),
        14,
        550,
        120,
        30,
        Some(hwnd),
        Some(HMENU(CLEAR_ID as isize as *mut core::ffi::c_void)),
        Some(hinst),
        None,
    );
    LOG_HWND.store(hwnd.0 as isize, Ordering::Relaxed);
}

#[cfg(windows)]
fn wide(text: &str) -> Vec<u16> {
    text.encode_utf16().chain(std::iter::once(0)).collect()
}

#[cfg(windows)]
unsafe fn set_text(hwnd: windows::Win32::Foundation::HWND, text: &str) {
    use windows::core::PCWSTR;
    use windows::Win32::UI::WindowsAndMessaging::SetWindowTextW;
    let wide = wide(text);
    let _ = SetWindowTextW(hwnd, PCWSTR(wide.as_ptr()));
}

#[cfg(windows)]
unsafe fn scroll_to_end(hwnd: windows::Win32::Foundation::HWND) {
    use windows::Win32::Foundation::{LPARAM, WPARAM};
    use windows::Win32::UI::WindowsAndMessaging::{SB_BOTTOM, SendMessageW, WM_VSCROLL};
    let _ = SendMessageW(
        hwnd,
        WM_VSCROLL,
        Some(WPARAM(SB_BOTTOM.0 as usize)),
        Some(LPARAM(0)),
    );
}

#[cfg(windows)]
unsafe fn append_text(text: &str) {
    use windows::Win32::Foundation::{LPARAM, WPARAM};
    use windows::Win32::UI::WindowsAndMessaging::SendMessageW;

    let Some(edit) = edit_hwnd() else {
        return;
    };
    let wide = wide(text);
    let _ = SendMessageW(edit, EM_SETSEL, Some(WPARAM(usize::MAX)), Some(LPARAM(-1)));
    let _ = SendMessageW(
        edit,
        EM_REPLACESEL,
        Some(WPARAM(0)),
        Some(LPARAM(wide.as_ptr() as isize)),
    );
    scroll_to_end(edit);
}

#[cfg(windows)]
unsafe fn refresh_info() {
    let info = LOG_INFO.load(Ordering::Relaxed);
    if info != 0 {
        set_text(hwnd_of(info), &size_line());
    }
}

#[cfg(windows)]
unsafe fn reload() {
    let text = read_whole();
    if let Some(edit) = edit_hwnd() {
        set_text(edit, &text);
        scroll_to_end(edit);
    }
    LOG_OFFSET.store(text.len() as u64, Ordering::Relaxed);
    refresh_info();
}

#[cfg(windows)]
unsafe fn pump() {
    let offset = LOG_OFFSET.load(Ordering::Relaxed);
    match read_delta(offset) {
        Some(delta) => {
            if !delta.is_empty() {
                append_text(&delta);
                LOG_OFFSET.store(offset + delta.len() as u64, Ordering::Relaxed);
            }
            refresh_info();
        }
        None => reload(),
    }
}

#[cfg(windows)]
unsafe extern "system" fn wndproc(
    hwnd: windows::Win32::Foundation::HWND,
    msg: u32,
    wparam: windows::Win32::Foundation::WPARAM,
    lparam: windows::Win32::Foundation::LPARAM,
) -> windows::Win32::Foundation::LRESULT {
    use windows::Win32::Foundation::LRESULT;
    use windows::Win32::UI::WindowsAndMessaging::{
        DefWindowProcW, DestroyWindow, KillTimer, MoveWindow, WM_CLOSE, WM_COMMAND, WM_DESTROY,
        WM_SIZE, WM_TIMER,
    };

    match msg {
        WM_TIMER => {
            pump();
            LRESULT(0)
        }
        WM_SIZE => {
            let w = (lparam.0 & 0xFFFF) as i32;
            let h = ((lparam.0 >> 16) & 0xFFFF) as i32;
            let edit = LOG_EDIT.load(Ordering::Relaxed);
            if edit != 0 {
                let _ = MoveWindow(
                    hwnd_of(edit),
                    14,
                    36,
                    (w - 28).max(200),
                    (h - 106).max(120),
                    true,
                );
            }
            let info = LOG_INFO.load(Ordering::Relaxed);
            if info != 0 {
                let _ = MoveWindow(hwnd_of(info), 14, 10, (w - 28).max(200), 20, true);
            }
            LRESULT(0)
        }
        WM_COMMAND => {
            if (wparam.0 & 0xFFFF) as u32 == CLEAR_ID {
                log::clear();
                reload();
                return LRESULT(0);
            }
            DefWindowProcW(hwnd, msg, wparam, lparam)
        }
        WM_CLOSE => {
            let _ = DestroyWindow(hwnd);
            LRESULT(0)
        }
        WM_DESTROY => {
            let _ = KillTimer(Some(hwnd), TIMER_ID);
            LOG_HWND.store(0, Ordering::Relaxed);
            LOG_EDIT.store(0, Ordering::Relaxed);
            LOG_INFO.store(0, Ordering::Relaxed);
            LRESULT(0)
        }
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}
