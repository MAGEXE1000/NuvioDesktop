#![allow(non_snake_case, non_camel_case_types, dead_code)]

use std::collections::HashMap;
use std::ffi::{c_int, c_void};
use std::path::PathBuf;
use std::ptr;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex, Once, OnceLock};
use std::thread::{self, JoinHandle};

pub type Hwnd = *mut c_void;
pub type HInstance = *mut c_void;
pub type HBrush = *mut c_void;
pub type HMonitor = *mut c_void;
pub type Hdc = *mut c_void;
pub type Handle = *mut c_void;
pub type WndProc = unsafe extern "system" fn(Hwnd, u32, usize, isize) -> isize;

pub const WM_NCDESTROY: u32 = 0x0082;
pub const WM_NCCALCSIZE: u32 = 0x0083;
pub const WM_NCHITTEST: u32 = 0x0084;
pub const WM_KEYDOWN: u32 = 0x0100;
pub const WM_SYSKEYDOWN: u32 = 0x0104;
pub const WM_LBUTTONDBLCLK: u32 = 0x0203;
pub const WM_PAINT: u32 = 0x000F;
pub const WM_ERASEBKGND: u32 = 0x0014;
pub const WM_SIZE: u32 = 0x0005;
pub const WM_GETMINMAXINFO: u32 = 0x0024;
pub const WM_WINDOWPOSCHANGED: u32 = 0x0047;
pub const WM_SIZING: u32 = 0x0214;
pub const WM_ENTERSIZEMOVE: u32 = 0x0231;
pub const WM_EXITSIZEMOVE: u32 = 0x0232;
pub const WM_SETREDRAW: u32 = 0x000B;
pub const WM_QUIT: u32 = 0x0012;
pub const WM_TIMER: u32 = 0x0113;
pub const WM_NCLBUTTONDOWN: u32 = 0x00A1;
pub const WM_APPCOMMAND: u32 = 0x0319;
pub const WM_PRINTCLIENT: u32 = 0x0318;
pub const WM_APP: u32 = 0x8000;

pub const CS_OWNDC: u32 = 0x0020;
pub const SRCCOPY: u32 = 0x00CC_0020;
pub const DIB_RGB_COLORS: u32 = 0;
pub const BI_RGB: u32 = 0;
pub const HALFTONE: c_int = 4;

pub const PFD_DRAW_TO_WINDOW: u32 = 0x0000_0004;
pub const PFD_SUPPORT_OPENGL: u32 = 0x0000_0020;
pub const PFD_DOUBLEBUFFER: u32 = 0x0000_0001;
pub const PFD_TYPE_RGBA: u8 = 0;
pub const PFD_MAIN_PLANE: u8 = 0;
pub const APPCOMMAND_MEDIA_NEXTTRACK: u16 = 11;
pub const APPCOMMAND_MEDIA_PREVIOUSTRACK: u16 = 12;
pub const APPCOMMAND_MEDIA_STOP: u16 = 13;
pub const APPCOMMAND_MEDIA_PLAY_PAUSE: u16 = 14;
pub const APPCOMMAND_MEDIA_PLAY: u16 = 46;
pub const APPCOMMAND_MEDIA_PAUSE: u16 = 47;
pub const WM_NUVIO_TASK: u32 = WM_APP + 0x4E50;
pub const NUVIO_TIMER_ID: usize = 0x4E50;

pub const WS_CHILD: isize = 0x4000_0000;
pub const WS_VISIBLE: isize = 0x1000_0000;
pub const WS_CLIPSIBLINGS: isize = 0x0400_0000;
pub const WS_CLIPCHILDREN: isize = 0x0200_0000;
pub const WS_POPUP: isize = 0x8000_0000u32 as isize;
pub const WS_CAPTION: isize = 0x00C0_0000;
pub const WS_SYSMENU: isize = 0x0008_0000;
pub const WS_THICKFRAME: isize = 0x0004_0000;
pub const WS_MINIMIZEBOX: isize = 0x0002_0000;
pub const WS_MAXIMIZEBOX: isize = 0x0001_0000;

pub const WS_EX_DLGMODALFRAME: isize = 0x0000_0001;
pub const WS_EX_TOOLWINDOW: isize = 0x0000_0080;
pub const WS_EX_WINDOWEDGE: isize = 0x0000_0100;
pub const WS_EX_CLIENTEDGE: isize = 0x0000_0200;
pub const WS_EX_STATICEDGE: isize = 0x0002_0000;
pub const WS_EX_APPWINDOW: isize = 0x0004_0000;

pub const GWL_STYLE: c_int = -16;
pub const GWL_EXSTYLE: c_int = -20;
pub const GWLP_WNDPROC: c_int = -4;
pub const GWLP_USERDATA: c_int = -21;
pub const GCLP_HBRBACKGROUND: c_int = -10;

pub const CS_DBLCLKS: u32 = 0x0008;
pub const BLACK_BRUSH: c_int = 4;

pub const SWP_NOSIZE: u32 = 0x0001;
pub const SWP_NOMOVE: u32 = 0x0002;
pub const SWP_NOZORDER: u32 = 0x0004;
pub const SWP_NOREDRAW: u32 = 0x0008;
pub const SWP_NOACTIVATE: u32 = 0x0010;
pub const SWP_FRAMECHANGED: u32 = 0x0020;
pub const SWP_SHOWWINDOW: u32 = 0x0040;
pub const SWP_HIDEWINDOW: u32 = 0x0080;
pub const SWP_NOCOPYBITS: u32 = 0x0100;
pub const SWP_NOOWNERZORDER: u32 = 0x0200;
pub const SWP_ASYNCWINDOWPOS: u32 = 0x4000;

pub const SW_HIDE: c_int = 0;
pub const SW_SHOW: c_int = 5;
pub const SW_MAXIMIZE: c_int = 3;
pub const SW_SHOWNORMAL: c_int = 1;
pub const SW_RESTORE: c_int = 9;
pub const HWND_TOP: Hwnd = ptr::null_mut();

pub const GA_ROOT: u32 = 2;
pub const MONITOR_DEFAULTTONEAREST: u32 = 2;
pub const HTCAPTION: usize = 2;
pub const HTCLIENT: isize = 1;
pub const HTLEFT: isize = 10;
pub const HTRIGHT: isize = 11;
pub const HTTOP: isize = 12;
pub const HTTOPLEFT: isize = 13;
pub const HTTOPRIGHT: isize = 14;
pub const HTBOTTOM: isize = 15;
pub const HTBOTTOMLEFT: isize = 16;
pub const HTBOTTOMRIGHT: isize = 17;

pub const WMSZ_LEFT: usize = 1;
pub const WMSZ_RIGHT: usize = 2;
pub const WMSZ_TOP: usize = 3;
pub const WMSZ_TOPLEFT: usize = 4;
pub const WMSZ_TOPRIGHT: usize = 5;
pub const WMSZ_BOTTOM: usize = 6;
pub const WMSZ_BOTTOMLEFT: usize = 7;
pub const WMSZ_BOTTOMRIGHT: usize = 8;

pub const RDW_INVALIDATE: u32 = 0x0001;
pub const RDW_ERASE: u32 = 0x0004;
pub const RDW_UPDATENOW: u32 = 0x0100;
pub const RDW_FRAME: u32 = 0x0400;
pub const RDW_ALLCHILDREN: u32 = 0x0080;

