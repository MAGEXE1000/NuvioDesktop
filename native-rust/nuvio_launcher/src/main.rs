#![cfg_attr(not(test), windows_subsystem = "windows")]

use std::ffi::{c_char, c_int, c_void};
use std::path::{Path, PathBuf};
use std::ptr;
use std::sync::OnceLock;
use std::time::{Duration, Instant};

type Bool = i32;
type Hwnd = *mut c_void;
type Hdc = *mut c_void;
type Hbitmap = *mut c_void;
type Hbrush = *mut c_void;
type Hfont = *mut c_void;
type Hgdiobj = *mut c_void;
type Hpen = *mut c_void;
type Handle = *mut c_void;

const WS_POPUP: u32 = 0x8000_0000;
const WS_VISIBLE: u32 = 0x1000_0000;
const WS_EX_LAYERED: u32 = 0x0008_0000;
const WS_EX_TOPMOST: u32 = 0x0000_0008;
const WS_EX_TOOLWINDOW: u32 = 0x0000_0080;

const LWA_ALPHA: u32 = 0x0000_0002;
const PM_REMOVE: u32 = 0x0001;
const WM_QUIT: u32 = 0x0012;
const WM_DESTROY: u32 = 0x0002;
const WM_PAINT: u32 = 0x000F;
const WM_ERASEBKGND: u32 = 0x0014;

const SM_CXSCREEN: c_int = 0;
const SM_CYSCREEN: c_int = 1;
const TRANSPARENT: c_int = 1;
const DT_CENTER: u32 = 0x0000_0001;
const DT_VCENTER: u32 = 0x0000_0004;
const DT_SINGLELINE: u32 = 0x0000_0020;
const SRCCOPY: u32 = 0x00CC_0020;
const PS_SOLID: c_int = 0;
const FW_BOLD: c_int = 700;
const DEFAULT_CHARSET: u32 = 1;
const OUT_DEFAULT_PRECIS: u32 = 0;
const CLIP_DEFAULT_PRECIS: u32 = 0;
const CLEARTYPE_QUALITY: u32 = 5;
const DEFAULT_PITCH: u32 = 0;
const SW_SHOWNORMAL: u16 = 1;
const STARTF_USESHOWWINDOW: u32 = 0x0000_0001;
const WAIT_OBJECT_0: u32 = 0x0000_0000;

const DWMWA_WINDOW_CORNER_PREFERENCE: u32 = 33;
const DWMWCP_ROUND: u32 = 2;

#[repr(C)]
struct Point {
    x: i32,
    y: i32,
}

#[repr(C)]
struct Rect {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
}

#[repr(C)]
struct Msg {
    hwnd: Hwnd,
    message: u32,
    w_param: usize,
    l_param: isize,
    time: u32,
    pt: Point,
}

#[repr(C)]
struct PaintStruct {
    hdc: Hdc,
    f_erase: Bool,
    rc_paint: Rect,
    f_restore: Bool,
    f_inc_update: Bool,
    rgb_reserved: [u8; 32],
}

#[repr(C)]
struct WndClassExW {
    cb_size: u32,
    style: u32,
    lpfn_wnd_proc: unsafe extern "system" fn(Hwnd, u32, usize, isize) -> isize,
    cb_cls_extra: c_int,
    cb_wnd_extra: c_int,
    h_instance: *mut c_void,
    h_icon: *mut c_void,
    h_cursor: *mut c_void,
    hbr_background: Hbrush,
    lpsz_menu_name: *const u16,
    lpsz_class_name: *const u16,
    h_icon_sm: *mut c_void,
}

#[repr(C)]
struct StartupInfoW {
    cb: u32,
    lp_reserved: *mut u16,
    lp_desktop: *mut u16,
    lp_title: *mut u16,
    dw_x: u32,
    dw_y: u32,
    dw_x_size: u32,
    dw_y_size: u32,
    dw_x_count_chars: u32,
    dw_y_count_chars: u32,
    dw_fill_attribute: u32,
    dw_flags: u32,
    w_show_window: u16,
    cb_reserved2: u16,
    lp_reserved2: *mut u8,
    h_std_input: Handle,
    h_std_output: Handle,
    h_std_error: Handle,
}

#[repr(C)]
struct ProcessInformation {
    h_process: Handle,
    h_thread: Handle,
    dw_process_id: u32,
    dw_thread_id: u32,
}

