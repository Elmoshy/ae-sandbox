use crate::log;

#[cfg(windows)]
mod win {
    use super::log;
    use windows::Win32::Foundation::HWND;
    use windows::Win32::Graphics::Gdi::{
        BITMAPINFO, BITMAPINFOHEADER, BI_RGB, CreateCompatibleDC, CreateDIBSection, DIB_RGB_COLORS,
        DeleteDC, DeleteObject, GetDC, HALFTONE, HGDIOBJ, ReleaseDC, SRCCOPY, SelectObject,
        SetStretchBltMode, StretchBlt,
    };
    use windows::Win32::UI::WindowsAndMessaging::{GetSystemMetrics, SM_CXSCREEN, SM_CYSCREEN};

    const MAX_WIDTH: u32 = 1600;

    pub fn capture_bmp() -> Result<(Vec<u8>, u32, u32), String> {
        unsafe {
            let screen_w = GetSystemMetrics(SM_CXSCREEN);
            let screen_h = GetSystemMetrics(SM_CYSCREEN);
            if screen_w <= 0 || screen_h <= 0 {
                return Err("no primary display".to_owned());
            }
            let (dst_w, dst_h) = if screen_w as u32 > MAX_WIDTH {
                let scale = MAX_WIDTH as f64 / screen_w as f64;
                (MAX_WIDTH, ((screen_h as f64) * scale).round().max(1.0) as u32)
            } else {
                (screen_w as u32, screen_h as u32)
            };

            let screen_dc = GetDC(Some(HWND(std::ptr::null_mut())));
            if screen_dc.is_invalid() {
                return Err("GetDC failed".to_owned());
            }
            let mem_dc = CreateCompatibleDC(Some(screen_dc));
            if mem_dc.is_invalid() {
                ReleaseDC(Some(HWND(std::ptr::null_mut())), screen_dc);
                return Err("CreateCompatibleDC failed".to_owned());
            }

            let header = BITMAPINFOHEADER {
                biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                biWidth: dst_w as i32,
                biHeight: -(dst_h as i32),
                biPlanes: 1,
                biBitCount: 24,
                biCompression: BI_RGB.0,
                biSizeImage: 0,
                biXPelsPerMeter: 0,
                biYPelsPerMeter: 0,
                biClrUsed: 0,
                biClrImportant: 0,
            };
            let mut info = BITMAPINFO {
                bmiHeader: header,
                ..Default::default()
            };
            let mut bits: *mut core::ffi::c_void = std::ptr::null_mut();
            let dib = match CreateDIBSection(Some(mem_dc), &info, DIB_RGB_COLORS, &mut bits, None, 0)
            {
                Ok(h) => h,
                Err(e) => {
                    let _ = DeleteDC(mem_dc);
                    ReleaseDC(Some(HWND(std::ptr::null_mut())), screen_dc);
                    return Err(format!("CreateDIBSection failed: {e}"));
                }
            };
            if bits.is_null() {
                let _ = DeleteObject(HGDIOBJ(dib.0));
                let _ = DeleteDC(mem_dc);
                ReleaseDC(Some(HWND(std::ptr::null_mut())), screen_dc);
                return Err("screen bits unavailable".to_owned());
            }
            let old = SelectObject(mem_dc, HGDIOBJ(dib.0));
            let _ = SetStretchBltMode(mem_dc, HALFTONE);
            let copied = StretchBlt(
                mem_dc,
                0,
                0,
                dst_w as i32,
                dst_h as i32,
                Some(screen_dc),
                0,
                0,
                screen_w,
                screen_h,
                SRCCOPY,
            )
            .as_bool();

            let stride = ((dst_w * 3 + 3) / 4) * 4;
            let image_bytes = (stride * dst_h) as usize;
            let mut out = Vec::with_capacity(image_bytes + 54);
            if copied {
                out.extend_from_slice(b"BM");
                out.extend_from_slice(&((image_bytes + 54) as u32).to_le_bytes());
                out.extend_from_slice(&0u32.to_le_bytes());
                out.extend_from_slice(&54u32.to_le_bytes());
                out.extend_from_slice(&40u32.to_le_bytes());
                out.extend_from_slice(&(dst_w as i32).to_le_bytes());
                out.extend_from_slice(&(-(dst_h as i32)).to_le_bytes());
                out.extend_from_slice(&1u16.to_le_bytes());
                out.extend_from_slice(&24u16.to_le_bytes());
                out.extend_from_slice(&0u32.to_le_bytes());
                out.extend_from_slice(&(image_bytes as u32).to_le_bytes());
                out.extend_from_slice(&0i32.to_le_bytes());
                out.extend_from_slice(&0i32.to_le_bytes());
                out.extend_from_slice(&0u32.to_le_bytes());
                out.extend_from_slice(&0u32.to_le_bytes());
                let pixels = std::slice::from_raw_parts(bits as *const u8, image_bytes);
                out.extend_from_slice(pixels);
            }
            let _ = info.bmiHeader.biWidth;

            let _ = SelectObject(mem_dc, old);
            let _ = DeleteObject(HGDIOBJ(dib.0));
            let _ = DeleteDC(mem_dc);
            ReleaseDC(Some(HWND(std::ptr::null_mut())), screen_dc);

            if !copied {
                return Err("StretchBlt failed".to_owned());
            }
            log::log_info(&format!(
                "screenshot captured {}x{} -> {}x{} bytes={}",
                screen_w,
                screen_h,
                dst_w,
                dst_h,
                image_bytes
            ));
            Ok((out, dst_w, dst_h))
        }
    }
}

#[cfg(windows)]
pub fn capture_bmp() -> Result<(Vec<u8>, u32, u32), String> {
    win::capture_bmp()
}

#[cfg(not(windows))]
pub fn capture_bmp() -> Result<(Vec<u8>, u32, u32), String> {
    Err("screenshots are Windows only".to_owned())
}