pub const SMTO_NORMAL: u32 = 0x0000;
pub const SMTO_ABORTIFHUNG: u32 = 0x0002;

pub const ES_SYSTEM_REQUIRED: u32 = 0x0000_0001;
pub const ES_DISPLAY_REQUIRED: u32 = 0x0000_0002;
pub const ES_CONTINUOUS: u32 = 0x8000_0000;

const DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY: u32 = 19;
const DWMWA_USE_IMMERSIVE_DARK_MODE: u32 = 20;
const DWMWA_WINDOW_CORNER_PREFERENCE: u32 = 33;
const DWMWA_BORDER_COLOR: u32 = 34;
const DWMWA_CAPTION_COLOR: u32 = 35;
const DWMWA_TEXT_COLOR: u32 = 36;
const DWMWCP_ROUND: u32 = 2;

const PROP_PIP_OLD_PROC: &str = "NuvioPipOldProc";
const PROP_PIP_RATIO: &str = "NuvioPipRatio";
const PROP_PIP_PLAYER: &str = "NuvioPipPlayer";

#[repr(C)]
#[derive(Copy, Clone, Default)]
pub struct Point {
    pub x: i32,
    pub y: i32,
}

#[repr(C)]
#[derive(Copy, Clone, Default)]
pub struct Rect {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

#[repr(C)]
#[derive(Copy, Clone)]
pub struct WindowPlacement {
    pub length: u32,
    pub flags: u32,
    pub show_cmd: u32,
    pub pt_min_position: Point,
    pub pt_max_position: Point,
    pub rc_normal_position: Rect,
}

impl Default for WindowPlacement {
    fn default() -> Self {
        Self {
            length: std::mem::size_of::<Self>() as u32,
            flags: 0,
            show_cmd: 0,
            pt_min_position: Point::default(),
            pt_max_position: Point::default(),
            rc_normal_position: Rect::default(),
        }
    }
}

#[repr(C)]
pub struct MonitorInfo {
    pub cb_size: u32,
    pub rc_monitor: Rect,
    pub rc_work: Rect,
    pub dw_flags: u32,
}

#[repr(C)]
pub struct MinMaxInfo {
    pub pt_reserved: Point,
    pub pt_max_size: Point,
    pub pt_max_position: Point,
    pub pt_min_track_size: Point,
    pub pt_max_track_size: Point,
}

#[repr(C)]
pub struct WindowPos {
    pub hwnd: Hwnd,
    pub hwnd_insert_after: Hwnd,
    pub x: i32,
    pub y: i32,
    pub cx: i32,
    pub cy: i32,
    pub flags: u32,
}

#[repr(C)]
pub struct Margins {
    pub cx_left_width: c_int,
    pub cx_right_width: c_int,
    pub cy_top_height: c_int,
    pub cy_bottom_height: c_int,
}

#[repr(C)]
pub struct WndClassExW {
    pub cb_size: u32,
    pub style: u32,
    pub lpfn_wnd_proc: WndProc,
    pub cb_cls_extra: c_int,
    pub cb_wnd_extra: c_int,
    pub h_instance: HInstance,
    pub h_icon: *mut c_void,
    pub h_cursor: *mut c_void,
    pub hbr_background: HBrush,
    pub lpsz_menu_name: *const u16,
    pub lpsz_class_name: *const u16,
    pub h_icon_sm: *mut c_void,
}

#[repr(C)]
pub struct Msg {
    pub hwnd: Hwnd,
    pub message: u32,
    pub w_param: usize,
    pub l_param: isize,
    pub time: u32,
    pub pt: Point,
}

#[repr(C)]
pub struct PaintStruct {
    pub hdc: Hdc,
    pub f_erase: i32,
    pub rc_paint: Rect,
    pub f_restore: i32,
    pub f_inc_update: i32,
    pub rgb_reserved: [u8; 32],
}

#[repr(C)]
pub struct BitmapInfoHeader {
    pub bi_size: u32,
    pub bi_width: i32,
    pub bi_height: i32,
    pub bi_planes: u16,
    pub bi_bit_count: u16,
    pub bi_compression: u32,
    pub bi_size_image: u32,
    pub bi_x_pels_per_meter: i32,
    pub bi_y_pels_per_meter: i32,
    pub bi_clr_used: u32,
    pub bi_clr_important: u32,
}

#[repr(C)]
pub struct RgbQuad {
    pub rgb_blue: u8,
    pub rgb_green: u8,
    pub rgb_red: u8,
    pub rgb_reserved: u8,
}

#[repr(C)]
pub struct BitmapInfo {
    pub bmi_header: BitmapInfoHeader,
    pub bmi_colors: [RgbQuad; 1],
}

#[repr(C)]
pub struct PixelFormatDescriptor {
    pub n_size: u16,
    pub n_version: u16,
    pub dw_flags: u32,
    pub i_pixel_type: u8,
    pub c_color_bits: u8,
    pub c_red_bits: u8,
    pub c_red_shift: u8,
    pub c_green_bits: u8,
    pub c_green_shift: u8,
    pub c_blue_bits: u8,
    pub c_blue_shift: u8,
    pub c_alpha_bits: u8,
    pub c_alpha_shift: u8,
    pub c_accum_bits: u8,
    pub c_accum_red_bits: u8,
    pub c_accum_green_bits: u8,
    pub c_accum_blue_bits: u8,
    pub c_accum_alpha_bits: u8,
    pub c_depth_bits: u8,
    pub c_stencil_bits: u8,
    pub c_aux_buffers: u8,
    pub i_layer_type: u8,
    pub b_reserved: u8,
    pub dw_layer_mask: u32,
    pub dw_visible_mask: u32,
    pub dw_damage_mask: u32,
}

#[link(name = "user32")]
extern "system" {
    pub fn IsWindow(hWnd: Hwnd) -> i32;
    pub fn IsWindowVisible(hWnd: Hwnd) -> i32;
    pub fn IsIconic(hWnd: Hwnd) -> i32;
    pub fn IsZoomed(hWnd: Hwnd) -> i32;
    pub fn ShowWindow(hWnd: Hwnd, nCmdShow: c_int) -> i32;
    pub fn SetFocus(hWnd: Hwnd) -> Hwnd;
    pub fn SetParent(hWndChild: Hwnd, hWndNewParent: Hwnd) -> Hwnd;
    pub fn GetAncestor(hwnd: Hwnd, gaFlags: u32) -> Hwnd;
    pub fn GetClientRect(hWnd: Hwnd, lpRect: *mut Rect) -> i32;
    pub fn GetWindowRect(hWnd: Hwnd, lpRect: *mut Rect) -> i32;
    pub fn SetWindowPos(
        hWnd: Hwnd,
        hWndInsertAfter: Hwnd,
        X: c_int,
        Y: c_int,
        cx: c_int,
        cy: c_int,
        uFlags: u32,
    ) -> i32;
    pub fn GetWindowLongPtrW(hWnd: Hwnd, nIndex: c_int) -> isize;
    pub fn SetWindowLongPtrW(hWnd: Hwnd, nIndex: c_int, dwNewLong: isize) -> isize;
    pub fn SetClassLongPtrW(hWnd: Hwnd, nIndex: c_int, dwNewLong: isize) -> usize;
    pub fn RegisterClassExW(lpwcx: *const WndClassExW) -> u16;
    pub fn CreateWindowExW(
        dwExStyle: u32,
        lpClassName: *const u16,
        lpWindowName: *const u16,
        dwStyle: u32,
        X: c_int,
        Y: c_int,
        nWidth: c_int,
        nHeight: c_int,
        hWndParent: Hwnd,
        hMenu: *mut c_void,
        hInstance: HInstance,
        lpParam: *mut c_void,
    ) -> Hwnd;
    pub fn DestroyWindow(hWnd: Hwnd) -> i32;
    pub fn DefWindowProcW(hWnd: Hwnd, Msg: u32, wParam: usize, lParam: isize) -> isize;
    pub fn CallWindowProcW(
        lpPrevWndFunc: WndProc,
        hWnd: Hwnd,
        Msg: u32,
        wParam: usize,
        lParam: isize,
    ) -> isize;
    pub fn GetPropW(hWnd: Hwnd, lpString: *const u16) -> Handle;
    pub fn SetPropW(hWnd: Hwnd, lpString: *const u16, hData: Handle) -> i32;
    pub fn RemovePropW(hWnd: Hwnd, lpString: *const u16) -> Handle;
    pub fn PostMessageW(hWnd: Hwnd, Msg: u32, wParam: usize, lParam: isize) -> i32;
    pub fn PostThreadMessageW(idThread: u32, Msg: u32, wParam: usize, lParam: isize) -> i32;
    pub fn SendMessageW(hWnd: Hwnd, Msg: u32, wParam: usize, lParam: isize) -> isize;
    pub fn SendMessageTimeoutW(
        hWnd: Hwnd,
        Msg: u32,
        wParam: usize,
        lParam: isize,
        fuFlags: u32,
        uTimeout: u32,
        lpdwResult: *mut usize,
    ) -> isize;
    pub fn GetMessageW(lpMsg: *mut Msg, hWnd: Hwnd, wMsgFilterMin: u32, wMsgFilterMax: u32) -> i32;
    pub fn TranslateMessage(lpMsg: *const Msg) -> i32;
    pub fn DispatchMessageW(lpMsg: *const Msg) -> isize;
    pub fn PostQuitMessage(nExitCode: c_int);
    pub fn SetTimer(hWnd: Hwnd, nIDEvent: usize, uElapse: u32, lpTimerFunc: *const c_void)
        -> usize;
    pub fn KillTimer(hWnd: Hwnd, uIDEvent: usize) -> i32;
    pub fn ReleaseCapture() -> i32;
    pub fn GetCursorPos(lpPoint: *mut Point) -> i32;
    pub fn FillRect(hDC: Hdc, lprc: *const Rect, hbr: HBrush) -> c_int;
    pub fn RedrawWindow(
        hWnd: Hwnd,
        lprcUpdate: *const Rect,
        hrgnUpdate: *mut c_void,
        flags: u32,
    ) -> i32;
    pub fn MonitorFromWindow(hwnd: Hwnd, dwFlags: u32) -> HMonitor;
    pub fn GetMonitorInfoW(hMonitor: HMonitor, lpmi: *mut MonitorInfo) -> i32;
    pub fn GetWindowPlacement(hWnd: Hwnd, lpwndpl: *mut WindowPlacement) -> i32;
    pub fn SetWindowPlacement(hWnd: Hwnd, lpwndpl: *const WindowPlacement) -> i32;
    pub fn GetDC(hWnd: Hwnd) -> Hdc;
    pub fn ReleaseDC(hWnd: Hwnd, hDC: Hdc) -> i32;
    pub fn BeginPaint(hWnd: Hwnd, lpPaint: *mut PaintStruct) -> Hdc;
    pub fn EndPaint(hWnd: Hwnd, lpPaint: *const PaintStruct) -> i32;
    pub fn InvalidateRect(hWnd: Hwnd, lpRect: *const Rect, bErase: i32) -> i32;
}

#[link(name = "kernel32")]
extern "system" {
    pub fn GetCurrentProcess() -> Handle;
    pub fn GetCurrentThread() -> Handle;
    pub fn GetCurrentThreadId() -> u32;
    pub fn SetThreadPriority(hThread: Handle, nPriority: c_int) -> i32;
    pub fn GetModuleFileNameW(hModule: HInstance, lpFilename: *mut u16, nSize: u32) -> u32;
    pub fn GetModuleHandleExW(
        dwFlags: u32,
        lpModuleName: *const u16,
        phModule: *mut HInstance,
    ) -> i32;
    pub fn SetThreadExecutionState(esFlags: u32) -> u32;
    pub fn LoadLibraryA(lpLibFileName: *const u8) -> HInstance;
    pub fn GetProcAddress(hModule: HInstance, lpProcName: *const u8) -> *const c_void;
}

const THREAD_PRIORITY_ABOVE_NORMAL: c_int = 1;
const THREAD_PRIORITY_BELOW_NORMAL: c_int = -1;

pub unsafe fn raise_current_thread_priority() -> bool {
    SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_ABOVE_NORMAL) != 0
}