#[link(name = "kernel32")]
extern "system" {
    fn GetModuleHandleW(module_name: *const u16) -> *mut c_void;
    fn GetModuleFileNameW(module: *mut c_void, filename: *mut u16, size: u32) -> u32;
    fn GetCommandLineW() -> *const u16;
    fn GetEnvironmentVariableW(name: *const u16, buffer: *mut u16, size: u32) -> u32;
    fn CreateProcessW(
        application_name: *const u16,
        command_line: *mut u16,
        process_attributes: *mut c_void,
        thread_attributes: *mut c_void,
        inherit_handles: Bool,
        creation_flags: u32,
        environment: *mut c_void,
        current_directory: *const u16,
        startup_info: *const StartupInfoW,
        process_information: *mut ProcessInformation,
    ) -> Bool;
    fn WaitForSingleObject(handle: Handle, milliseconds: u32) -> u32;
    fn CloseHandle(handle: Handle) -> Bool;
    fn LoadLibraryA(lib_file_name: *const c_char) -> *mut c_void;
    fn GetProcAddress(module: *mut c_void, proc_name: *const c_char) -> *const c_void;
    fn Sleep(milliseconds: u32);
}

#[link(name = "user32")]
extern "system" {
    fn RegisterClassExW(lpwcx: *const WndClassExW) -> u16;
    fn CreateWindowExW(
        ex_style: u32,
        class_name: *const u16,
        window_name: *const u16,
        style: u32,
        x: c_int,
        y: c_int,
        width: c_int,
        height: c_int,
        parent: Hwnd,
        menu: *mut c_void,
        instance: *mut c_void,
        param: *mut c_void,
    ) -> Hwnd;
    fn DestroyWindow(hwnd: Hwnd) -> Bool;
    fn DefWindowProcW(hwnd: Hwnd, msg: u32, w_param: usize, l_param: isize) -> isize;
    fn PostQuitMessage(exit_code: c_int);
    fn PeekMessageW(msg: *mut Msg, hwnd: Hwnd, filter_min: u32, filter_max: u32, remove_msg: u32) -> Bool;
    fn TranslateMessage(msg: *const Msg) -> Bool;
    fn DispatchMessageW(msg: *const Msg) -> isize;
    fn GetSystemMetrics(index: c_int) -> c_int;
    fn SetLayeredWindowAttributes(hwnd: Hwnd, cr_key: u32, alpha: u8, flags: u32) -> Bool;
    fn InvalidateRect(hwnd: Hwnd, rect: *const Rect, erase: Bool) -> Bool;
    fn UpdateWindow(hwnd: Hwnd) -> Bool;
    fn BeginPaint(hwnd: Hwnd, paint: *mut PaintStruct) -> Hdc;
    fn EndPaint(hwnd: Hwnd, paint: *const PaintStruct) -> Bool;
    fn FillRect(hdc: Hdc, lprc: *const Rect, hbr: Hbrush) -> c_int;
    fn DrawTextW(hdc: Hdc, ch_text: *const u16, count: c_int, rect: *mut Rect, format: u32) -> c_int;
    fn EnumWindows(lp_enum_func: unsafe extern "system" fn(Hwnd, isize) -> Bool, l_param: isize) -> Bool;
    fn IsWindowVisible(hwnd: Hwnd) -> Bool;
    fn GetClassNameW(hwnd: Hwnd, class_name: *mut u16, max_count: c_int) -> c_int;
    fn GetWindowTextW(hwnd: Hwnd, string: *mut u16, max_count: c_int) -> c_int;
    fn GetWindowRect(hwnd: Hwnd, rect: *mut Rect) -> Bool;
    fn LoadCursorW(instance: *mut c_void, cursor_name: *const u16) -> *mut c_void;
}

