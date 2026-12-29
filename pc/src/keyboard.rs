pub struct KeyResult {
    pub accepted: u32,
    pub requested: u32,
    pub window_title: String,
    pub window_pid: u32,
}

#[cfg(windows)]
use windows::Win32::Foundation::GetLastError;
#[cfg(windows)]
use windows::Win32::UI::Input::KeyboardAndMouse::{
    INPUT, INPUT_0, INPUT_KEYBOARD, KEYBD_EVENT_FLAGS, KEYBDINPUT, KEYEVENTF_KEYUP,
    KEYEVENTF_UNICODE, SendInput, VIRTUAL_KEY, VK_BACK, VK_CONTROL, VK_DELETE, VK_DOWN, VK_END,
    VK_ESCAPE, VK_HOME, VK_LEFT, VK_MENU, VK_RETURN, VK_RIGHT, VK_SPACE, VK_TAB, VK_UP,
};
#[cfg(windows)]
use windows::Win32::UI::WindowsAndMessaging::{
    GetForegroundWindow, GetWindowTextW, GetWindowThreadProcessId,
};

#[cfg(windows)]
pub fn foreground_window_info() -> (String, u32) {
    unsafe {
        let hwnd = GetForegroundWindow();
        if hwnd.0.is_null() {
            return (String::new(), 0);
        }
        let mut buf = [0u16; 256];
        let len = GetWindowTextW(hwnd, &mut buf);
        let title = if len > 0 {
            String::from_utf16_lossy(&buf[..len as usize])
        } else {
            String::new()
        };
        let mut pid: u32 = 0;
        GetWindowThreadProcessId(hwnd, Some(&mut pid));
        (title, pid)
    }
}

#[cfg(windows)]
fn key_event(scan: u16, flags: KEYBD_EVENT_FLAGS, vk: VIRTUAL_KEY) -> INPUT {
    INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT {
                wVk: vk,
                wScan: scan,
                dwFlags: flags,
                time: 0,
                dwExtraInfo: 0xAE52_0001,
            },
        },
    }
}

#[cfg(windows)]
fn send_inputs(inputs: &[INPUT]) -> Result<KeyResult, String> {
    let (window_title, window_pid) = foreground_window_info();
    if inputs.is_empty() {
        return Ok(KeyResult {
            accepted: 0,
            requested: 0,
            window_title,
            window_pid,
        });
    }
    let requested = inputs.len() as u32;
    let accepted = unsafe { SendInput(inputs, std::mem::size_of::<INPUT>() as i32) };
    if accepted != requested {
        let err = unsafe { GetLastError().0 };
        return Err(format!(
            "accepted {accepted}/{requested}, error {err}, window \"{window_title}\" (pid {window_pid})"
        ));
    }
    Ok(KeyResult {
        accepted,
        requested,
        window_title,
        window_pid,
    })
}

#[cfg(windows)]
fn tap_vk(vk: VIRTUAL_KEY) -> Result<KeyResult, String> {
    send_inputs(&[
        key_event(0, KEYBD_EVENT_FLAGS(0), vk),
        key_event(0, KEYEVENTF_KEYUP, vk),
    ])
}