pub unsafe fn lower_current_thread_priority() -> bool {
    SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_BELOW_NORMAL) != 0
}

type AvSetMmThreadCharacteristicsWFn = unsafe extern "system" fn(*const u16, *mut u32) -> *mut c_void;
type AvSetMmThreadPriorityFn = unsafe extern "system" fn(*mut c_void, i32) -> i32;
type AvRevertMmThreadCharacteristicsFn = unsafe extern "system" fn(*mut c_void) -> i32;

const AVRT_PRIORITY_NORMAL: i32 = 0;

pub unsafe fn register_mmcss_playback_thread() -> *mut c_void {
    static AV_SET_CHARS: OnceLock<Option<AvSetMmThreadCharacteristicsWFn>> = OnceLock::new();
    static AV_SET_PRIO: OnceLock<Option<AvSetMmThreadPriorityFn>> = OnceLock::new();

    let set_chars = AV_SET_CHARS.get_or_init(|| {
        let m = LoadLibraryA(b"avrt.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"AvSetMmThreadCharacteristicsW\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, AvSetMmThreadCharacteristicsWFn>(p))
        }
    });
    let set_prio = AV_SET_PRIO.get_or_init(|| {
        let m = LoadLibraryA(b"avrt.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"AvSetMmThreadPriority\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, AvSetMmThreadPriorityFn>(p))
        }
    });

    let Some(func) = set_chars else {
        return ptr::null_mut();
    };
    let task_name: [u16; 9] = [
        b'P' as u16,
        b'l' as u16,
        b'a' as u16,
        b'y' as u16,
        b'b' as u16,
        b'a' as u16,
        b'c' as u16,
        b'k' as u16,
        0,
    ];
    let mut task_index: u32 = 0;
    let handle = func(task_name.as_ptr(), &mut task_index);
    if !handle.is_null() {
        if let Some(prio_fn) = set_prio {
            let _ = prio_fn(handle, AVRT_PRIORITY_NORMAL);
        }
    }
    handle
}

pub unsafe fn revert_mmcss_thread(handle: *mut c_void) {
    if handle.is_null() {
        return;
    }
    static AV_REVERT: OnceLock<Option<AvRevertMmThreadCharacteristicsFn>> = OnceLock::new();
    let revert = AV_REVERT.get_or_init(|| {
        let m = LoadLibraryA(b"avrt.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"AvRevertMmThreadCharacteristics\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, AvRevertMmThreadCharacteristicsFn>(p))
        }
    });
    if let Some(func) = revert {
        let _ = func(handle);
    }
}