#[link(name = "gdi32")]
extern "system" {
    fn CreateCompatibleDC(hdc: Hdc) -> Hdc;
    fn DeleteDC(hdc: Hdc) -> Bool;
    fn CreateCompatibleBitmap(hdc: Hdc, cx: c_int, cy: c_int) -> Hbitmap;
    fn SelectObject(hdc: Hdc, h: Hgdiobj) -> Hgdiobj;
    fn DeleteObject(ho: Hgdiobj) -> Bool;
    fn BitBlt(hdc: Hdc, x: c_int, y: c_int, cx: c_int, cy: c_int, hdc_src: Hdc, x1: c_int, y1: c_int, rop: u32) -> Bool;
    fn CreateSolidBrush(color: u32) -> Hbrush;
    fn CreatePen(style: c_int, width: c_int, color: u32) -> Hpen;
    fn RoundRect(hdc: Hdc, left: c_int, top: c_int, right: c_int, bottom: c_int, width: c_int, height: c_int) -> Bool;
    fn CreateFontW(
        height: c_int,
        width: c_int,
        escapement: c_int,
        orientation: c_int,
        weight: c_int,
        italic: u32,
        underline: u32,
        strike_out: u32,
        char_set: u32,
        out_precision: u32,
        clip_precision: u32,
        quality: u32,
        pitch_and_family: u32,
        face_name: *const u16,
    ) -> Hfont;
    fn SetBkMode(hdc: Hdc, mode: c_int) -> c_int;
    fn SetTextColor(hdc: Hdc, color: u32) -> u32;
}

const fn rgb(r: u8, g: u8, b: u8) -> u32 {
    (r as u32) | ((g as u32) << 8) | ((b as u32) << 16)
}

fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

fn wide_to_string(buf: &[u16]) -> String {
    let end = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
    String::from_utf16_lossy(&buf[..end])
}

pub fn extract_args_tail(raw_cmd_line: &str) -> &str {
    let trimmed = raw_cmd_line.trim_start();
    if trimmed.is_empty() {
        return "";
    }
    let after_exe = if let Some(rest) = trimmed.strip_prefix('"') {
        match rest.find('"') {
            Some(idx) => &rest[idx + 1..],
            None => "",
        }
    } else {
        match trimmed.find(|c: char| c.is_whitespace()) {
            Some(idx) => &trimmed[idx..],
            None => "",
        }
    };
    after_exe.trim_start()
}

pub fn build_child_command_line(child_exe: &Path, raw_cmd_line: &str) -> String {
    let tail = extract_args_tail(raw_cmd_line);
    if tail.is_empty() {
        format!("\"{}\"", child_exe.display())
    } else {
        format!("\"{}\" {}", child_exe.display(), tail)
    }
}

pub fn glide_ease(t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    // Smooth Material fast-out-slow-in approximation for 120Hz pill glide
    let inv = 1.0 - t;
    if t < 0.5 {
        4.0 * t * t * t
    } else {
        1.0 - (4.0 * inv * inv * inv)
    }
}

pub fn glide_pill_bounds(elapsed_ms: f32) -> (f32, f32) {
    let cycle = (elapsed_ms % 950.0) / 950.0;
    let head = glide_ease((cycle / 0.68).clamp(0.0, 1.0));
    let tail = glide_ease(((cycle - 0.24) / 0.76).clamp(0.0, 1.0));
    let left = (-0.12 + 1.12 * tail).clamp(0.0, 1.0);
    let right = (1.12 * head).clamp(0.0, 1.0);
    (left, right)
}

fn current_exe_dir() -> Option<PathBuf> {
    let mut buf = vec![0u16; 32768];
    let len = unsafe { GetModuleFileNameW(ptr::null_mut(), buf.as_mut_ptr(), buf.len() as u32) };
    if len == 0 || (len as usize) >= buf.len() {
        return None;
    }
    let path = PathBuf::from(String::from_utf16_lossy(&buf[..len as usize]));
    path.parent().map(Path::to_path_buf)
}

fn env_is_one(name: &str) -> bool {
    let wname = to_wide_null(name);
    let mut buf = [0u16; 16];
    let len = unsafe { GetEnvironmentVariableW(wname.as_ptr(), buf.as_mut_ptr(), buf.len() as u32) };
    len == 1 && buf[0] == ('1' as u16)
}

fn enable_dpi_awareness() {
    unsafe {
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr() as *const c_char);
        if user32.is_null() {
            return;
        }
        let proc_ptr = GetProcAddress(user32, b"SetProcessDpiAwarenessContext\0".as_ptr() as *const c_char);
        if !proc_ptr.is_null() {
            type FnTy = unsafe extern "system" fn(*mut c_void) -> Bool;
            let f: FnTy = std::mem::transmute(proc_ptr);
            let _ = f((-4isize) as *mut c_void); // DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2
        }
    }
}

