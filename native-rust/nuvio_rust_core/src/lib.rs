use std::collections::HashMap;
use std::ffi::c_void;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, OnceLock};

const CACHE_MAGIC: &[u8; 8] = b"NUVC\x01\x00\x00\x00";
const CACHE_HEADER_LEN: usize = 24; // 8 magic + 8 fnv1a64 + 8 payload_len

static HIGH_RES_TIMER_ACTIVE: AtomicBool = AtomicBool::new(false);

#[cfg(windows)]
mod win32 {
    use super::*;

    type Handle = *mut c_void;
    type HModule = *mut c_void;
    type FarProc = *const c_void;

    const PROCESS_POWER_THROTTLING: u32 = 4;
    const PROCESS_POWER_THROTTLING_CURRENT_VERSION: u32 = 1;
    const PROCESS_POWER_THROTTLING_EXECUTION_SPEED: u32 = 0x1;

    const DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY: u32 = 19;
    const DWMWA_USE_IMMERSIVE_DARK_MODE: u32 = 20;
    const DWMWA_WINDOW_CORNER_PREFERENCE: u32 = 33;
    const DWMWA_BORDER_COLOR: u32 = 34;
    const DWMWA_CAPTION_COLOR: u32 = 35;
    const DWMWA_TEXT_COLOR: u32 = 36;
    const DWMWCP_ROUND: u32 = 2;
    const GCLP_HBRBACKGROUND: i32 = -10;
    const GCLP_HICON: i32 = -14;
    const GCLP_HICONSM: i32 = -34;
    const GWL_EXSTYLE: i32 = -20;
    const WS_EX_TOOLWINDOW: isize = 0x0000_0080;
    const WS_EX_APPWINDOW: isize = 0x0004_0000;
    const SW_SHOW: i32 = 5;
    const SW_RESTORE: i32 = 9;
    const HWND_TOPMOST: isize = -1;
    const HWND_NOTOPMOST: isize = -2;
    const SWP_NOSIZE: u32 = 0x0001;
    const SWP_NOMOVE: u32 = 0x0002;
    const SWP_NOZORDER: u32 = 0x0004;
    const SWP_NOACTIVATE: u32 = 0x0010;
    const SWP_FRAMECHANGED: u32 = 0x0020;
    const BLACK_BRUSH: i32 = 4;
    const WM_SETICON: u32 = 0x0080;
    const ICON_SMALL: usize = 0;
    const ICON_BIG: usize = 1;
    const IMAGE_ICON: u32 = 1;
    const LR_LOADFROMFILE: u32 = 0x0010;
    const SM_CXICON: i32 = 11;
    const SM_CYICON: i32 = 12;
    const SM_CXSMICON: i32 = 49;
    const SM_CYSMICON: i32 = 50;
    const SHCNE_ASSOCCHANGED: i32 = 0x0800_0000;
    const SHCNE_UPDATEITEM: i32 = 0x0000_2000;
    const SHCNF_IDLIST: u32 = 0x0000;
    const SHCNF_PATHW: u32 = 0x0005;

    #[repr(C)]
    struct ProcessPowerThrottlingState {
        version: u32,
        control_mask: u32,
        state_mask: u32,
    }

    #[link(name = "kernel32")]
    extern "system" {
        fn GetCurrentProcess() -> Handle;
        fn SetProcessWorkingSetSizeEx(
            h_process: Handle,
            dw_minimum_working_set_size: usize,
            dw_maximum_working_set_size: usize,
            flags: u32,
        ) -> i32;
        fn K32EmptyWorkingSet(h_process: Handle) -> i32;
        fn GetModuleHandleA(lp_module_name: *const u8) -> HModule;
        fn LoadLibraryA(lp_lib_file_name: *const u8) -> HModule;
        fn GetProcAddress(h_module: HModule, lp_proc_name: *const u8) -> FarProc;
    }