type GetStockObjectFn = unsafe extern "system" fn(c_int) -> *mut c_void;
type StretchDIBitsFn = unsafe extern "system" fn(
    Hdc,
    c_int,
    c_int,
    c_int,
    c_int,
    c_int,
    c_int,
    c_int,
    c_int,
    *const c_void,
    *const BitmapInfo,
    u32,
    u32,
) -> c_int;
type SetStretchBltModeFn = unsafe extern "system" fn(Hdc, c_int) -> c_int;
type ChoosePixelFormatFn = unsafe extern "system" fn(Hdc, *const PixelFormatDescriptor) -> c_int;
type SetPixelFormatFn = unsafe extern "system" fn(Hdc, c_int, *const PixelFormatDescriptor) -> i32;
type DwmSetWindowAttributeFn =
    unsafe extern "system" fn(Hwnd, u32, *const c_void, u32) -> i32;
type DwmExtendFrameIntoClientAreaFn = unsafe extern "system" fn(Hwnd, *const Margins) -> i32;

#[repr(C, packed(1))]
#[derive(Copy, Clone, Default)]
struct UnsignedRatio {
    ui_numerator: u32,
    ui_denominator: u32,
}

#[repr(C, packed(1))]
#[derive(Copy, Clone, Default)]
struct DwmTimingInfo {
    cb_size: u32,
    rate_refresh: UnsignedRatio,
    qpc_refresh_period: u64,
    rate_compose: UnsignedRatio,
    qpc_vblank: u64,
    c_refresh: u64,
    c_dx_refresh: u32,
    qpc_compose: u64,
    c_frame: u64,
    c_dx_present: u32,
    c_refresh_frame: u64,
    c_frame_submitted: u64,
    c_dx_present_submitted: u32,
    c_frame_confirmed: u64,
    c_dx_present_confirmed: u32,
    c_refresh_confirmed: u64,
    c_dx_refresh_confirmed: u32,
    c_frames_late: u64,
    c_frames_outstanding: u32,
    c_frame_displayed: u64,
    qpc_frame_displayed: u64,
    c_refresh_frame_displayed: u64,
    c_frame_complete: u64,
    qpc_frame_complete: u64,
    c_frame_pending: u64,
    qpc_frame_pending: u64,
    c_frames_displayed: u64,
    c_frames_complete: u64,
    c_frames_pending: u64,
    c_frames_available: u64,
    c_frames_dropped: u64,
    c_frames_missed: u64,
    c_refresh_next_displayed: u64,
    c_refresh_next_presented: u64,
    c_refreshes_displayed: u64,
    c_refreshes_presented: u64,
    c_refresh_started: u64,
    c_pixels_received: u64,
    c_pixels_drawn: u64,
    c_buffers_empty: u64,
}

type DwmGetCompositionTimingInfoFn = unsafe extern "system" fn(Hwnd, *mut DwmTimingInfo) -> i32;
type SetProcessWorkingSetSizeExFn =
    unsafe extern "system" fn(Handle, usize, usize, u32) -> i32;
type EmptyWorkingSetFn = unsafe extern "system" fn(Handle) -> i32;

unsafe fn gdi32_proc(name: &[u8]) -> Option<*const c_void> {
    static GDI32: OnceLock<usize> = OnceLock::new();
    let module = *GDI32.get_or_init(|| LoadLibraryA(b"gdi32.dll\0".as_ptr()) as usize) as HInstance;
    if module.is_null() {
        return None;
    }
    let proc_ptr = GetProcAddress(module, name.as_ptr());
    if proc_ptr.is_null() {
        None
    } else {
        Some(proc_ptr)
    }
}

pub unsafe fn stretch_di_bits(
    hdc: Hdc,
    x_dest: c_int,
    y_dest: c_int,
    dest_w: c_int,
    dest_h: c_int,
    x_src: c_int,
    y_src: c_int,
    src_w: c_int,
    src_h: c_int,
    bits: *const c_void,
    bmi: *const BitmapInfo,
) -> c_int {
    static FN: OnceLock<Option<StretchDIBitsFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        gdi32_proc(b"StretchDIBits\0")
            .map(|p| std::mem::transmute::<*const c_void, StretchDIBitsFn>(p))
    });
    match f {
        Some(func) => func(
            hdc,
            x_dest,
            y_dest,
            dest_w,
            dest_h,
            x_src,
            y_src,
            src_w,
            src_h,
            bits,
            bmi,
            DIB_RGB_COLORS,
            SRCCOPY,
        ),
        None => 0,
    }
}

pub unsafe fn set_stretch_blt_mode(hdc: Hdc, mode: c_int) {
    static FN: OnceLock<Option<SetStretchBltModeFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        gdi32_proc(b"SetStretchBltMode\0")
            .map(|p| std::mem::transmute::<*const c_void, SetStretchBltModeFn>(p))
    });
    if let Some(func) = f {
        let _ = func(hdc, mode);
    }
}

pub unsafe fn choose_pixel_format(hdc: Hdc, pfd: *const PixelFormatDescriptor) -> c_int {
    static FN: OnceLock<Option<ChoosePixelFormatFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        gdi32_proc(b"ChoosePixelFormat\0")
            .map(|p| std::mem::transmute::<*const c_void, ChoosePixelFormatFn>(p))
    });
    match f {
        Some(func) => func(hdc, pfd),
        None => 0,
    }
}

pub unsafe fn set_pixel_format(
    hdc: Hdc,
    format: c_int,
    pfd: *const PixelFormatDescriptor,
) -> i32 {
    static FN: OnceLock<Option<SetPixelFormatFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        gdi32_proc(b"SetPixelFormat\0")
            .map(|p| std::mem::transmute::<*const c_void, SetPixelFormatFn>(p))
    });
    match f {
        Some(func) => func(hdc, format, pfd),
        None => 0,
    }
}

/// Trims cold startup/shader-compiler pages from the current Windows working set.
pub fn trim_process_working_set() -> bool {
    static SET_WS_FN: OnceLock<Option<SetProcessWorkingSetSizeExFn>> = OnceLock::new();
    static EMPTY_WS_FN: OnceLock<Option<EmptyWorkingSetFn>> = OnceLock::new();

    unsafe {
        let proc_handle = GetCurrentProcess();
        let set_ws = SET_WS_FN.get_or_init(|| {
            let m = LoadLibraryA(b"kernel32.dll\0".as_ptr());
            if m.is_null() {
                return None;
            }
            let p = GetProcAddress(m, b"SetProcessWorkingSetSizeEx\0".as_ptr());
            if p.is_null() {
                None
            } else {
                Some(std::mem::transmute::<*const c_void, SetProcessWorkingSetSizeExFn>(p))
            }
        });
        let empty_ws = EMPTY_WS_FN.get_or_init(|| {
            let k32 = LoadLibraryA(b"kernel32.dll\0".as_ptr());
            if !k32.is_null() {
                let p = GetProcAddress(k32, b"K32EmptyWorkingSet\0".as_ptr());
                if !p.is_null() {
                    return Some(std::mem::transmute::<*const c_void, EmptyWorkingSetFn>(p));
                }
            }
            let psapi = LoadLibraryA(b"psapi.dll\0".as_ptr());
            if psapi.is_null() {
                return None;
            }
            let p = GetProcAddress(psapi, b"EmptyWorkingSet\0".as_ptr());
            if p.is_null() {
                None
            } else {
                Some(std::mem::transmute::<*const c_void, EmptyWorkingSetFn>(p))
            }
        });

        let ws_ok = match set_ws {
            Some(func) => func(proc_handle, usize::MAX, usize::MAX, 0) != 0,
            None => false,
        };
        let empty_ok = match empty_ws {
            Some(func) => func(proc_handle) != 0,
            None => false,
        };
        ws_ok || empty_ok
    }
}