fn system_dpi_scale() -> f32 {
    unsafe {
        let user32 = LoadLibraryA(b"user32.dll\0".as_ptr() as *const c_char);
        if !user32.is_null() {
            let proc_ptr = GetProcAddress(user32, b"GetDpiForSystem\0".as_ptr() as *const c_char);
            if !proc_ptr.is_null() {
                type FnTy = unsafe extern "system" fn() -> u32;
                let f: FnTy = std::mem::transmute(proc_ptr);
                let dpi = f();
                if dpi >= 96 {
                    return dpi as f32 / 96.0;
                }
            }
        }
        1.0
    }
}

fn enable_dwm_round_corners(hwnd: Hwnd) {
    unsafe {
        let dwm = LoadLibraryA(b"dwmapi.dll\0".as_ptr() as *const c_char);
        if dwm.is_null() {
            return;
        }
        let proc_ptr = GetProcAddress(dwm, b"DwmSetWindowAttribute\0".as_ptr() as *const c_char);
        if !proc_ptr.is_null() {
            type FnTy = unsafe extern "system" fn(Hwnd, u32, *const c_void, u32) -> i32;
            let f: FnTy = std::mem::transmute(proc_ptr);
            let pref = DWMWCP_ROUND;
            let _ = f(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, &pref as *const u32 as *const c_void, 4);
        }
    }
}

struct WinmmPeriod {
    end_fn: Option<unsafe extern "system" fn(u32) -> u32>,
}

impl WinmmPeriod {
    fn acquire_1ms() -> Self {
        unsafe {
            let winmm = LoadLibraryA(b"winmm.dll\0".as_ptr() as *const c_char);
            if winmm.is_null() {
                return Self { end_fn: None };
            }
            let begin_ptr = GetProcAddress(winmm, b"timeBeginPeriod\0".as_ptr() as *const c_char);
            let end_ptr = GetProcAddress(winmm, b"timeEndPeriod\0".as_ptr() as *const c_char);
            if !begin_ptr.is_null() {
                let begin: unsafe extern "system" fn(u32) -> u32 = std::mem::transmute(begin_ptr);
                let _ = begin(1);
            }
            let end_fn = if !end_ptr.is_null() {
                Some(std::mem::transmute(end_ptr))
            } else {
                None
            };
            Self { end_fn }
        }
    }
}

impl Drop for WinmmPeriod {
    fn drop(&mut self) {
        if let Some(f) = self.end_fn {
            unsafe {
                let _ = f(1);
            }
        }
    }
}

struct SplashPaintState {
    start: Instant,
    scale: f32,
}

static SPLASH_STATE: OnceLock<SplashPaintState> = OnceLock::new();

unsafe extern "system" fn enum_find_nuvio_window(hwnd: Hwnd, l_param: isize) -> Bool {
    if IsWindowVisible(hwnd) == 0 {
        return 1;
    }
    let mut cls = [0u16; 128];
    let cls_len = GetClassNameW(hwnd, cls.as_mut_ptr(), cls.len() as c_int);
    if cls_len <= 0 {
        return 1;
    }
    let class_name = wide_to_string(&cls[..cls_len as usize]);
    if class_name != "SunAwtFrame" {
        return 1;
    }

    let mut title = [0u16; 256];
    let title_len = GetWindowTextW(hwnd, title.as_mut_ptr(), title.len() as c_int);
    if title_len <= 0 {
        return 1;
    }
    let window_title = wide_to_string(&title[..title_len as usize]);
    if !window_title.starts_with("Nuvio") {
        return 1;
    }

    let mut rect = Rect { left: 0, top: 0, right: 0, bottom: 0 };
    if GetWindowRect(hwnd, &mut rect) != 0 && (rect.right - rect.left) >= 200 && (rect.bottom - rect.top) >= 200 {
        let found_ptr = l_param as *mut bool;
        *found_ptr = true;
        return 0;
    }
    1
}

fn is_nuvio_window_ready() -> bool {
    let mut found = false;
    unsafe {
        EnumWindows(enum_find_nuvio_window, (&mut found as *mut bool) as isize);
    }
    found
}