    type SetProcessInformationFn =
        unsafe extern "system" fn(Handle, u32, *const c_void, u32) -> i32;
    type TimePeriodFn = unsafe extern "system" fn(u32) -> u32;
    type IsWindowFn = unsafe extern "system" fn(Handle) -> i32;
    type IsIconicFn = unsafe extern "system" fn(Handle) -> i32;
    type ShowWindowFn = unsafe extern "system" fn(Handle, i32) -> i32;
    type SetForegroundWindowFn = unsafe extern "system" fn(Handle) -> i32;
    type AllowSetForegroundWindowFn = unsafe extern "system" fn(u32) -> i32;
    type GetWindowLongPtrWFn = unsafe extern "system" fn(Handle, i32) -> isize;
    type SetWindowLongPtrWFn = unsafe extern "system" fn(Handle, i32, isize) -> isize;
    type SetWindowPosFn =
        unsafe extern "system" fn(Handle, Handle, i32, i32, i32, i32, u32) -> i32;
    type SetClassLongPtrWFn = unsafe extern "system" fn(Handle, i32, isize) -> usize;
    type GetStockObjectFn = unsafe extern "system" fn(i32) -> Handle;
    type DwmSetWindowAttributeFn =
        unsafe extern "system" fn(Handle, u32, *const c_void, u32) -> i32;
    type LoadImageWFn =
        unsafe extern "system" fn(HModule, *const u16, u32, i32, i32, u32) -> Handle;
    type GetSystemMetricsFn = unsafe extern "system" fn(i32) -> i32;
    type SendMessageWFn = unsafe extern "system" fn(Handle, u32, usize, isize) -> isize;
    type DestroyIconFn = unsafe extern "system" fn(Handle) -> i32;
    type SHChangeNotifyFn =
        unsafe extern "system" fn(i32, u32, *const c_void, *const c_void);

    static CUSTOM_WINDOW_ICONS: OnceLock<Mutex<HashMap<u64, (usize, usize)>>> = OnceLock::new();