unsafe fn GetStockObject(i: c_int) -> *mut c_void {
    static FN: OnceLock<Option<GetStockObjectFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        let m = LoadLibraryA(b"gdi32.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"GetStockObject\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, GetStockObjectFn>(p))
        }
    });
    match f {
        Some(func) => func(i),
        None => ptr::null_mut(),
    }
}

unsafe fn DwmSetWindowAttribute(
    hwnd: Hwnd,
    dw_attribute: u32,
    pv_attribute: *const c_void,
    cb_attribute: u32,
) -> i32 {
    static FN: OnceLock<Option<DwmSetWindowAttributeFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        let m = LoadLibraryA(b"dwmapi.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"DwmSetWindowAttribute\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, DwmSetWindowAttributeFn>(p))
        }
    });
    match f {
        Some(func) => func(hwnd, dw_attribute, pv_attribute, cb_attribute),
        None => -1,
    }
}

unsafe fn DwmExtendFrameIntoClientArea(hwnd: Hwnd, p_mar_inset: *const Margins) -> i32 {
    static FN: OnceLock<Option<DwmExtendFrameIntoClientAreaFn>> = OnceLock::new();
    let f = FN.get_or_init(|| {
        let m = LoadLibraryA(b"dwmapi.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"DwmExtendFrameIntoClientArea\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, DwmExtendFrameIntoClientAreaFn>(p))
        }
    });
    match f {
        Some(func) => func(hwnd, p_mar_inset),
        None => -1,
    }
}

pub unsafe fn query_dwm_refresh_rate_hz() -> Option<f64> {
    static FN: OnceLock<Option<DwmGetCompositionTimingInfoFn>> = OnceLock::new();
    let func = (*FN.get_or_init(|| {
        let m = LoadLibraryA(b"dwmapi.dll\0".as_ptr());
        if m.is_null() {
            return None;
        }
        let p = GetProcAddress(m, b"DwmGetCompositionTimingInfo\0".as_ptr());
        if p.is_null() {
            None
        } else {
            Some(std::mem::transmute::<*const c_void, DwmGetCompositionTimingInfoFn>(p))
        }
    }))?;
    let mut info = DwmTimingInfo {
        cb_size: std::mem::size_of::<DwmTimingInfo>() as u32,
        ..Default::default()
    };
    let hr = func(ptr::null_mut(), &mut info);
    if hr != 0 {
        return None;
    }
    let rate = info.rate_refresh;
    if rate.ui_denominator == 0 {
        return None;
    }
    let hz = rate.ui_numerator as f64 / rate.ui_denominator as f64;
    if hz.is_finite() && (24.0..=480.0).contains(&hz) {
        Some(hz)
    } else {
        None
    }
}

const GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS: u32 = 0x0000_0004;
const GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT: u32 = 0x0000_0002;

static G_MODULE: AtomicUsize = AtomicUsize::new(0);

pub fn set_module(hinst: HInstance) {
    G_MODULE.store(hinst as usize, Ordering::SeqCst);
}

pub fn module_instance() -> HInstance {
    let cached = G_MODULE.load(Ordering::SeqCst);
    if cached != 0 {
        return cached as HInstance;
    }
    let mut hmod: HInstance = ptr::null_mut();
    unsafe {
        if GetModuleHandleExW(
            GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS
                | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
            module_instance as *const u16,
            &mut hmod,
        ) != 0
            && !hmod.is_null()
        {
            G_MODULE.store(hmod as usize, Ordering::SeqCst);
            return hmod;
        }
    }
    ptr::null_mut()
}

pub fn module_directory() -> Option<PathBuf> {
    let hmod = module_instance();
    if hmod.is_null() {
        return None;
    }
    let mut buf = vec![0u16; 32768];
    let len = unsafe { GetModuleFileNameW(hmod, buf.as_mut_ptr(), buf.len() as u32) };
    if len == 0 || (len as usize) >= buf.len() {
        return None;
    }
    let path = PathBuf::from(String::from_utf16_lossy(&buf[..len as usize]));
    path.parent().map(PathBuf::from)
}

pub fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

pub const CONTAINER_WINDOW_CLASS: &str = "NuvioPlayerBridgeContainerWindow";

static REGISTER_ONCE: Once = Once::new();

pub unsafe extern "system" fn container_wnd_proc(
    hwnd: Hwnd,
    message: u32,
    w_param: usize,
    l_param: isize,
) -> isize {
    match message {
        WM_ERASEBKGND => {
            if crate::capture_render::container_has_frame(hwnd) {
                return 1;
            }
            let mut rect = Rect::default();
            GetClientRect(hwnd, &mut rect);
            FillRect(
                w_param as Hdc,
                &rect,
                GetStockObject(BLACK_BRUSH) as HBrush,
            );
            1
        }
        WM_PAINT => {
            if crate::capture_render::is_container_registered(hwnd) {
                let mut ps: PaintStruct = std::mem::zeroed();
                let hdc = BeginPaint(hwnd, &mut ps);
                if !crate::capture_render::paint_container_to_hdc(hwnd, hdc) {
                    let mut rect = Rect::default();
                    GetClientRect(hwnd, &mut rect);
                    FillRect(hdc, &rect, GetStockObject(BLACK_BRUSH) as HBrush);
                }
                EndPaint(hwnd, &ps);
                return 0;
            }
            DefWindowProcW(hwnd, message, w_param, l_param)
        }
        WM_PRINTCLIENT => {
            if crate::capture_render::is_container_registered(hwnd) {
                let hdc = w_param as Hdc;
                if !crate::capture_render::paint_container_to_hdc(hwnd, hdc) {
                    let mut rect = Rect::default();
                    GetClientRect(hwnd, &mut rect);
                    FillRect(hdc, &rect, GetStockObject(BLACK_BRUSH) as HBrush);
                }
                return 0;
            }
            DefWindowProcW(hwnd, message, w_param, l_param)
        }
        WM_SIZE => {
            let w = (l_param & 0xFFFF) as i16 as i32;
            let h = ((l_param >> 16) & 0xFFFF) as i16 as i32;
            if w > 0 && h > 0 {
                crate::capture_render::notify_container_resized(hwnd, w, h);
            }
            DefWindowProcW(hwnd, message, w_param, l_param)
        }
        WM_NCDESTROY => {
            crate::capture_render::unregister_container(hwnd);
            DefWindowProcW(hwnd, message, w_param, l_param)
        }
        _ => DefWindowProcW(hwnd, message, w_param, l_param),
    }
}