fn paint_splash(hwnd: Hwnd) {
    unsafe {
        let mut ps = std::mem::zeroed::<PaintStruct>();
        let hdc = BeginPaint(hwnd, &mut ps);
        if hdc.is_null() {
            return;
        }
        let mut rect = Rect { left: 0, top: 0, right: 0, bottom: 0 };
        let w = (ps.rc_paint.right - ps.rc_paint.left).max(1);
        let h = (ps.rc_paint.bottom - ps.rc_paint.top).max(1);
        rect.right = w;
        rect.bottom = h;

        let mem_dc = CreateCompatibleDC(hdc);
        let mem_bmp = CreateCompatibleBitmap(hdc, w, h);
        let old_bmp = SelectObject(mem_dc, mem_bmp);

        // Background #0D0D0D
        let bg_brush = CreateSolidBrush(rgb(0x0D, 0x0D, 0x0D));
        FillRect(mem_dc, &rect, bg_brush);
        DeleteObject(bg_brush);

        // Subtle crisp 1px outer frame #222226
        let border_pen = CreatePen(PS_SOLID, 1, rgb(0x22, 0x22, 0x26));
        let null_brush = CreateSolidBrush(rgb(0x0D, 0x0D, 0x0D));
        let old_pen = SelectObject(mem_dc, border_pen);
        let old_brush = SelectObject(mem_dc, null_brush);
        let scale = SPLASH_STATE.get().map(|s| s.scale).unwrap_or(1.0);
        let corner = (22.0 * scale).round() as c_int;
        RoundRect(mem_dc, 0, 0, w, h, corner, corner);
        SelectObject(mem_dc, old_pen);
        SelectObject(mem_dc, old_brush);
        DeleteObject(border_pen);
        DeleteObject(null_brush);

        let elapsed_ms = SPLASH_STATE
            .get()
            .map(|s| s.start.elapsed().as_secs_f32() * 1000.0)
            .unwrap_or(0.0);

        // Brand title centered slightly above midpoint
        let font_height = -(34.0 * scale).round() as c_int;
        let face = to_wide_null("Segoe UI");
        let font = CreateFontW(
            font_height,
            0,
            0,
            0,
            FW_BOLD,
            0,
            0,
            0,
            DEFAULT_CHARSET,
            OUT_DEFAULT_PRECIS,
            CLIP_DEFAULT_PRECIS,
            CLEARTYPE_QUALITY,
            DEFAULT_PITCH,
            face.as_ptr(),
        );
        let old_font = SelectObject(mem_dc, font);
        SetBkMode(mem_dc, TRANSPARENT);
        let alpha_t = (elapsed_ms / 180.0).clamp(0.0, 1.0);
        let text_lum = (140.0 + 115.0 * alpha_t).round() as u8;
        SetTextColor(mem_dc, rgb(text_lum, text_lum, text_lum));

        let word = to_wide_null("NUVIO");
        let mut text_rect = Rect {
            left: 0,
            top: (h as f32 * 0.26).round() as c_int,
            right: w,
            bottom: (h as f32 * 0.56).round() as c_int,
        };
        DrawTextW(mem_dc, word.as_ptr(), (word.len() - 1) as c_int, &mut text_rect, DT_CENTER | DT_VCENTER | DT_SINGLELINE);
        SelectObject(mem_dc, old_font);
        DeleteObject(font);

        // Gliding progress bar track
        let track_w = (128.0 * scale).round() as c_int;
        let track_h = (3.0 * scale).round().max(2.0) as c_int;
        let track_left = (w - track_w) / 2;
        let track_top = (h as f32 * 0.65).round() as c_int;
        let track_pen = CreatePen(PS_SOLID, 0, rgb(0x2B, 0x2B, 0x30));
        let track_brush = CreateSolidBrush(rgb(0x2B, 0x2B, 0x30));
        let old_p2 = SelectObject(mem_dc, track_pen);
        let old_b2 = SelectObject(mem_dc, track_brush);
        RoundRect(mem_dc, track_left, track_top, track_left + track_w, track_top + track_h, track_h, track_h);
        SelectObject(mem_dc, old_p2);
        SelectObject(mem_dc, old_b2);
        DeleteObject(track_pen);
        DeleteObject(track_brush);

        let (left_frac, right_frac) = glide_pill_bounds(elapsed_ms);
        let seg_left = track_left + ((left_frac * track_w as f32).round() as c_int);
        let seg_right = track_left + ((right_frac * track_w as f32).round() as c_int);
        if seg_right - seg_left >= 2 {
            let pill_pen = CreatePen(PS_SOLID, 0, rgb(0xF5, 0xF5, 0xF7));
            let pill_brush = CreateSolidBrush(rgb(0xF5, 0xF5, 0xF7));
            let op = SelectObject(mem_dc, pill_pen);
            let ob = SelectObject(mem_dc, pill_brush);
            RoundRect(mem_dc, seg_left, track_top, seg_right, track_top + track_h, track_h, track_h);
            SelectObject(mem_dc, op);
            SelectObject(mem_dc, ob);
            DeleteObject(pill_pen);
            DeleteObject(pill_brush);
        }

        BitBlt(hdc, 0, 0, w, h, mem_dc, 0, 0, SRCCOPY);
        SelectObject(mem_dc, old_bmp);
        DeleteObject(mem_bmp);
        DeleteDC(mem_dc);
        EndPaint(hwnd, &ps);
    }
}

