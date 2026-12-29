#[cfg(windows)]
use windows::Win32::Foundation::{LPARAM, WPARAM};
#[cfg(windows)]
use windows::Win32::Media::Audio::Endpoints::IAudioEndpointVolume;
#[cfg(windows)]
use windows::Win32::Media::Audio::{IMMDeviceEnumerator, MMDeviceEnumerator, eConsole, eRender};
#[cfg(windows)]
use windows::Win32::System::Com::{CLSCTX_ALL, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx};
#[cfg(windows)]
use windows::Win32::System::Power::SetSuspendState;
#[cfg(windows)]
use windows::Win32::System::Shutdown::LockWorkStation;
#[cfg(windows)]
use windows::Win32::UI::Input::KeyboardAndMouse::{
    INPUT, INPUT_0, INPUT_KEYBOARD, KEYBD_EVENT_FLAGS, KEYBDINPUT, KEYEVENTF_KEYUP, SendInput,
    VK_MEDIA_NEXT_TRACK, VK_MEDIA_PLAY_PAUSE, VK_MEDIA_PREV_TRACK,
};
#[cfg(windows)]
use windows::Win32::UI::WindowsAndMessaging::{
    HWND_BROADCAST, PostMessageW, SC_MONITORPOWER, WM_SYSCOMMAND,
};

#[cfg(windows)]
fn with_endpoint_volume<T>(f: impl FnOnce(&IAudioEndpointVolume) -> Result<T, String>) -> Result<T, String> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let enumerator: IMMDeviceEnumerator =
            CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)
                .map_err(|e| format!("MMDeviceEnumerator: {e}"))?;
        let device = enumerator
            .GetDefaultAudioEndpoint(eRender, eConsole)
            .map_err(|e| format!("Default render endpoint: {e}"))?;
        let vol: IAudioEndpointVolume = device
            .Activate(CLSCTX_ALL, None)
            .map_err(|e| format!("IAudioEndpointVolume: {e}"))?;
        f(&vol)
    }
}

#[cfg(windows)]
pub fn get_master_volume() -> (f32, bool) {
    with_endpoint_volume(|v| unsafe {
        let level = v.GetMasterVolumeLevelScalar().unwrap_or(1.0);
        let muted = v.GetMute().map(|b| b.as_bool()).unwrap_or(false);
        Ok((level, muted))
    })
    .unwrap_or((1.0, false))
}

#[cfg(windows)]
pub fn set_master_volume(level: f32) -> Result<(), String> {
    let clamped = level.clamp(0.0, 1.0);
    with_endpoint_volume(|v| unsafe {
        v.SetMasterVolumeLevelScalar(clamped, std::ptr::null())
            .map_err(|e| format!("SetMasterVolumeLevelScalar: {e}"))
    })
}

#[cfg(windows)]
pub fn set_master_mute(muted: bool) -> Result<(), String> {
    with_endpoint_volume(|v| unsafe {
        v.SetMute(muted, std::ptr::null())
            .map_err(|e| format!("SetMute: {e}"))
    })
}

#[cfg(windows)]
pub fn send_media_action(action: &str) -> Result<(), String> {
    let vk = match action {
        "play_pause" => VK_MEDIA_PLAY_PAUSE,
        "next" => VK_MEDIA_NEXT_TRACK,
        "prev" => VK_MEDIA_PREV_TRACK,
        other => return Err(format!("Unknown media action: {other}")),
    };
    let inputs = [
        INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 {
                ki: KEYBDINPUT {
                    wVk: vk,
                    wScan: 0,
                    dwFlags: KEYBD_EVENT_FLAGS(0),
                    time: 0,
                    dwExtraInfo: 0xAE52_0002,
                },
            },
        },
        INPUT {
            r#type: INPUT_KEYBOARD,
            Anonymous: INPUT_0 {
                ki: KEYBDINPUT {
                    wVk: vk,
                    wScan: 0,
                    dwFlags: KEYEVENTF_KEYUP,
                    time: 0,
                    dwExtraInfo: 0xAE52_0002,
                },
            },
        },
    ];
    let sent = unsafe { SendInput(&inputs, std::mem::size_of::<INPUT>() as i32) };
    if sent != 2 {
        return Err("Windows rejected media key event.".into());
    }
    Ok(())
}

#[cfg(windows)]
pub fn send_power_action(action: &str) -> Result<(), String> {
    match action {
        "lock" => unsafe {
            LockWorkStation().map_err(|e| format!("LockWorkStation failed: {e}"))
        },
        "screen_off" => unsafe {
            PostMessageW(
                Some(HWND_BROADCAST),
                WM_SYSCOMMAND,
                WPARAM(SC_MONITORPOWER as usize),
                LPARAM(2),
            )
            .map_err(|e| format!("Monitor off failed: {e}"))
        },
        "sleep" => {
            let ok = unsafe { SetSuspendState(false, false, false) };
            if ok { Ok(()) } else { Err("SetSuspendState failed".into()) }
        }
        other => Err(format!("Unknown power action: {other}")),
    }
}

#[cfg(not(windows))]
pub fn get_master_volume() -> (f32, bool) {
    (1.0, false)
}
#[cfg(not(windows))]
pub fn set_master_volume(_level: f32) -> Result<(), String> {
    Err("Volume control is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn set_master_mute(_muted: bool) -> Result<(), String> {
    Err("Mute control is Windows-only.".into())
}
#[cfg(not(windows))]
pub fn send_media_action(_action: &str) -> Result<(), String> {
    Err("Media controls are Windows-only.".into())
}
#[cfg(not(windows))]
pub fn send_power_action(_action: &str) -> Result<(), String> {
    Err("Power controls are Windows-only.".into())
}