#[cfg(windows)]
pub fn inject_text(text: &str) -> Result<KeyResult, String> {
    let mut inputs: Vec<INPUT> = Vec::with_capacity(64);
    let mut total_accepted = 0u32;
    let mut total_requested = 0u32;
    let mut last_title = String::new();
    let mut last_pid = 0u32;

    for ch in text.chars() {
        match ch {
            '\n' | '\r' => {
                inputs.push(key_event(0, KEYBD_EVENT_FLAGS(0), VK_RETURN));
                inputs.push(key_event(0, KEYEVENTF_KEYUP, VK_RETURN));
            }
            '\t' => {
                inputs.push(key_event(0, KEYBD_EVENT_FLAGS(0), VK_TAB));
                inputs.push(key_event(0, KEYEVENTF_KEYUP, VK_TAB));
            }
            '\u{8}' => {
                inputs.push(key_event(0, KEYBD_EVENT_FLAGS(0), VK_BACK));
                inputs.push(key_event(0, KEYEVENTF_KEYUP, VK_BACK));
            }
            _ => {
                let mut utf16 = [0u16; 2];
                for unit in ch.encode_utf16(&mut utf16) {
                    inputs.push(key_event(*unit, KEYEVENTF_UNICODE, VIRTUAL_KEY(0)));
                    inputs.push(key_event(
                        *unit,
                        KEYEVENTF_UNICODE | KEYEVENTF_KEYUP,
                        VIRTUAL_KEY(0),
                    ));
                }
            }
        }
        if inputs.len() >= 64 {
            let r = send_inputs(&inputs)?;
            total_accepted += r.accepted;
            total_requested += r.requested;
            last_title = r.window_title;
            last_pid = r.window_pid;
            inputs.clear();
        }
    }
    if !inputs.is_empty() {
        let r = send_inputs(&inputs)?;
        total_accepted += r.accepted;
        total_requested += r.requested;
        last_title = r.window_title;
        last_pid = r.window_pid;
    } else if last_title.is_empty() {
        let (t, p) = foreground_window_info();
        last_title = t;
        last_pid = p;
    }
    Ok(KeyResult {
        accepted: total_accepted,
        requested: total_requested,
        window_title: last_title,
        window_pid: last_pid,
    })
}

#[cfg(windows)]
pub fn inject_backspace(count: u32) -> Result<KeyResult, String> {
    let n = count.clamp(1, 200) as usize;
    let mut inputs = Vec::with_capacity(n * 2);
    for _ in 0..n {
        inputs.push(key_event(0, KEYBD_EVENT_FLAGS(0), VK_BACK));
        inputs.push(key_event(0, KEYEVENTF_KEYUP, VK_BACK));
    }
    send_inputs(&inputs)
}

#[cfg(windows)]
pub fn inject_named_key(name: &str) -> Result<KeyResult, String> {
    let vk = match name.to_ascii_lowercase().as_str() {
        "enter" | "return" => VK_RETURN,
        "tab" => VK_TAB,
        "esc" | "escape" => VK_ESCAPE,
        "space" => VK_SPACE,
        "backspace" | "back" => VK_BACK,
        "del" | "delete" => VK_DELETE,
        "up" => VK_UP,
        "down" => VK_DOWN,
        "left" => VK_LEFT,
        "right" => VK_RIGHT,
        "home" => VK_HOME,
        "end" => VK_END,
        other => return Err(format!("Unsupported key: {other}")),
    };
    tap_vk(vk)
}

#[cfg(windows)]
pub fn inject_combo(combo: &str) -> Result<KeyResult, String> {
    let (modifier, key) = match combo.to_ascii_lowercase().as_str() {
        "ctrl+a" => (VK_CONTROL, VIRTUAL_KEY(b'A' as u16)),
        "ctrl+c" => (VK_CONTROL, VIRTUAL_KEY(b'C' as u16)),
        "ctrl+v" => (VK_CONTROL, VIRTUAL_KEY(b'V' as u16)),
        "ctrl+x" => (VK_CONTROL, VIRTUAL_KEY(b'X' as u16)),
        "ctrl+z" => (VK_CONTROL, VIRTUAL_KEY(b'Z' as u16)),
        "ctrl+y" => (VK_CONTROL, VIRTUAL_KEY(b'Y' as u16)),
        "ctrl+s" => (VK_CONTROL, VIRTUAL_KEY(b'S' as u16)),
        "alt+tab" => (VK_MENU, VK_TAB),
        other => return Err(format!("Unsupported combo: {other}")),
    };
    send_inputs(&[
        key_event(0, KEYBD_EVENT_FLAGS(0), modifier),
        key_event(0, KEYBD_EVENT_FLAGS(0), key),
        key_event(0, KEYEVENTF_KEYUP, key),
        key_event(0, KEYEVENTF_KEYUP, modifier),
    ])
}

#[cfg(not(windows))]
pub fn foreground_window_info() -> (String, u32) {
    (String::new(), 0)
}
#[cfg(not(windows))]
pub fn inject_text(_text: &str) -> Result<KeyResult, String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_backspace(_count: u32) -> Result<KeyResult, String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_named_key(_name: &str) -> Result<KeyResult, String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_combo(_combo: &str) -> Result<KeyResult, String> {
    Err("Keyboard injection is Windows-only.".into())
}