unsafe extern "system" fn splash_wnd_proc(hwnd: Hwnd, msg: u32, w_param: usize, l_param: isize) -> isize {
    match msg {
        WM_ERASEBKGND => 1,
        WM_PAINT => {
            paint_splash(hwnd);
            0
        }
        WM_DESTROY => {
            PostQuitMessage(0);
            0
        }
        _ => DefWindowProcW(hwnd, msg, w_param, l_param),
    }
}

fn spawn_child_app(child_exe: &Path) -> Option<ProcessInformation> {
    let raw_ptr = unsafe { GetCommandLineW() };
    let raw_str = if raw_ptr.is_null() {
        String::new()
    } else {
        let mut len = 0usize;
        unsafe {
            while *raw_ptr.add(len) != 0 {
                len += 1;
            }
            String::from_utf16_lossy(std::slice::from_raw_parts(raw_ptr, len))
        }
    };
    let app_w = to_wide_null(&child_exe.to_string_lossy());
    let mut cmd_w = to_wide_null(&build_child_command_line(child_exe, &raw_str));
    let dir_w = child_exe.parent().map(|p| to_wide_null(&p.to_string_lossy()));

    let mut si = unsafe { std::mem::zeroed::<StartupInfoW>() };
    si.cb = std::mem::size_of::<StartupInfoW>() as u32;
    si.dw_flags = STARTF_USESHOWWINDOW;
    si.w_show_window = SW_SHOWNORMAL;
    let mut pi = unsafe { std::mem::zeroed::<ProcessInformation>() };

    let ok = unsafe {
        CreateProcessW(
            app_w.as_ptr(),
            cmd_w.as_mut_ptr(),
            ptr::null_mut(),
            ptr::null_mut(),
            0,
            0,
            ptr::null_mut(),
            dir_w.as_ref().map(|d| d.as_ptr()).unwrap_or(ptr::null()),
            &si,
            &mut pi,
        )
    };
    if ok == 0 {
        None
    } else {
        Some(pi)
    }
}