    fn window_icons_map() -> &'static Mutex<HashMap<u64, (usize, usize)>> {
        CUSTOM_WINDOW_ICONS.get_or_init(|| Mutex::new(HashMap::new()))
    }

    pub unsafe fn set_window_icon(hwnd_raw: u64, ico_path: &str) -> bool {
        if hwnd_raw == 0 || ico_path.trim().is_empty() {
            return false;
        }
        let hwnd = hwnd_raw as usize as Handle;
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr());
        if user32.is_null() {
            return false;
        }
        let is_window_addr = GetProcAddress(user32, b"IsWindow\0".as_ptr());
        let load_image_addr = GetProcAddress(user32, b"LoadImageW\0".as_ptr());
        let sys_metrics_addr = GetProcAddress(user32, b"GetSystemMetrics\0".as_ptr());
        let send_msg_addr = GetProcAddress(user32, b"SendMessageW\0".as_ptr());
        let destroy_icon_addr = GetProcAddress(user32, b"DestroyIcon\0".as_ptr());
        if is_window_addr.is_null()
            || load_image_addr.is_null()
            || send_msg_addr.is_null()
            || destroy_icon_addr.is_null()
        {
            return false;
        }
        let is_window: IsWindowFn = std::mem::transmute(is_window_addr);
        if is_window(hwnd) == 0 {
            return false;
        }
        let load_image: LoadImageWFn = std::mem::transmute(load_image_addr);
        let send_msg: SendMessageWFn = std::mem::transmute(send_msg_addr);
        let destroy_icon: DestroyIconFn = std::mem::transmute(destroy_icon_addr);

        let (sm_w, sm_h, big_w, big_h) = if !sys_metrics_addr.is_null() {
            let get_metrics: GetSystemMetricsFn = std::mem::transmute(sys_metrics_addr);
            (
                get_metrics(SM_CXSMICON).max(16),
                get_metrics(SM_CYSMICON).max(16),
                get_metrics(SM_CXICON).max(32),
                get_metrics(SM_CYICON).max(32),
            )
        } else {
            (16, 16, 32, 32)
        };

        let wide: Vec<u16> = ico_path.encode_utf16().chain(std::iter::once(0)).collect();
        let h_small = load_image(
            std::ptr::null_mut(),
            wide.as_ptr(),
            IMAGE_ICON,
            sm_w,
            sm_h,
            LR_LOADFROMFILE,
        );
        let h_big = load_image(
            std::ptr::null_mut(),
            wide.as_ptr(),
            IMAGE_ICON,
            big_w,
            big_h,
            LR_LOADFROMFILE,
        );
        if h_small.is_null() && h_big.is_null() {
            return false;
        }

        if !h_small.is_null() {
            let _ = send_msg(hwnd, WM_SETICON, ICON_SMALL, h_small as isize);
        }
        if !h_big.is_null() {
            let _ = send_msg(hwnd, WM_SETICON, ICON_BIG, h_big as isize);
        }
        let set_class_long_addr = GetProcAddress(user32, b"SetClassLongPtrW\0".as_ptr());
        if !set_class_long_addr.is_null() {
            let set_class_long: SetClassLongPtrWFn = std::mem::transmute(set_class_long_addr);
            if !h_small.is_null() {
                let _ = set_class_long(hwnd, GCLP_HICONSM, h_small as isize);
            }
            if !h_big.is_null() {
                let _ = set_class_long(hwnd, GCLP_HICON, h_big as isize);
            }
        }

        if let Ok(mut map) = window_icons_map().lock() {
            if let Some((prev_small, prev_big)) =
                map.insert(hwnd_raw, (h_small as usize, h_big as usize))
            {
                if prev_small != 0 && prev_small != h_small as usize {
                    let _ = destroy_icon(prev_small as Handle);
                }
                if prev_big != 0 && prev_big != h_big as usize && prev_big != prev_small {
                    let _ = destroy_icon(prev_big as Handle);
                }
            }
        }
        true
    }

    pub unsafe fn notify_shell_icon_change() -> bool {
        let shell32 = LoadLibraryA(b"shell32.dll\0".as_ptr());
        if shell32.is_null() {
            return false;
        }
        let addr = GetProcAddress(shell32, b"SHChangeNotify\0".as_ptr());
        if addr.is_null() {
            return false;
        }
        let sh_change: SHChangeNotifyFn = std::mem::transmute(addr);
        sh_change(
            SHCNE_ASSOCCHANGED,
            SHCNF_IDLIST,
            std::ptr::null(),
            std::ptr::null(),
        );
        true
    }

    pub unsafe fn notify_shell_item_updated(item_path: &str) -> bool {
        if item_path.trim().is_empty() {
            return false;
        }
        let shell32 = LoadLibraryA(b"shell32.dll\0".as_ptr());
        if shell32.is_null() {
            return false;
        }
        let addr = GetProcAddress(shell32, b"SHChangeNotify\0".as_ptr());
        if addr.is_null() {
            return false;
        }
        let sh_change: SHChangeNotifyFn = std::mem::transmute(addr);
        let wide: Vec<u16> = item_path.encode_utf16().chain(std::iter::once(0)).collect();
        sh_change(
            SHCNE_UPDATEITEM,
            SHCNF_PATHW,
            wide.as_ptr().cast(),
            std::ptr::null(),
        );
        true
    }

    pub unsafe fn trim_working_set() -> bool {
        let proc = GetCurrentProcess();
        let ws_ok = SetProcessWorkingSetSizeEx(proc, usize::MAX, usize::MAX, 0) != 0;
        let empty_ok = K32EmptyWorkingSet(proc) != 0;
        ws_ok || empty_ok
    }

    pub unsafe fn set_playback_qos(active: bool) -> bool {
        let mut any_ok = false;

        let kernel32 = GetModuleHandleA(b"kernel32.dll\0".as_ptr());
        if !kernel32.is_null() {
            let proc_addr = GetProcAddress(kernel32, b"SetProcessInformation\0".as_ptr());
            if !proc_addr.is_null() {
                let set_proc_info: SetProcessInformationFn = std::mem::transmute(proc_addr);
                let state = ProcessPowerThrottlingState {
                    version: PROCESS_POWER_THROTTLING_CURRENT_VERSION,
                    control_mask: if active {
                        PROCESS_POWER_THROTTLING_EXECUTION_SPEED
                    } else {
                        0
                    },
                    state_mask: 0,
                };
                if set_proc_info(
                    GetCurrentProcess(),
                    PROCESS_POWER_THROTTLING,
                    (&state as *const ProcessPowerThrottlingState).cast(),
                    std::mem::size_of::<ProcessPowerThrottlingState>() as u32,
                ) != 0
                {
                    any_ok = true;
                }
            }
        }

        let winmm = LoadLibraryA(b"winmm.dll\0".as_ptr());
        if !winmm.is_null() {
            if active {
                if !HIGH_RES_TIMER_ACTIVE.swap(true, Ordering::SeqCst) {
                    let begin_addr = GetProcAddress(winmm, b"timeBeginPeriod\0".as_ptr());
                    if !begin_addr.is_null() {
                        let time_begin: TimePeriodFn = std::mem::transmute(begin_addr);
                        if time_begin(1) == 0 {
                            any_ok = true;
                        } else {
                            HIGH_RES_TIMER_ACTIVE.store(false, Ordering::SeqCst);
                        }
                    } else {
                        HIGH_RES_TIMER_ACTIVE.store(false, Ordering::SeqCst);
                    }
                } else {
                    any_ok = true;
                }
            } else if HIGH_RES_TIMER_ACTIVE.swap(false, Ordering::SeqCst) {
                let end_addr = GetProcAddress(winmm, b"timeEndPeriod\0".as_ptr());
                if !end_addr.is_null() {
                    let time_end: TimePeriodFn = std::mem::transmute(end_addr);
                    if time_end(1) == 0 {
                        any_ok = true;
                    }
                }
            } else {
                any_ok = true;
            }
        }

        any_ok
    }

    pub unsafe fn apply_window_chrome(
        hwnd_raw: u64,
        dark_mode: bool,
        caption_rgb: i32,
        border_rgb: i32,
        text_rgb: i32,
    ) -> bool {
        if hwnd_raw == 0 {
            return false;
        }
        let hwnd = hwnd_raw as usize as Handle;

        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr());
        if user32.is_null() {
            return false;
        }
        let is_window_addr = GetProcAddress(user32, b"IsWindow\0".as_ptr());
        if is_window_addr.is_null() {
            return false;
        }
        let is_window: IsWindowFn = std::mem::transmute(is_window_addr);
        if is_window(hwnd) == 0 {
            return false;
        }

        let dwmapi = LoadLibraryA(b"dwmapi.dll\0".as_ptr());
        if dwmapi.is_null() {
            return false;
        }
        let dwm_addr = GetProcAddress(dwmapi, b"DwmSetWindowAttribute\0".as_ptr());
        if dwm_addr.is_null() {
            return false;
        }
        let dwm_set_attr: DwmSetWindowAttributeFn = std::mem::transmute(dwm_addr);

        let enabled: i32 = if dark_mode { 1 } else { 0 };
        let hr = dwm_set_attr(
            hwnd,
            DWMWA_USE_IMMERSIVE_DARK_MODE,
            (&enabled as *const i32).cast(),
            std::mem::size_of::<i32>() as u32,
        );
        let dark_ok = if hr >= 0 {
            true
        } else {
            dwm_set_attr(
                hwnd,
                DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY,
                (&enabled as *const i32).cast(),
                std::mem::size_of::<i32>() as u32,
            ) >= 0
        };

        let corner_pref: u32 = DWMWCP_ROUND;
        let _ = dwm_set_attr(
            hwnd,
            DWMWA_WINDOW_CORNER_PREFERENCE,
            (&corner_pref as *const u32).cast(),
            std::mem::size_of::<u32>() as u32,
        );

        let caption_cr = rgb_to_colorref(caption_rgb);
        let border_cr = rgb_to_colorref(border_rgb);
        let text_cr = rgb_to_colorref(text_rgb);
        let _ = dwm_set_attr(
            hwnd,
            DWMWA_CAPTION_COLOR,
            (&caption_cr as *const u32).cast(),
            std::mem::size_of::<u32>() as u32,
        );
        let _ = dwm_set_attr(
            hwnd,
            DWMWA_BORDER_COLOR,
            (&border_cr as *const u32).cast(),
            std::mem::size_of::<u32>() as u32,
        );
        let _ = dwm_set_attr(
            hwnd,
            DWMWA_TEXT_COLOR,
            (&text_cr as *const u32).cast(),
            std::mem::size_of::<u32>() as u32,
        );

        let gdi32 = LoadLibraryA(b"gdi32.dll\0".as_ptr());
        let set_class_addr = GetProcAddress(user32, b"SetClassLongPtrW\0".as_ptr());
        if !gdi32.is_null() && !set_class_addr.is_null() {
            let get_stock_addr = GetProcAddress(gdi32, b"GetStockObject\0".as_ptr());
            if !get_stock_addr.is_null() {
                let get_stock: GetStockObjectFn = std::mem::transmute(get_stock_addr);
                let set_class: SetClassLongPtrWFn = std::mem::transmute(set_class_addr);
                let black_brush = get_stock(BLACK_BRUSH);
                if !black_brush.is_null() {
                    let _ = set_class(hwnd, GCLP_HBRBACKGROUND, black_brush as isize);
                }
            }
        }

        dark_ok
    }

    pub unsafe fn ensure_taskbar_window(hwnd_raw: u64) -> bool {
        update_window_ex_style(hwnd_raw, true)
    }

    pub unsafe fn set_tool_window(hwnd_raw: u64) -> bool {
        update_window_ex_style(hwnd_raw, false)
    }

    unsafe fn update_window_ex_style(hwnd_raw: u64, taskbar_app_window: bool) -> bool {
        if hwnd_raw == 0 {
            return false;
        }
        let hwnd = hwnd_raw as usize as Handle;
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr());
        if user32.is_null() {
            return false;
        }
        let is_window_addr = GetProcAddress(user32, b"IsWindow\0".as_ptr());
        let get_wl_addr = GetProcAddress(user32, b"GetWindowLongPtrW\0".as_ptr());
        let set_wl_addr = GetProcAddress(user32, b"SetWindowLongPtrW\0".as_ptr());
        let set_pos_addr = GetProcAddress(user32, b"SetWindowPos\0".as_ptr());
        if is_window_addr.is_null()
            || get_wl_addr.is_null()
            || set_wl_addr.is_null()
            || set_pos_addr.is_null()
        {
            return false;
        }
        let is_window: IsWindowFn = std::mem::transmute(is_window_addr);
        if is_window(hwnd) == 0 {
            return false;
        }
        let get_wl: GetWindowLongPtrWFn = std::mem::transmute(get_wl_addr);
        let set_wl: SetWindowLongPtrWFn = std::mem::transmute(set_wl_addr);
        let set_pos: SetWindowPosFn = std::mem::transmute(set_pos_addr);

        let cur = get_wl(hwnd, GWL_EXSTYLE);
        let next = if taskbar_app_window {
            (cur | WS_EX_APPWINDOW) & !WS_EX_TOOLWINDOW
        } else {
            (cur | WS_EX_TOOLWINDOW) & !WS_EX_APPWINDOW
        };
        if next != cur {
            let _ = set_wl(hwnd, GWL_EXSTYLE, next);
            let _ = set_pos(
                hwnd,
                std::ptr::null_mut(),
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_FRAMECHANGED | SWP_NOACTIVATE,
            );
        }
        true
    }

    pub unsafe fn bring_window_to_front(hwnd_raw: u64) -> bool {
        if hwnd_raw == 0 {
            return false;
        }
        let hwnd = hwnd_raw as usize as Handle;
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr());
        if user32.is_null() {
            return false;
        }
        let is_window_addr = GetProcAddress(user32, b"IsWindow\0".as_ptr());
        let is_iconic_addr = GetProcAddress(user32, b"IsIconic\0".as_ptr());
        let show_window_addr = GetProcAddress(user32, b"ShowWindow\0".as_ptr());
        let set_fg_addr = GetProcAddress(user32, b"SetForegroundWindow\0".as_ptr());
        if is_window_addr.is_null() || show_window_addr.is_null() || set_fg_addr.is_null() {
            return false;
        }
        let is_window: IsWindowFn = std::mem::transmute(is_window_addr);
        if is_window(hwnd) == 0 {
            return false;
        }
        let _ = update_window_ex_style(hwnd_raw, true);

        let show_window: ShowWindowFn = std::mem::transmute(show_window_addr);
        let is_iconic = if !is_iconic_addr.is_null() {
            let f: IsIconicFn = std::mem::transmute(is_iconic_addr);
            f(hwnd) != 0
        } else {
            false
        };
        let _ = show_window(hwnd, if is_iconic { SW_RESTORE } else { SW_SHOW });

        let set_fg: SetForegroundWindowFn = std::mem::transmute(set_fg_addr);
        if set_fg(hwnd) == 0 {
            let set_pos_addr = GetProcAddress(user32, b"SetWindowPos\0".as_ptr());
            if !set_pos_addr.is_null() {
                let set_pos: SetWindowPosFn = std::mem::transmute(set_pos_addr);
                let _ = set_pos(
                    hwnd,
                    HWND_TOPMOST as Handle,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE,
                );
                let _ = set_pos(
                    hwnd,
                    HWND_NOTOPMOST as Handle,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE,
                );
            }
            let _ = set_fg(hwnd);
        }
        true
    }

    pub unsafe fn allow_set_foreground_window(pid: u32) -> bool {
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr());
        if user32.is_null() {
            return false;
        }
        let addr = GetProcAddress(user32, b"AllowSetForegroundWindow\0".as_ptr());
        if addr.is_null() {
            return false;
        }
        let f: AllowSetForegroundWindowFn = std::mem::transmute(addr);
        f(pid) != 0
    }
}