pub fn register_container_class() {
    REGISTER_ONCE.call_once(|| {
        let class_name = to_wide_null(CONTAINER_WINDOW_CLASS);
        let mut wc = WndClassExW {
            cb_size: std::mem::size_of::<WndClassExW>() as u32,
            style: CS_DBLCLKS,
            lpfn_wnd_proc: container_wnd_proc,
            cb_cls_extra: 0,
            cb_wnd_extra: 0,
            h_instance: module_instance(),
            h_icon: ptr::null_mut(),
            h_cursor: ptr::null_mut(),
            hbr_background: unsafe { GetStockObject(BLACK_BRUSH) as HBrush },
            lpsz_menu_name: ptr::null(),
            lpsz_class_name: class_name.as_ptr(),
            h_icon_sm: ptr::null_mut(),
        };
        unsafe {
            RegisterClassExW(&mut wc as *mut WndClassExW);
        }
    });
}

#[derive(Copy, Clone)]
struct DwmChromeColors {
    dark_mode: bool,
    caption: u32,
    border: u32,
    text: u32,
}

#[derive(Copy, Clone)]
struct BorderlessFullscreenState {
    style: isize,
    ex_style: isize,
    placement: WindowPlacement,
}

static DWM_CHROME_COLORS: OnceLock<Mutex<HashMap<usize, DwmChromeColors>>> = OnceLock::new();
static FULLSCREEN_STATES: OnceLock<Mutex<HashMap<usize, BorderlessFullscreenState>>> =
    OnceLock::new();

fn dwm_colors_map() -> &'static Mutex<HashMap<usize, DwmChromeColors>> {
    DWM_CHROME_COLORS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn fullscreen_states_map() -> &'static Mutex<HashMap<usize, BorderlessFullscreenState>> {
    FULLSCREEN_STATES.get_or_init(|| Mutex::new(HashMap::new()))
}

#[inline]
pub fn rgb_to_colorref(rgb: i32) -> u32 {
    let r = ((rgb >> 16) & 0xFF) as u32;
    let g = ((rgb >> 8) & 0xFF) as u32;
    let b = (rgb & 0xFF) as u32;
    r | (g << 8) | (b << 16)
}

pub unsafe fn apply_dwm_window_chrome(
    hwnd: Hwnd,
    dark_mode: bool,
    caption: u32,
    border: u32,
    text: u32,
) {
    if hwnd.is_null() || IsWindow(hwnd) == 0 {
        return;
    }
    let enabled: i32 = if dark_mode { 1 } else { 0 };
    let hr = DwmSetWindowAttribute(
        hwnd,
        DWMWA_USE_IMMERSIVE_DARK_MODE,
        (&enabled as *const i32).cast(),
        std::mem::size_of::<i32>() as u32,
    );
    if hr < 0 {
        let _ = DwmSetWindowAttribute(
            hwnd,
            DWMWA_USE_IMMERSIVE_DARK_MODE_LEGACY,
            (&enabled as *const i32).cast(),
            std::mem::size_of::<i32>() as u32,
        );
    }
    let _ = DwmSetWindowAttribute(
        hwnd,
        DWMWA_CAPTION_COLOR,
        (&caption as *const u32).cast(),
        std::mem::size_of::<u32>() as u32,
    );
    let _ = DwmSetWindowAttribute(
        hwnd,
        DWMWA_BORDER_COLOR,
        (&border as *const u32).cast(),
        std::mem::size_of::<u32>() as u32,
    );
    let _ = DwmSetWindowAttribute(
        hwnd,
        DWMWA_TEXT_COLOR,
        (&text as *const u32).cast(),
        std::mem::size_of::<u32>() as u32,
    );
    if let Ok(mut map) = dwm_colors_map().lock() {
        map.insert(
            hwnd as usize,
            DwmChromeColors {
                dark_mode,
                caption,
                border,
                text,
            },
        );
    }
    let black = GetStockObject(BLACK_BRUSH);
    if !black.is_null() {
        SetClassLongPtrW(hwnd, GCLP_HBRBACKGROUND, black as isize);
    }
}

unsafe fn reapply_dwm_window_chrome(hwnd: Hwnd) {
    let saved = dwm_colors_map()
        .lock()
        .ok()
        .and_then(|m| m.get(&(hwnd as usize)).copied());
    if let Some(c) = saved {
        apply_dwm_window_chrome(hwnd, c.dark_mode, c.caption, c.border, c.text);
    }
}

unsafe fn get_monitor_rect(hwnd: Hwnd, work_area: bool) -> Option<Rect> {
    let monitor = MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST);
    if monitor.is_null() {
        return None;
    }
    let mut info = MonitorInfo {
        cb_size: std::mem::size_of::<MonitorInfo>() as u32,
        rc_monitor: Rect::default(),
        rc_work: Rect::default(),
        dw_flags: 0,
    };
    if GetMonitorInfoW(monitor, &mut info) == 0 {
        return None;
    }
    let rect = if work_area {
        info.rc_work
    } else {
        info.rc_monitor
    };
    if rect.right - rect.left <= 0 || rect.bottom - rect.top <= 0 {
        return None;
    }
    Some(rect)
}

pub unsafe fn set_borderless_fullscreen(
    hwnd: Hwnd,
    fullscreen: bool,
    x: i32,
    y: i32,
    width: i32,
    height: i32,
) {
    if hwnd.is_null() || IsWindow(hwnd) == 0 {
        return;
    }
    if fullscreen {
        if let Ok(mut map) = fullscreen_states_map().lock() {
            map.entry(hwnd as usize).or_insert_with(|| {
                let mut placement = WindowPlacement::default();
                GetWindowPlacement(hwnd, &mut placement);
                BorderlessFullscreenState {
                    style: GetWindowLongPtrW(hwnd, GWL_STYLE),
                    ex_style: GetWindowLongPtrW(hwnd, GWL_EXSTYLE),
                    placement,
                }
            });
        }
        let rect = get_monitor_rect(hwnd, false).unwrap_or(Rect {
            left: x,
            top: y,
            right: x + width.max(1),
            bottom: y + height.max(1),
        });
        if IsIconic(hwnd) != 0 || IsZoomed(hwnd) != 0 {
            ShowWindow(hwnd, SW_RESTORE);
        }
        SendMessageW(hwnd, WM_SETREDRAW, 0, 0);
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE) & !(WS_CAPTION | WS_THICKFRAME);
        let ex_style = (GetWindowLongPtrW(hwnd, GWL_EXSTYLE)
            & !(WS_EX_DLGMODALFRAME
                | WS_EX_WINDOWEDGE
                | WS_EX_CLIENTEDGE
                | WS_EX_STATICEDGE
                | WS_EX_TOOLWINDOW))
            | WS_EX_APPWINDOW;
        SetWindowLongPtrW(hwnd, GWL_STYLE, style);
        SetWindowLongPtrW(hwnd, GWL_EXSTYLE, ex_style);
        let fs_w = rect.right - rect.left;
        let fs_h = rect.bottom - rect.top;
        SetWindowPos(
            hwnd,
            ptr::null_mut(),
            rect.left,
            rect.top,
            fs_w,
            fs_h,
            SWP_FRAMECHANGED | SWP_NOOWNERZORDER | SWP_NOACTIVATE | SWP_NOREDRAW,
        );
        SetWindowPos(
            hwnd,
            ptr::null_mut(),
            0,
            0,
            fs_w,
            (fs_h - 1).max(1),
            SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_FRAMECHANGED
                | SWP_NOREDRAW,
        );
        SetWindowPos(
            hwnd,
            ptr::null_mut(),
            0,
            0,
            fs_w,
            fs_h,
            SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOOWNERZORDER | SWP_FRAMECHANGED
                | SWP_NOREDRAW,
        );
        SendMessageW(hwnd, WM_SETREDRAW, 1, 0);
        reapply_dwm_window_chrome(hwnd);
        RedrawWindow(
            hwnd,
            ptr::null(),
            ptr::null_mut(),
            RDW_FRAME | RDW_INVALIDATE | RDW_ERASE | RDW_UPDATENOW | RDW_ALLCHILDREN,
        );
        return;
    }

    let saved = fullscreen_states_map()
        .lock()
        .ok()
        .and_then(|mut m| m.remove(&(hwnd as usize)));
    let Some(mut state) = saved else {
        return;
    };
    SetWindowLongPtrW(hwnd, GWL_STYLE, state.style);
    SetWindowLongPtrW(hwnd, GWL_EXSTYLE, state.ex_style);
    SetWindowPos(
        hwnd,
        ptr::null_mut(),
        0,
        0,
        0,
        0,
        SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOOWNERZORDER
            | SWP_NOACTIVATE,
    );
    reapply_dwm_window_chrome(hwnd);
    RedrawWindow(
        hwnd,
        ptr::null(),
        ptr::null_mut(),
        RDW_FRAME | RDW_INVALIDATE | RDW_UPDATENOW,
    );
    state.placement.length = std::mem::size_of::<WindowPlacement>() as u32;
    if state.placement.show_cmd == SW_MAXIMIZE as u32 {
        let mut normal = state.placement;
        normal.show_cmd = SW_SHOWNORMAL as u32;
        SetWindowPlacement(hwnd, &normal);
        ShowWindow(hwnd, SW_MAXIMIZE);
    } else {
        SetWindowPlacement(hwnd, &state.placement);
    }
}

