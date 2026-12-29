#[cfg(windows)]
use windows::Win32::UI::Input::KeyboardAndMouse::{
    INPUT, INPUT_0, INPUT_KEYBOARD, KEYBD_EVENT_FLAGS, KEYBDINPUT, KEYEVENTF_KEYUP,
    KEYEVENTF_UNICODE, SendInput, VIRTUAL_KEY, VK_BACK, VK_CONTROL, VK_DELETE, VK_DOWN, VK_END,
    VK_ESCAPE, VK_HOME, VK_LEFT, VK_MENU, VK_RETURN, VK_RIGHT, VK_SPACE, VK_TAB, VK_UP,
};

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
fn send_inputs(inputs: &[INPUT]) -> Result<(), String> {
    if inputs.is_empty() {
        return Ok(());
    }
    let sent = unsafe { SendInput(inputs, std::mem::size_of::<INPUT>() as i32) };
    if sent != inputs.len() as u32 {
        return Err(format!(
            "SendInput accepted {sent}/{} events (active window may be elevated)",
            inputs.len()
        ));
    }
    Ok(())
}

#[cfg(windows)]
fn tap_vk(vk: VIRTUAL_KEY) -> Result<(), String> {
    send_inputs(&[
        key_event(0, KEYBD_EVENT_FLAGS(0), vk),
        key_event(0, KEYEVENTF_KEYUP, vk),
    ])
}

#[cfg(windows)]
pub fn inject_text(text: &str) -> Result<(), String> {
    let mut inputs: Vec<INPUT> = Vec::with_capacity(64);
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
            send_inputs(&inputs)?;
            inputs.clear();
        }
    }
    send_inputs(&inputs)
}

#[cfg(windows)]
pub fn inject_backspace(count: u32) -> Result<(), String> {
    let n = count.clamp(1, 200) as usize;
    let mut inputs = Vec::with_capacity(n * 2);
    for _ in 0..n {
        inputs.push(key_event(0, KEYBD_EVENT_FLAGS(0), VK_BACK));
        inputs.push(key_event(0, KEYEVENTF_KEYUP, VK_BACK));
    }
    send_inputs(&inputs)
}

#[cfg(windows)]
pub fn inject_named_key(name: &str) -> Result<(), String> {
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
pub fn inject_combo(combo: &str) -> Result<(), String> {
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
pub fn inject_text(_text: &str) -> Result<(), String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_backspace(_count: u32) -> Result<(), String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_named_key(_name: &str) -> Result<(), String> {
    Err("Keyboard injection is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn inject_combo(_combo: &str) -> Result<(), String> {
    Err("Keyboard injection is Windows-only.".into())
}