#[inline]
fn rgb_to_colorref(rgb: i32) -> u32 {
    let r = ((rgb >> 16) & 0xFF) as u32;
    let g = ((rgb >> 8) & 0xFF) as u32;
    let b = (rgb & 0xFF) as u32;
    r | (g << 8) | (b << 16)
}

#[inline]
fn compute_fnv1a64(bytes: &[u8]) -> u64 {
    let mut hash: u64 = 0xcbf29ce484222325;
    for &b in bytes {
        hash ^= b as u64;
        hash = hash.wrapping_mul(0x100000001b3);
    }
    hash
}

fn write_atomic_framed(path: &Path, payload: &[u8]) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let pid = std::process::id();
    let file_name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("cache.nuvc");
    let tmp_path = path.with_file_name(format!("{file_name}.tmp.{pid}"));

    let checksum = compute_fnv1a64(payload);
    let len_u64 = payload.len() as u64;

    {
        let mut file = File::create(&tmp_path)?;
        file.write_all(CACHE_MAGIC)?;
        file.write_all(&checksum.to_le_bytes())?;
        file.write_all(&len_u64.to_le_bytes())?;
        file.write_all(payload)?;
        file.flush()?;
    }

    if let Err(err) = fs::rename(&tmp_path, path) {
        if path.exists() {
            let _ = fs::remove_file(path);
            fs::rename(&tmp_path, path).inspect_err(|_| {
                let _ = fs::remove_file(&tmp_path);
            })?;
        } else {
            let _ = fs::remove_file(&tmp_path);
            return Err(err);
        }
    }
    Ok(())
}