fn main() {
    let Some(exe_dir) = current_exe_dir() else {
        return;
    };
    let child_exe = exe_dir.join("NuvioApp.exe");
    let Some(pi) = spawn_child_app(&child_exe) else {
        return;
    };

    if env_is_one("NUVIO_NO_SPLASH") {
        unsafe {
            CloseHandle(pi.h_thread);
            CloseHandle(pi.h_process);
        }
        return;
    }

    enable_dpi_awareness();
    let scale = system_dpi_scale();
    let _timer_period = WinmmPeriod::acquire_1ms();

    let _ = SPLASH_STATE.set(SplashPaintState {
        start: Instant::now(),
        scale,
    });

    unsafe {

        let h_inst = GetModuleHandleW(ptr::null());
        let cls_name = to_wide_null("NuvioInstantSplashWindow");
        let wnd_title = to_wide_null("Nuvio Splash");
        let wc = WndClassExW {
            cb_size: std::mem::size_of::<WndClassExW>() as u32,
            style: 0,
            lpfn_wnd_proc: splash_wnd_proc,
            cb_cls_extra: 0,
            cb_wnd_extra: 0,
            h_instance: h_inst,
            h_icon: ptr::null_mut(),
            h_cursor: LoadCursorW(ptr::null_mut(), 32512usize as *const u16),
            hbr_background: ptr::null_mut(),
            lpsz_menu_name: ptr::null(),
            lpsz_class_name: cls_name.as_ptr(),
            h_icon_sm: ptr::null_mut(),
        };
        RegisterClassExW(&wc);

        let win_w = (440.0 * scale).round() as c_int;
        let win_h = (220.0 * scale).round() as c_int;
        let screen_w = GetSystemMetrics(SM_CXSCREEN);
        let screen_h = GetSystemMetrics(SM_CYSCREEN);
        let x = ((screen_w - win_w) / 2).max(0);
        let y = ((screen_h - win_h) / 2).max(0);

        let hwnd = CreateWindowExW(
            WS_EX_LAYERED | WS_EX_TOPMOST | WS_EX_TOOLWINDOW,
            cls_name.as_ptr(),
            wnd_title.as_ptr(),
            WS_POPUP | WS_VISIBLE,
            x,
            y,
            win_w,
            win_h,
            ptr::null_mut(),
            ptr::null_mut(),
            h_inst,
            ptr::null_mut(),
        );
        if hwnd.is_null() {
            CloseHandle(pi.h_thread);
            CloseHandle(pi.h_process);
            return;
        }

        enable_dwm_round_corners(hwnd);
        SetLayeredWindowAttributes(hwnd, 0, 255, LWA_ALPHA);
        UpdateWindow(hwnd);

        let start = Instant::now();
        let max_wait = Duration::from_secs(15);
        let mut ready_at: Option<Instant> = None;
        let mut fade_start: Option<Instant> = None;
        let mut msg = std::mem::zeroed::<Msg>();

        loop {
            while PeekMessageW(&mut msg, ptr::null_mut(), 0, 0, PM_REMOVE) != 0 {
                if msg.message == WM_QUIT {
                    break;
                }
                TranslateMessage(&msg);
                DispatchMessageW(&msg);
            }
            if msg.message == WM_QUIT {
                break;
            }

            if WaitForSingleObject(pi.h_process, 0) == WAIT_OBJECT_0 {
                break;
            }

            let elapsed = start.elapsed();
            if elapsed >= max_wait {
                break;
            }

            if ready_at.is_none() && elapsed >= Duration::from_millis(120) && is_nuvio_window_ready() {
                ready_at = Some(Instant::now());
            }

            if let Some(ra) = ready_at {
                if fade_start.is_none() && ra.elapsed() >= Duration::from_millis(150) {
                    fade_start = Some(Instant::now());
                }
            }

            if let Some(fs) = fade_start {
                let frac = (fs.elapsed().as_secs_f32() / 0.14).clamp(0.0, 1.0);
                let alpha = (255.0 * (1.0 - frac)).round() as u8;
                SetLayeredWindowAttributes(hwnd, 0, alpha, LWA_ALPHA);
                if frac >= 1.0 {
                    break;
                }
            }

            InvalidateRect(hwnd, ptr::null(), 0);
            UpdateWindow(hwnd);
            Sleep(8);
        }

        DestroyWindow(hwnd);
        CloseHandle(pi.h_thread);
        CloseHandle(pi.h_process);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_tail_from_quoted_and_unquoted_command_lines() {
        assert_eq!(
            extract_args_tail(r#""C:\Program Files\Nuvio\Nuvio.exe" nuvio://open"#),
            "nuvio://open"
        );
        assert_eq!(
            extract_args_tail(r#"Nuvio.exe --flag "value""#),
            r#"--flag "value""#
        );
        assert_eq!(extract_args_tail(r#""C:\Nuvio\Nuvio.exe""#), "");
    }

    #[test]
    fn builds_child_command_line_cleanly() {
        let child = Path::new(r"C:\Nuvio\NuvioApp.exe");
        assert_eq!(
            build_child_command_line(child, r#""C:\Nuvio\Nuvio.exe""#),
            r#""C:\Nuvio\NuvioApp.exe""#
        );
        assert_eq!(
            build_child_command_line(child, r#""C:\Nuvio\Nuvio.exe" stremio://test"#),
            r#""C:\Nuvio\NuvioApp.exe" stremio://test"#
        );
    }

    #[test]
    fn glide_pill_stays_bounded_within_track() {
        for ms in (0..1900).step_by(25) {
            let (l, r) = glide_pill_bounds(ms as f32);
            assert!((0.0..=1.0).contains(&l));
            assert!((0.0..=1.0).contains(&r));
            assert!(r >= l);
        }
    }
}