pub unsafe extern "system" fn pip_window_subclass_proc(
    hwnd: Hwnd,
    message: u32,
    w_param: usize,
    l_param: isize,
) -> isize {
    let old_prop = to_wide_null(PROP_PIP_OLD_PROC);
    let old_raw = GetPropW(hwnd, old_prop.as_ptr());
    let old_proc: Option<WndProc> = if old_raw.is_null() {
        None
    } else {
        Some(std::mem::transmute::<Handle, WndProc>(old_raw))
    };

    if message == WM_NCCALCSIZE {
        return 0;
    }
    if message == WM_NCHITTEST {
        let sx = (l_param & 0xFFFF) as i16 as i32;
        let sy = ((l_param >> 16) & 0xFFFF) as i16 as i32;
        let mut rc = Rect::default();
        GetWindowRect(hwnd, &mut rc);
        let border = 8;
        let left = sx >= rc.left && sx < rc.left + border;
        let right = sx < rc.right && sx >= rc.right - border;
        let top = sy >= rc.top && sy < rc.top + border;
        let bottom = sy < rc.bottom && sy >= rc.bottom - border;
        if top && left {
            return HTTOPLEFT;
        }
        if top && right {
            return HTTOPRIGHT;
        }
        if bottom && left {
            return HTBOTTOMLEFT;
        }
        if bottom && right {
            return HTBOTTOMRIGHT;
        }
        if left {
            return HTLEFT;
        }
        if right {
            return HTRIGHT;
        }
        if top {
            return HTTOP;
        }
        if bottom {
            return HTBOTTOM;
        }
        return HTCLIENT;
    }
    if message == WM_SIZING {
        let rc = &mut *(l_param as *mut Rect);
        let ratio_prop = to_wide_null(PROP_PIP_RATIO);
        let p = GetPropW(hwnd, ratio_prop.as_ptr());
        let mut ratio = 16.0f32 / 9.0f32;
        if !p.is_null() {
            let r = (p as usize) as f32 / 10000.0f32;
            if r > 0.05 {
                ratio = r;
            }
        }
        let min_w = 320i32;
        let min_h = ((min_w as f32 / ratio).round() as i32).max(180);
        let cur_w = (rc.right - rc.left).max(1);
        let cur_h = (rc.bottom - rc.top).max(1);
        match w_param {
            WMSZ_LEFT => {
                let w = cur_w.max(min_w);
                let h = ((w as f32 / ratio).round() as i32).max(min_h);
                rc.left = rc.right - w;
                rc.top = rc.bottom - h;
                return 1;
            }
            WMSZ_RIGHT => {
                let w = cur_w.max(min_w);
                let h = ((w as f32 / ratio).round() as i32).max(min_h);
                rc.right = rc.left + w;
                rc.bottom = rc.top + h;
                return 1;
            }
            WMSZ_TOP => {
                let h = cur_h.max(min_h);
                let w = ((h as f32 * ratio).round() as i32).max(min_w);
                rc.top = rc.bottom - h;
                rc.right = rc.left + w;
                return 1;
            }
            WMSZ_BOTTOM => {
                let h = cur_h.max(min_h);
                let w = ((h as f32 * ratio).round() as i32).max(min_w);
                rc.bottom = rc.top + h;
                rc.right = rc.left + w;
                return 1;
            }
            WMSZ_BOTTOMRIGHT | WMSZ_BOTTOMLEFT | WMSZ_TOPRIGHT | WMSZ_TOPLEFT => {
                let (w, h) = if (cur_w as f32 / cur_h as f32) > ratio {
                    let w = cur_w.max(min_w);
                    (w, ((w as f32 / ratio).round() as i32).max(min_h))
                } else {
                    let h = cur_h.max(min_h);
                    (((h as f32 * ratio).round() as i32).max(min_w), h)
                };
                match w_param {
                    WMSZ_BOTTOMRIGHT => {
                        rc.right = rc.left + w;
                        rc.bottom = rc.top + h;
                    }
                    WMSZ_BOTTOMLEFT => {
                        rc.left = rc.right - w;
                        rc.bottom = rc.top + h;
                    }
                    WMSZ_TOPRIGHT => {
                        rc.right = rc.left + w;
                        rc.top = rc.bottom - h;
                    }
                    WMSZ_TOPLEFT => {
                        rc.left = rc.right - w;
                        rc.top = rc.bottom - h;
                    }
                    _ => {}
                }
                return 1;
            }
            _ => {}
        }
    }
    if message == WM_GETMINMAXINFO {
        let mmi = &mut *(l_param as *mut MinMaxInfo);
        mmi.pt_min_track_size.x = 320;
        mmi.pt_min_track_size.y = 180;
        return 0;
    }
    if message == WM_ERASEBKGND {
        let mut rc = Rect::default();
        GetClientRect(hwnd, &mut rc);
        FillRect(
            w_param as Hdc,
            &rc,
            GetStockObject(BLACK_BRUSH) as HBrush,
        );
        return 1;
    }
    if message == WM_WINDOWPOSCHANGED {
        let res = match old_proc {
            Some(proc_fn) => CallWindowProcW(proc_fn, hwnd, message, w_param, l_param),
            None => DefWindowProcW(hwnd, message, w_param, l_param),
        };
        let wp = &*(l_param as *const WindowPos);
        if (wp.flags & SWP_NOSIZE) == 0 && wp.cx > 0 && wp.cy > 0 {
            let mut client = Rect::default();
            GetClientRect(hwnd, &mut client);
            let w = (client.right - client.left).max(1);
            let h = (client.bottom - client.top).max(1);
            let p_prop = to_wide_null(PROP_PIP_PLAYER);
            let p_raw = GetPropW(hwnd, p_prop.as_ptr());
            if !p_raw.is_null() {
                crate::sync_pip_bounds_from_handle(p_raw as isize, w, h);
            }
        }
        return res;
    }
    if message == WM_NCDESTROY {
        RemovePropW(hwnd, to_wide_null(PROP_PIP_RATIO).as_ptr());
        RemovePropW(hwnd, to_wide_null(PROP_PIP_PLAYER).as_ptr());
        RemovePropW(hwnd, old_prop.as_ptr());
        if let Some(proc_fn) = old_proc {
            SetWindowLongPtrW(hwnd, GWLP_WNDPROC, proc_fn as usize as isize);
            return CallWindowProcW(proc_fn, hwnd, message, w_param, l_param);
        }
        return DefWindowProcW(hwnd, message, w_param, l_param);
    }

    match old_proc {
        Some(proc_fn) => CallWindowProcW(proc_fn, hwnd, message, w_param, l_param),
        None => DefWindowProcW(hwnd, message, w_param, l_param),
    }
}