fn read_verified_framed(path: &Path) -> Option<Vec<u8>> {
    let mut file = File::open(path).ok()?;
    let mut data = Vec::new();
    file.read_to_end(&mut data).ok()?;
    if data.len() < CACHE_HEADER_LEN {
        return None;
    }
    if &data[0..8] != CACHE_MAGIC {
        return None;
    }
    let expected_hash = u64::from_le_bytes(data[8..16].try_into().ok()?);
    let expected_len = u64::from_le_bytes(data[16..24].try_into().ok()?) as usize;
    let payload = &data[CACHE_HEADER_LEN..];
    if payload.len() != expected_len {
        return None;
    }
    if compute_fnv1a64(payload) != expected_hash {
        return None;
    }
    Some(payload.to_vec())
}

#[no_mangle]
pub extern "C" fn nuvio_rust_core_version() -> u32 {
    1
}

#[no_mangle]
pub extern "C" fn nuvio_trim_working_set() -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::trim_working_set() {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_set_playback_qos(active: i32) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::set_playback_qos(active != 0) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = active;
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_apply_window_chrome(
    hwnd: u64,
    dark_mode: i32,
    caption_rgb: i32,
    border_rgb: i32,
    text_rgb: i32,
) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::apply_window_chrome(hwnd, dark_mode != 0, caption_rgb, border_rgb, text_rgb) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = (hwnd, dark_mode, caption_rgb, border_rgb, text_rgb);
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_ensure_taskbar_window(hwnd: u64) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::ensure_taskbar_window(hwnd) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = hwnd;
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_set_tool_window(hwnd: u64) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::set_tool_window(hwnd) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = hwnd;
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_bring_window_to_front(hwnd: u64) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::bring_window_to_front(hwnd) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = hwnd;
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_allow_set_foreground_window(pid: u32) -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::allow_set_foreground_window(pid) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = pid;
        0
    }
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_set_window_icon(
    hwnd: u64,
    ico_path_ptr: *const u8,
    ico_path_len: usize,
) -> i32 {
    if ico_path_ptr.is_null() || ico_path_len == 0 {
        return 0;
    }
    let bytes = std::slice::from_raw_parts(ico_path_ptr, ico_path_len);
    let Ok(path_str) = std::str::from_utf8(bytes) else {
        return 0;
    };
    #[cfg(windows)]
    unsafe {
        if win32::set_window_icon(hwnd, path_str) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = (hwnd, path_str);
        0
    }
}