pub unsafe fn set_window_resizable(window: Hwnd, enabled: bool) {
    if window.is_null() || IsWindow(window) == 0 {
        return;
    }
    let mut style = GetWindowLongPtrW(window, GWL_STYLE);
    let old_prop = to_wide_null(PROP_PIP_OLD_PROC);
    if enabled {
        style |= WS_THICKFRAME | WS_CLIPCHILDREN;
        style &= !(WS_CAPTION | WS_SYSMENU | WS_MAXIMIZEBOX | WS_MINIMIZEBOX);
        if GetPropW(window, old_prop.as_ptr()).is_null() {
            let old = SetWindowLongPtrW(
                window,
                GWLP_WNDPROC,
                pip_window_subclass_proc as *const () as usize as isize,
            );
            if old != 0 {
                SetPropW(window, old_prop.as_ptr(), old as Handle);
            }
        }
        let margins = Margins {
            cx_left_width: 1,
            cx_right_width: 1,
            cy_top_height: 1,
            cy_bottom_height: 1,
        };
        DwmExtendFrameIntoClientArea(window, &margins);
        let corner = DWMWCP_ROUND;
        let _ = DwmSetWindowAttribute(
            window,
            DWMWA_WINDOW_CORNER_PREFERENCE,
            (&corner as *const u32).cast(),
            4,
        );
        let border = rgb_to_colorref(0x414141);
        let _ = DwmSetWindowAttribute(window, DWMWA_BORDER_COLOR, (&border as *const u32).cast(), 4);
        let caption = rgb_to_colorref(0x000000);
        let _ =
            DwmSetWindowAttribute(window, DWMWA_CAPTION_COLOR, (&caption as *const u32).cast(), 4);
    } else {
        style &= !(WS_THICKFRAME | WS_MAXIMIZEBOX | WS_MINIMIZEBOX);
        let old = GetPropW(window, old_prop.as_ptr());
        if !old.is_null() {
            SetWindowLongPtrW(window, GWLP_WNDPROC, old as isize);
            RemovePropW(window, old_prop.as_ptr());
        }
        RemovePropW(window, to_wide_null(PROP_PIP_PLAYER).as_ptr());
        RemovePropW(window, to_wide_null(PROP_PIP_RATIO).as_ptr());
    }
    SetWindowLongPtrW(window, GWL_STYLE, style);
    SetWindowPos(
        window,
        ptr::null_mut(),
        0,
        0,
        0,
        0,
        SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED,
    );
}

pub unsafe fn set_window_aspect_ratio(window: Hwnd, ratio: f32) {
    if window.is_null() || IsWindow(window) == 0 || ratio <= 0.05 {
        return;
    }
    let ratio_int = (ratio * 10000.0).round() as usize;
    SetPropW(window, to_wide_null(PROP_PIP_RATIO).as_ptr(), ratio_int as Handle);
}

pub unsafe fn mark_pip_player_prop(host: Hwnd, handle_val: isize) {
    if host.is_null() || IsWindow(host) == 0 {
        return;
    }
    let root = GetAncestor(host, GA_ROOT);
    if !root.is_null()
        && IsWindow(root) != 0
        && !GetPropW(root, to_wide_null(PROP_PIP_OLD_PROC).as_ptr()).is_null()
    {
        SetPropW(
            root,
            to_wide_null(PROP_PIP_PLAYER).as_ptr(),
            handle_val as Handle,
        );
    }
}

pub unsafe fn has_pip_subclass(root: Hwnd) -> bool {
    !root.is_null()
        && IsWindow(root) != 0
        && !GetPropW(root, to_wide_null(PROP_PIP_OLD_PROC).as_ptr()).is_null()
}

struct SleepInhibitState {
    stop: Arc<(Mutex<bool>, Condvar)>,
    thread: Option<JoinHandle<()>>,
}

static SLEEP_INHIBIT: OnceLock<Mutex<Option<SleepInhibitState>>> = OnceLock::new();

pub fn set_display_sleep_inhibited(inhibited: bool) -> bool {
    let lock = SLEEP_INHIBIT.get_or_init(|| Mutex::new(None));
    let mut guard = match lock.lock() {
        Ok(g) => g,
        Err(_) => return false,
    };

    if inhibited {
        if guard.is_some() {
            return true;
        }
        let stop = Arc::new((Mutex::new(false), Condvar::new()));
        let stop_clone = Arc::clone(&stop);
        let thread = thread::Builder::new()
            .name("nuvio-sleep-inhibit".to_string())
            .spawn(move || {
                unsafe {
                    SetThreadExecutionState(
                        ES_CONTINUOUS | ES_DISPLAY_REQUIRED | ES_SYSTEM_REQUIRED,
                    );
                }
                let (m, cv) = &*stop_clone;
                if let Ok(mut stopped) = m.lock() {
                    while !*stopped {
                        stopped = match cv.wait(stopped) {
                            Ok(s) => s,
                            Err(_) => break,
                        };
                    }
                }
                unsafe {
                    SetThreadExecutionState(ES_CONTINUOUS);
                }
            });
        match thread {
            Ok(handle) => {
                *guard = Some(SleepInhibitState {
                    stop,
                    thread: Some(handle),
                });
                true
            }
            Err(_) => false,
        }
    } else if let Some(mut state) = guard.take() {
        let (m, cv) = &*state.stop;
        if let Ok(mut stopped) = m.lock() {
            *stopped = true;
            cv.notify_all();
        }
        drop(guard);
        if let Some(t) = state.thread.take() {
            let _ = t.join();
        }
        true
    } else {
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dwm_timing_info_layout_matches_windows_abi_and_queries_safely() {
        assert_eq!(std::mem::size_of::<DwmTimingInfo>(), 292);
        if let Some(hz) = unsafe { query_dwm_refresh_rate_hz() } {
            assert!((24.0..=480.0).contains(&hz), "unexpected refresh rate {hz}");
        }
    }
}