#[no_mangle]
pub extern "C" fn nuvio_notify_shell_icon_change() -> i32 {
    #[cfg(windows)]
    unsafe {
        if win32::notify_shell_icon_change() {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        0
    }
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_notify_shell_item_updated(
    path_ptr: *const u8,
    path_len: usize,
) -> i32 {
    if path_ptr.is_null() || path_len == 0 {
        return 0;
    }
    let path_bytes = std::slice::from_raw_parts(path_ptr, path_len);
    let Ok(path_str) = std::str::from_utf8(path_bytes) else {
        return 0;
    };
    #[cfg(windows)]
    unsafe {
        if win32::notify_shell_item_updated(path_str) {
            1
        } else {
            0
        }
    }
    #[cfg(not(windows))]
    {
        let _ = path_str;
        0
    }
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_fnv1a64(data: *const u8, len: usize) -> u64 {
    if data.is_null() || len == 0 {
        return compute_fnv1a64(&[]);
    }
    let slice = std::slice::from_raw_parts(data, len);
    compute_fnv1a64(slice)
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_cache_write_atomic(
    path_ptr: *const u8,
    path_len: usize,
    data_ptr: *const u8,
    data_len: usize,
) -> i32 {
    if path_ptr.is_null() || path_len == 0 {
        return 0;
    }
    let path_bytes = std::slice::from_raw_parts(path_ptr, path_len);
    let Ok(path_str) = std::str::from_utf8(path_bytes) else {
        return 0;
    };
    let payload = if data_ptr.is_null() || data_len == 0 {
        &[][..]
    } else {
        std::slice::from_raw_parts(data_ptr, data_len)
    };
    match write_atomic_framed(Path::new(path_str), payload) {
        Ok(()) => 1,
        Err(_) => 0,
    }
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_cache_read_verified(
    path_ptr: *const u8,
    path_len: usize,
    out_buf: *mut u8,
    out_cap: usize,
    out_len: *mut usize,
) -> i32 {
    if path_ptr.is_null() || path_len == 0 || out_len.is_null() {
        return 0;
    }
    let path_bytes = std::slice::from_raw_parts(path_ptr, path_len);
    let Ok(path_str) = std::str::from_utf8(path_bytes) else {
        return 0;
    };
    let Some(payload) = read_verified_framed(Path::new(path_str)) else {
        *out_len = 0;
        return 0;
    };
    *out_len = payload.len();
    if out_buf.is_null() || out_cap < payload.len() {
        return -2;
    }
    std::ptr::copy_nonoverlapping(payload.as_ptr(), out_buf, payload.len());
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fnv1a_known_vectors() {
        assert_eq!(compute_fnv1a64(b""), 0xcbf29ce484222325);
        assert_eq!(compute_fnv1a64(b"foobar"), 0x85944171f73967e8);
        assert_ne!(compute_fnv1a64(b"nuvio"), compute_fnv1a64(b"Nuvio"));
    }

    #[test]
    fn atomic_cache_roundtrip_and_corruption_rejection() {
        let dir = std::env::temp_dir().join(format!("nuvio_rust_core_test_{}", std::process::id()));
        let file = dir.join("sample.nuvc");
        let payload = br#"{"hello":"world","count":42}"#;

        let path_str = file.to_string_lossy();
        let rc = unsafe {
            nuvio_cache_write_atomic(
                path_str.as_ptr(),
                path_str.len(),
                payload.as_ptr(),
                payload.len(),
            )
        };
        assert_eq!(rc, 1);

        let mut needed: usize = 0;
        let small_rc = unsafe {
            nuvio_cache_read_verified(
                path_str.as_ptr(),
                path_str.len(),
                std::ptr::null_mut(),
                0,
                &mut needed,
            )
        };
        assert_eq!(small_rc, -2);
        assert_eq!(needed, payload.len());

        let mut buf = vec![0u8; needed];
        let mut actual_len: usize = 0;
        let read_rc = unsafe {
            nuvio_cache_read_verified(
                path_str.as_ptr(),
                path_str.len(),
                buf.as_mut_ptr(),
                buf.len(),
                &mut actual_len,
            )
        };
        assert_eq!(read_rc, 1);
        assert_eq!(&buf[..actual_len], payload);

        // Corrupt a byte in the payload and verify rejection
        let mut raw = fs::read(&file).unwrap();
        let last = raw.len() - 1;
        raw[last] ^= 0xFF;
        fs::write(&file, raw).unwrap();

        let corrupt_rc = unsafe {
            nuvio_cache_read_verified(
                path_str.as_ptr(),
                path_str.len(),
                buf.as_mut_ptr(),
                buf.len(),
                &mut actual_len,
            )
        };
        assert_eq!(corrupt_rc, 0);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn trim_and_qos_calls_succeed() {
        assert_eq!(nuvio_rust_core_version(), 1);
        assert_eq!(nuvio_trim_working_set(), 1);
        assert_eq!(nuvio_set_playback_qos(1), 1);
        assert_eq!(nuvio_set_playback_qos(0), 1);
        assert_eq!(rgb_to_colorref(0x112233), 0x00332211);
        assert_eq!(nuvio_apply_window_chrome(0, 1, 0x0D0D0D, 0x0D0D0D, 0xF5F7F8), 0);
        assert_eq!(nuvio_ensure_taskbar_window(0), 0);
        assert_eq!(nuvio_set_tool_window(0), 0);
        assert_eq!(nuvio_bring_window_to_front(0), 0);
        assert_eq!(unsafe { nuvio_set_window_icon(0, std::ptr::null(), 0) }, 0);
        let dummy_ico = b"C:\\nonexistent\\icon.ico";
        assert_eq!(
            unsafe { nuvio_set_window_icon(0, dummy_ico.as_ptr(), dummy_ico.len()) },
            0
        );
        assert_eq!(nuvio_notify_shell_icon_change(), 1);
        assert_eq!(unsafe { nuvio_notify_shell_item_updated(std::ptr::null(), 0) }, 0);
        let dummy_lnk = b"C:\\nonexistent\\Nuvio.lnk";
        assert_eq!(
            unsafe { nuvio_notify_shell_item_updated(dummy_lnk.as_ptr(), dummy_lnk.len()) },
            1
        );
    }
}
