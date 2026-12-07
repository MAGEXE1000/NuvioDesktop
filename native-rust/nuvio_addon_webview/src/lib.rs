#![allow(non_snake_case, non_camel_case_types)]

use std::collections::HashMap;
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::path::PathBuf;
use std::ptr;
use std::sync::atomic::{fence, AtomicBool, AtomicIsize, AtomicU32, Ordering};
use std::sync::{mpsc, Arc, Mutex, Once, OnceLock};
use std::thread;

pub type OnUrlCapturedCallback =
    unsafe extern "C" fn(url_utf8: *const c_char, user_data: usize);
pub type OnStateChangedCallback = unsafe extern "C" fn(
    is_loading: i32,
    can_go_back: i32,
    url_utf8: *const c_char,
    user_data: usize,
);
pub type OnClosedCallback = unsafe extern "C" fn(user_data: usize);

type Hwnd = *mut c_void;
type HInstance = *mut c_void;
type HModule = *mut c_void;
type HBrush = *mut c_void;
type HIcon = *mut c_void;
type HCursor = *mut c_void;
type HMonitor = *mut c_void;
type HResult = i32;

const S_OK: HResult = 0;
const E_NOINTERFACE: HResult = 0x8000_4002u32 as i32;
const E_POINTER: HResult = 0x8000_4003u32 as i32;

const DEFAULT_WIDTH: c_int = 1080;
const DEFAULT_HEIGHT: c_int = 760;

const WS_OVERLAPPEDWINDOW: u32 = 0x00CF_0000;
const WS_CHILD: u32 = 0x4000_0000;
const WS_VISIBLE: u32 = 0x1000_0000;
const WS_CLIPSIBLINGS: u32 = 0x0400_0000;
const WS_CLIPCHILDREN: u32 = 0x0200_0000;
const SW_SHOWNORMAL: c_int = 1;
const GWL_STYLE: c_int = -16;
const GWLP_USERDATA: c_int = -21;

const SWP_NOSIZE: u32 = 0x0001;
const SWP_NOMOVE: u32 = 0x0002;
const SWP_NOZORDER: u32 = 0x0004;
const SWP_NOACTIVATE: u32 = 0x0010;
const SWP_HIDEWINDOW: u32 = 0x0080;
const SWP_NOCOPYBITS: u32 = 0x0100;

const WM_SIZE: u32 = 0x0005;
const WM_CLOSE: u32 = 0x0010;
const WM_DESTROY: u32 = 0x0002;
const WM_NCDESTROY: u32 = 0x0082;
const WM_TIMER: u32 = 0x0113;
const WM_APP: u32 = 0x8000;
const WM_NUVIO_CLOSE_REQUEST: u32 = WM_APP + 0x5701;
const WM_NUVIO_SYNC_BOUNDS: u32 = WM_APP + 0x5702;
const WM_NUVIO_GO_BACK: u32 = WM_APP + 0x5703;
const WM_NUVIO_RELOAD: u32 = WM_APP + 0x5704;
const NUVIO_RESIZE_TIMER_ID: usize = 0x5710;

const MONITOR_DEFAULTTONEAREST: u32 = 2;
const COINIT_APARTMENTTHREADED: u32 = 0x2;
const DWMWA_USE_IMMERSIVE_DARK_MODE: u32 = 20;
const IDI_APPLICATION: *const u16 = 32512 as *const u16;
const IDC_ARROW: *const u16 = 32512 as *const u16;

const GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS: u32 = 0x0000_0004;
const GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT: u32 = 0x0000_0002;

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Rect {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
}

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Point {
    x: i32,
    y: i32,
}

#[repr(C)]
#[derive(Clone, Copy, Default)]
struct Msg {
    hwnd: Hwnd,
    message: u32,
    wParam: usize,
    lParam: isize,
    time: u32,
    pt: Point,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct WndClassW {
    style: u32,
    lpfnWndProc: Option<unsafe extern "system" fn(Hwnd, u32, usize, isize) -> isize>,
    cbClsExtra: c_int,
    cbWndExtra: c_int,
    hInstance: HInstance,
    hIcon: HIcon,
    hCursor: HCursor,
    hbrBackground: HBrush,
    lpszMenuName: *const u16,
    lpszClassName: *const u16,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct MonitorInfo {
    cbSize: u32,
    rcMonitor: Rect,
    rcWork: Rect,
    dwFlags: u32,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct CoreWebView2Color {
    a: u8,
    r: u8,
    g: u8,
    b: u8,
}

#[repr(C)]
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
struct Guid {
    data1: u32,
    data2: u16,
    data3: u16,
    data4: [u8; 8],
}

impl Guid {
    const fn from_u128(v: u128) -> Self {
        Self {
            data1: (v >> 96) as u32,
            data2: ((v >> 80) & 0xffff) as u16,
            data3: ((v >> 64) & 0xffff) as u16,
            data4: (v as u64).to_be_bytes(),
        }
    }
}

const IID_IUNKNOWN: Guid = Guid::from_u128(0x00000000_0000_0000_c000_000000000046);
const IID_CONTROLLER2: Guid = Guid::from_u128(0xc979903e_d4ca_4228_92eb_47ee3fa96eab);
const IID_ENV_COMPLETED: Guid = Guid::from_u128(0x4e8a3389_c9d8_4bd2_b6b5_124fee6cc14d);
const IID_CTRL_COMPLETED: Guid = Guid::from_u128(0x6c4819f3_c9b7_4260_8127_c9f5bde7f68c);
const IID_NAV_STARTING: Guid = Guid::from_u128(0x9adbe429_f36d_432b_9ddc_f8881fbd76e3);
const IID_NAV_COMPLETED: Guid = Guid::from_u128(0xd33a35bf_1c49_4f98_93ab_006e0533fe1c);
const IID_NEW_WINDOW: Guid = Guid::from_u128(0xd4c185fe_c81c_4989_97af_2d3fa7ab5651);
const IID_WEB_MESSAGE: Guid = Guid::from_u128(0x57213f19_00e6_49fa_8e07_898ea01ecbd2);
const IID_ADD_SCRIPT_COMPLETED: Guid = Guid::from_u128(0xb99369f3_9b11_47b5_bc6f_8e7895fcea17);

#[link(name = "kernel32")]
extern "system" {
    fn GetModuleHandleW(lpModuleName: *const u16) -> HModule;
    fn GetModuleHandleExW(dwFlags: u32, lpModuleName: *const u16, phModule: *mut HModule) -> i32;
    fn GetModuleFileNameW(hModule: HModule, lpFilename: *mut u16, nSize: u32) -> u32;
    fn LoadLibraryW(lpLibFileName: *const u16) -> HModule;
    fn GetProcAddress(hModule: HModule, lpProcName: *const u8) -> *const c_void;
}

#[link(name = "user32")]
extern "system" {
    fn RegisterClassW(lpWndClass: *const WndClassW) -> u16;
    fn CreateWindowExW(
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
    fn ShowWindow(hWnd: Hwnd, nCmdShow: c_int) -> i32;
    fn DestroyWindow(hWnd: Hwnd) -> i32;
    fn IsWindow(hWnd: Hwnd) -> i32;
    fn GetClientRect(hWnd: Hwnd, lpRect: *mut Rect) -> i32;
    fn SetWindowPos(
        hWnd: Hwnd,
        hWndInsertAfter: Hwnd,
        X: c_int,
        Y: c_int,
        cx: c_int,
        cy: c_int,
        uFlags: u32,
    ) -> i32;
    fn SetTimer(hWnd: Hwnd, nIDEvent: usize, uElapse: u32, lpTimerFunc: *const c_void) -> usize;
    fn KillTimer(hWnd: Hwnd, uIDEvent: usize) -> i32;
    fn DefWindowProcW(hWnd: Hwnd, msg: u32, wParam: usize, lParam: isize) -> isize;
    fn GetMessageW(lpMsg: *mut Msg, hWnd: Hwnd, wMsgFilterMin: u32, wMsgFilterMax: u32) -> i32;
    fn TranslateMessage(lpMsg: *const Msg) -> i32;
    fn DispatchMessageW(lpMsg: *const Msg) -> isize;
    fn PostMessageW(hWnd: Hwnd, msg: u32, wParam: usize, lParam: isize) -> i32;
    fn PostQuitMessage(nExitCode: c_int);
    fn LoadIconW(hInstance: HInstance, lpIconName: *const u16) -> HIcon;
    fn LoadCursorW(hInstance: HInstance, lpCursorName: *const u16) -> HCursor;
    fn GetWindowLongPtrW(hWnd: Hwnd, nIndex: c_int) -> isize;
    fn SetWindowLongPtrW(hWnd: Hwnd, nIndex: c_int, dwNewLong: isize) -> isize;
    fn MonitorFromWindow(hwnd: Hwnd, dwFlags: u32) -> HMonitor;
    fn GetMonitorInfoW(hMonitor: HMonitor, lpmi: *mut MonitorInfo) -> i32;
}

#[link(name = "gdi32")]
extern "system" {
    fn CreateSolidBrush(color: u32) -> HBrush;
}

#[link(name = "ole32")]
extern "system" {
    fn CoInitializeEx(pvReserved: *mut c_void, dwCoInit: u32) -> HResult;
    fn CoUninitialize();
    fn CoTaskMemFree(pv: *mut c_void);
}

type FnCreateCoreWebView2EnvironmentWithOptions = unsafe extern "system" fn(
    browserExecutableFolder: *const u16,
    userDataFolder: *const u16,
    environmentOptions: *mut c_void,
    environmentCreatedHandler: *mut c_void,
) -> HResult;

type FnGetAvailableCoreWebView2BrowserVersionString = unsafe extern "system" fn(
    browserExecutableFolder: *const u16,
    versionInfo: *mut *mut u16,
) -> HResult;

type FnDwmSetWindowAttribute =
    unsafe extern "system" fn(hwnd: Hwnd, dwAttribute: u32, pvAttribute: *const c_void, cbAttribute: u32) -> HResult;

struct WebView2LoaderApi {
    create_env_with_options: FnCreateCoreWebView2EnvironmentWithOptions,
    get_browser_version: FnGetAvailableCoreWebView2BrowserVersionString,
}

static LOADER_API: OnceLock<Option<WebView2LoaderApi>> = OnceLock::new();
static NEXT_SESSION_HANDLE: AtomicIsize = AtomicIsize::new(1);
static REGISTER_CLASS_ONCE: Once = Once::new();
static SESSIONS: OnceLock<Mutex<HashMap<isize, Arc<SessionRecord>>>> = OnceLock::new();

const CAPTURE_HOOK_JS: &str = r#"(function () {
  if (window.__nuvioCaptureInstalled) return;
  window.__nuvioCaptureInstalled = true;

  function normalizeCandidate(raw) {
    if (!raw || typeof raw !== 'string') return null;
    var s = raw.trim();
    if (!s) return null;
    var lower = s.toLowerCase();
    if (lower.startsWith('stremio://')) return s;
    if (lower.startsWith('nuvio://') && !lower.startsWith('nuvio://auth')) return s;
    try {
      var u = new URL(s, window.location.href);
      var host = (u.hostname || '').toLowerCase();
      if (host === 'web.stremio.com' || host === 'app.strem.io' || host === 'staging.strem.io') {
        var addonParam = u.searchParams.get('addon');
        if (!addonParam && u.hash) {
          var qIdx = u.hash.indexOf('?');
          if (qIdx >= 0) {
            addonParam = new URLSearchParams(u.hash.slice(qIdx + 1)).get('addon');
          }
        }
        if (addonParam) return addonParam;
      }
      if ((u.protocol === 'http:' || u.protocol === 'https:') &&
          u.pathname.toLowerCase().endsWith('/manifest.json')) {
        return u.href;
      }
    } catch (_) {}
    return null;
  }

  function postCaptured(url) {
    try {
      if (window.chrome && window.chrome.webview) {
        window.chrome.webview.postMessage('nuvio-install:' + url);
      }
    } catch (_) {}
  }

  document.addEventListener('click', function (e) {
    var target = e.target;
    while (target && target.tagName !== 'A') {
      target = target.parentElement;
    }
    if (target && target.getAttribute) {
      var href = target.getAttribute('href') || target.href;
      var hit = normalizeCandidate(href);
      if (hit) {
        e.preventDefault();
        e.stopPropagation();
        postCaptured(hit);
      }
    }
  }, true);

  var origOpen = window.open;
  window.open = function (url) {
    var hit = normalizeCandidate(url);
    if (hit) {
      postCaptured(hit);
      return null;
    }
    return origOpen ? origOpen.apply(window, arguments) : null;
  };

  if (navigator.clipboard && navigator.clipboard.writeText) {
    var origWriteText = navigator.clipboard.writeText.bind(navigator.clipboard);
    navigator.clipboard.writeText = function (text) {
      var hit = normalizeCandidate(text);
      if (hit) {
        postCaptured(hit);
      }
      return origWriteText(text);
    };
  }
})();"#;

fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

unsafe fn from_pwstr_and_free(pwstr: *mut u16) -> String {
    if pwstr.is_null() {
        return String::new();
    }
    let mut len = 0usize;
    while *pwstr.add(len) != 0 {
        len += 1;
    }
    let slice = std::slice::from_raw_parts(pwstr, len);
    let out = String::from_utf16_lossy(slice);
    CoTaskMemFree(pwstr as *mut c_void);
    out
}

unsafe fn current_dll_dir() -> Option<PathBuf> {
    let mut hmod: HModule = ptr::null_mut();
    let ok = GetModuleHandleExW(
        GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
        current_dll_dir as *const u16,
        &mut hmod,
    );
    if ok == 0 || hmod.is_null() {
        return None;
    }
    let mut buf = vec![0u16; 2048];
    let len = GetModuleFileNameW(hmod, buf.as_mut_ptr(), buf.len() as u32) as usize;
    if len == 0 || len >= buf.len() {
        return None;
    }
    let path_str = String::from_utf16_lossy(&buf[..len]);
    PathBuf::from(path_str).parent().map(|p| p.to_path_buf())
}

fn load_webview2_loader() -> Option<&'static WebView2LoaderApi> {
    LOADER_API
        .get_or_init(|| unsafe {
            let mut hmod: HModule = ptr::null_mut();
            if let Some(dir) = current_dll_dir() {
                let candidate = dir.join("WebView2Loader.dll");
                if candidate.is_file() {
                    if let Some(s) = candidate.to_str() {
                        let wide = to_wide_null(s);
                        hmod = LoadLibraryW(wide.as_ptr());
                    }
                }
            }
            if hmod.is_null() {
                let fallback = to_wide_null("WebView2Loader.dll");
                hmod = LoadLibraryW(fallback.as_ptr());
            }
            if hmod.is_null() {
                return None;
            }
            let p_create = GetProcAddress(
                hmod,
                b"CreateCoreWebView2EnvironmentWithOptions\0".as_ptr(),
            );
            let p_version = GetProcAddress(
                hmod,
                b"GetAvailableCoreWebView2BrowserVersionString\0".as_ptr(),
            );
            if p_create.is_null() || p_version.is_null() {
                return None;
            }
            Some(WebView2LoaderApi {
                create_env_with_options: std::mem::transmute(p_create),
                get_browser_version: std::mem::transmute(p_version),
            })
        })
        .as_ref()
}

unsafe fn set_immersive_dark_mode(hwnd: Hwnd) {
    let lib_name = to_wide_null("dwmapi.dll");
    let hmod = LoadLibraryW(lib_name.as_ptr());
    if hmod.is_null() {
        return;
    }
    let proc_ptr = GetProcAddress(hmod, b"DwmSetWindowAttribute\0".as_ptr());
    if proc_ptr.is_null() {
        return;
    }
    let dwm_set: FnDwmSetWindowAttribute = std::mem::transmute(proc_ptr);
    let dark: i32 = 1;
    let _ = dwm_set(
        hwnd,
        DWMWA_USE_IMMERSIVE_DARK_MODE,
        &dark as *const i32 as *const c_void,
        std::mem::size_of::<i32>() as u32,
    );
}

unsafe fn com_vtable(obj: *mut c_void) -> *const *const c_void {
    *(obj as *const *const *const c_void)
}

unsafe fn com_query_interface(
    obj: *mut c_void,
    iid: &Guid,
    out: *mut *mut c_void,
) -> HResult {
    let f: unsafe extern "system" fn(*mut c_void, *const Guid, *mut *mut c_void) -> HResult =
        std::mem::transmute(*com_vtable(obj).add(0));
    f(obj, iid as *const Guid, out)
}

unsafe fn com_add_ref(obj: *mut c_void) -> u32 {
    let f: unsafe extern "system" fn(*mut c_void) -> u32 =
        std::mem::transmute(*com_vtable(obj).add(1));
    f(obj)
}

unsafe fn com_release(obj: *mut c_void) -> u32 {
    if obj.is_null() {
        return 0;
    }
    let f: unsafe extern "system" fn(*mut c_void) -> u32 =
        std::mem::transmute(*com_vtable(obj).add(2));
    f(obj)
}

#[repr(C)]
struct ComCallbackVtbl {
    query_interface:
        unsafe extern "system" fn(*mut c_void, *const Guid, *mut *mut c_void) -> HResult,
    add_ref: unsafe extern "system" fn(*mut c_void) -> u32,
    release: unsafe extern "system" fn(*mut c_void) -> u32,
    invoke: unsafe extern "system" fn(*mut c_void, usize, usize) -> HResult,
}

#[repr(C)]
struct ComCallback<T> {
    vtbl: *const ComCallbackVtbl,
    iid: Guid,
    ref_count: AtomicU32,
    payload: T,
}

impl<T> ComCallback<T> {
    fn new_raw(
        iid: Guid,
        payload: T,
        invoke: unsafe extern "system" fn(*mut c_void, usize, usize) -> HResult,
    ) -> *mut c_void {
        let vtbl = Box::leak(Box::new(ComCallbackVtbl {
            query_interface: Self::qi,
            add_ref: Self::add_ref,
            release: Self::release,
            invoke,
        }));
        let boxed = Box::new(Self {
            vtbl,
            iid,
            ref_count: AtomicU32::new(1),
            payload,
        });
        Box::into_raw(boxed) as *mut c_void
    }

    unsafe extern "system" fn qi(
        this: *mut c_void,
        riid: *const Guid,
        ppv: *mut *mut c_void,
    ) -> HResult {
        if ppv.is_null() || riid.is_null() {
            return E_POINTER;
        }
        let me = &*(this as *const Self);
        let req = *riid;
        if req == IID_IUNKNOWN || req == me.iid {
            *ppv = this;
            Self::add_ref(this);
            S_OK
        } else {
            *ppv = ptr::null_mut();
            E_NOINTERFACE
        }
    }

    unsafe extern "system" fn add_ref(this: *mut c_void) -> u32 {
        let me = &*(this as *const Self);
        me.ref_count.fetch_add(1, Ordering::Relaxed) + 1
    }

    unsafe extern "system" fn release(this: *mut c_void) -> u32 {
        let me = &*(this as *const Self);
        let prev = me.ref_count.fetch_sub(1, Ordering::Release);
        if prev == 1 {
            fence(Ordering::Acquire);
            drop(Box::from_raw(this as *mut Self));
        }
        prev.saturating_sub(1)
    }
}

struct WebViewRef(*mut c_void);

impl WebViewRef {
    unsafe fn clone_ref(webview: *mut c_void) -> Self {
        if !webview.is_null() {
            com_add_ref(webview);
        }
        Self(webview)
    }
}

impl Drop for WebViewRef {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe { com_release(self.0) };
            self.0 = ptr::null_mut();
        }
    }
}

struct CaptureContext {
    hwnd: Hwnd,
    captured_once: Arc<AtomicBool>,
    on_url_captured: Option<OnUrlCapturedCallback>,
    on_state_changed: Option<OnStateChangedCallback>,
    webview_ref: Option<WebViewRef>,
    user_data: usize,
}

enum HostMode {
    Popup {
        owner_hwnd: usize,
        title: String,
    },
    Child {
        parent_hwnd: usize,
    },
}

struct SessionRecord {
    hwnd: AtomicIsize,
    closing: AtomicBool,
}

struct WindowHostState {
    parent_hwnd: Hwnd,
    controller: *mut c_void,
    webview: *mut c_void,
    is_child: bool,
}

fn sessions_map() -> &'static Mutex<HashMap<isize, Arc<SessionRecord>>> {
    SESSIONS.get_or_init(|| Mutex::new(HashMap::new()))
}

unsafe fn ptr_to_string(ptr: *const c_char) -> Option<String> {
    if ptr.is_null() {
        return None;
    }
    CStr::from_ptr(ptr)
        .to_str()
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            let h1 = (bytes[i + 1] as char).to_digit(16);
            let h2 = (bytes[i + 2] as char).to_digit(16);
            if let (Some(hi), Some(lo)) = (h1, h2) {
                out.push(((hi << 4) | lo) as u8);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn extract_addon_query_param(raw: &str) -> Option<String> {
    let query_start = raw.find('?')?;
    let query = &raw[query_start + 1..];
    for pair in query.split('&') {
        if let Some((k, v)) = pair.split_once('=') {
            if k.eq_ignore_ascii_case("addon") {
                let decoded = percent_decode(v.trim());
                if !decoded.is_empty() {
                    return Some(decoded);
                }
            }
        }
    }
    None
}

/// Classifies a navigated/intercepted URL from an addon configuration page and returns an
/// installable addon URL when the navigation/click/copy represents an install or manifest link.
pub fn extract_installable_url_from_navigation(raw: &str) -> Option<String> {
    let trimmed = raw.trim().trim_matches('"').trim_matches('\'').trim();
    if trimmed.is_empty() {
        return None;
    }
    let lower = trimmed.to_ascii_lowercase();

    if let Some(rest) = lower.strip_prefix("stremio://") {
        let rest_clean = rest.trim_matches('/');
        if !rest_clean.is_empty() && rest_clean != "addons" {
            return Some(trimmed.to_string());
        }
        return None;
    }

    if lower.starts_with("nuvio://") {
        if lower.starts_with("nuvio://auth") {
            return None;
        }
        if lower.len() > "nuvio://".len() {
            return Some(trimmed.to_string());
        }
        return None;
    }

    if let Some(after_scheme) = lower
        .strip_prefix("https://")
        .or_else(|| lower.strip_prefix("http://"))
    {
        let host_end = after_scheme
            .find(|c| c == '/' || c == '?' || c == '#')
            .unwrap_or(after_scheme.len());
        let host = after_scheme[..host_end]
            .split(':')
            .next()
            .unwrap_or_default();

        if matches!(
            host,
            "web.stremio.com" | "app.strem.io" | "staging.strem.io"
        ) {
            if let Some(addon_param) = extract_addon_query_param(trimmed) {
                let param_lower = addon_param.to_ascii_lowercase();
                if param_lower.starts_with("http://")
                    || param_lower.starts_with("https://")
                    || param_lower.starts_with("stremio://")
                {
                    return Some(addon_param);
                }
            }
            return None;
        }

        let path_part = &after_scheme[host_end..];
        let path_only = path_part
            .split(|c| c == '?' || c == '#')
            .next()
            .unwrap_or_default()
            .trim_end_matches('/');
        if path_only.ends_with("/manifest.json") || path_only == "/manifest.json" {
            return Some(trimmed.to_string());
        }
    }

    None
}

fn ensure_window_class() {
    REGISTER_CLASS_ONCE.call_once(|| unsafe {
        let hinstance = GetModuleHandleW(ptr::null());
        let bg_brush = CreateSolidBrush(0x000D_0D0D);
        let class_name = to_wide_null("NuvioAddonWebViewHost");
        let wc = WndClassW {
            style: 0,
            lpfnWndProc: Some(host_wnd_proc),
            cbClsExtra: 0,
            cbWndExtra: 0,
            hInstance: hinstance,
            hIcon: LoadIconW(ptr::null_mut(), IDI_APPLICATION),
            hCursor: LoadCursorW(ptr::null_mut(), IDC_ARROW),
            hbrBackground: bg_brush,
            lpszMenuName: ptr::null(),
            lpszClassName: class_name.as_ptr(),
        };
        let _ = RegisterClassW(&wc);
    });
}

fn centered_rect_for_owner(owner: Hwnd) -> (c_int, c_int, c_int, c_int) {
    let mut mi = MonitorInfo {
        cbSize: std::mem::size_of::<MonitorInfo>() as u32,
        rcMonitor: Rect::default(),
        rcWork: Rect::default(),
        dwFlags: 0,
    };
    let work = unsafe {
        let monitor = MonitorFromWindow(owner, MONITOR_DEFAULTTONEAREST);
        if GetMonitorInfoW(monitor, &mut mi) != 0 {
            mi.rcWork
        } else {
            Rect {
                left: 0,
                top: 0,
                right: 1280,
                bottom: 800,
            }
        }
    };
    let work_w = (work.right - work.left).max(480);
    let work_h = (work.bottom - work.top).max(360);
    let width = DEFAULT_WIDTH.min((work_w - 40).max(480));
    let height = DEFAULT_HEIGHT.min((work_h - 40).max(360));
    let x = work.left + (work_w - width) / 2;
    let y = work.top + (work_h - height) / 2;
    (x, y, width, height)
}

unsafe fn sync_host_and_controller_bounds(hwnd: Hwnd, state_ptr: *mut WindowHostState) {
    if state_ptr.is_null() {
        return;
    }
    let state = &*state_ptr;
    if state.is_child {
        let parent = state.parent_hwnd;
        if parent.is_null() || IsWindow(parent) == 0 {
            let _ = PostMessageW(hwnd, WM_NUVIO_CLOSE_REQUEST, 0, 0);
            return;
        }
        let mut prect = Rect::default();
        if GetClientRect(parent, &mut prect) != 0 {
            let w = (prect.right - prect.left).max(1);
            let h = (prect.bottom - prect.top).max(1);
            let _ = SetWindowPos(
                hwnd,
                ptr::null_mut(),
                0,
                0,
                w,
                h,
                SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOCOPYBITS,
            );
            if !state.controller.is_null() {
                let bounds = Rect {
                    left: 0,
                    top: 0,
                    right: w,
                    bottom: h,
                };
                let set_bounds: unsafe extern "system" fn(*mut c_void, Rect) -> HResult =
                    std::mem::transmute(*com_vtable(state.controller).add(6));
                let _ = set_bounds(state.controller, bounds);
            }
        }
    } else if !state.controller.is_null() {
        let mut rect = Rect::default();
        if GetClientRect(hwnd, &mut rect) != 0 {
            let set_bounds: unsafe extern "system" fn(*mut c_void, Rect) -> HResult =
                std::mem::transmute(*com_vtable(state.controller).add(6));
            let _ = set_bounds(state.controller, rect);
        }
    }
}

unsafe extern "system" fn host_wnd_proc(
    hwnd: Hwnd,
    msg: u32,
    wparam: usize,
    lparam: isize,
) -> isize {
    match msg {
        WM_SIZE => {
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            if !state_ptr.is_null() {
                let ctrl = (*state_ptr).controller;
                if !ctrl.is_null() {
                    let mut rect = Rect::default();
                    if GetClientRect(hwnd, &mut rect) != 0 {
                        let set_bounds: unsafe extern "system" fn(*mut c_void, Rect) -> HResult =
                            std::mem::transmute(*com_vtable(ctrl).add(6));
                        let _ = set_bounds(ctrl, rect);
                    }
                }
            }
            0
        }
        WM_NUVIO_SYNC_BOUNDS => {
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            sync_host_and_controller_bounds(hwnd, state_ptr);
            0
        }
        WM_TIMER => {
            if wparam == NUVIO_RESIZE_TIMER_ID {
                let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
                sync_host_and_controller_bounds(hwnd, state_ptr);
            }
            0
        }
        WM_NUVIO_GO_BACK => {
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            if !state_ptr.is_null() {
                let wv = (*state_ptr).webview;
                if !wv.is_null() {
                    let can_go_back_fn: unsafe extern "system" fn(*mut c_void, *mut i32) -> HResult =
                        std::mem::transmute(*com_vtable(wv).add(38));
                    let mut can_back = 0i32;
                    if can_go_back_fn(wv, &mut can_back) >= 0 && can_back != 0 {
                        let go_back_fn: unsafe extern "system" fn(*mut c_void) -> HResult =
                            std::mem::transmute(*com_vtable(wv).add(40));
                        let _ = go_back_fn(wv);
                    }
                }
            }
            0
        }
        WM_NUVIO_RELOAD => {
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            if !state_ptr.is_null() {
                let wv = (*state_ptr).webview;
                if !wv.is_null() {
                    let reload_fn: unsafe extern "system" fn(*mut c_void) -> HResult =
                        std::mem::transmute(*com_vtable(wv).add(31));
                    let _ = reload_fn(wv);
                }
            }
            0
        }
        WM_NUVIO_CLOSE_REQUEST | WM_CLOSE => {
            let _ = KillTimer(hwnd, NUVIO_RESIZE_TIMER_ID);
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            if !state_ptr.is_null() && (*state_ptr).is_child {
                let _ = SetWindowPos(
                    hwnd,
                    ptr::null_mut(),
                    0,
                    0,
                    0,
                    0,
                    SWP_HIDEWINDOW | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE,
                );
            }
            let _ = DestroyWindow(hwnd);
            0
        }
        WM_DESTROY => {
            let _ = KillTimer(hwnd, NUVIO_RESIZE_TIMER_ID);
            PostQuitMessage(0);
            0
        }
        WM_NCDESTROY => {
            let state_ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *mut WindowHostState;
            if !state_ptr.is_null() {
                SetWindowLongPtrW(hwnd, GWLP_USERDATA, 0);
            }
            DefWindowProcW(hwnd, msg, wparam, lparam)
        }
        _ => DefWindowProcW(hwnd, msg, wparam, lparam),
    }
}

fn emit_captured_and_close(ctx: &CaptureContext, captured: &str) {
    if ctx.captured_once.swap(true, Ordering::SeqCst) {
        return;
    }
    if let (Some(cb), Ok(c_url)) = (ctx.on_url_captured, CString::new(captured)) {
        unsafe {
            cb(c_url.as_ptr(), ctx.user_data);
        }
    }
    unsafe {
        let _ = PostMessageW(ctx.hwnd, WM_NUVIO_CLOSE_REQUEST, 0, 0);
    }
}

unsafe fn emit_state_change(ctx: &CaptureContext, is_loading: bool, fallback_url: &str) {
    let Some(cb) = ctx.on_state_changed else {
        return;
    };
    let mut can_back = 0i32;
    let mut current_url = fallback_url.to_string();
    if let Some(wv_ref) = &ctx.webview_ref {
        let wv = wv_ref.0;
        if !wv.is_null() {
            let can_go_back_fn: unsafe extern "system" fn(*mut c_void, *mut i32) -> HResult =
                std::mem::transmute(*com_vtable(wv).add(38));
            let _ = can_go_back_fn(wv, &mut can_back);

            if current_url.is_empty() {
                let get_source: unsafe extern "system" fn(*mut c_void, *mut *mut u16) -> HResult =
                    std::mem::transmute(*com_vtable(wv).add(4));
                let mut src_pw: *mut u16 = ptr::null_mut();
                if get_source(wv, &mut src_pw) >= 0 && !src_pw.is_null() {
                    current_url = from_pwstr_and_free(src_pw);
                }
            }
        }
    }
    if let Ok(c_url) = CString::new(current_url) {
        cb(
            if is_loading { 1 } else { 0 },
            if can_back != 0 { 1 } else { 0 },
            c_url.as_ptr(),
            ctx.user_data,
        );
    }
}

unsafe extern "system" fn env_completed_invoke(
    this: *mut c_void,
    hr: usize,
    env: usize,
) -> HResult {
    let cb = &*(this as *const ComCallback<mpsc::Sender<std::result::Result<usize, HResult>>>);
    let hr_i32 = hr as i32;
    let env_ptr = env as *mut c_void;
    if hr_i32 >= 0 && !env_ptr.is_null() {
        com_add_ref(env_ptr);
        let _ = cb.payload.send(Ok(env));
    } else {
        let _ = cb.payload.send(Err(if hr_i32 < 0 { hr_i32 } else { E_POINTER }));
    }
    S_OK
}

unsafe extern "system" fn ctrl_completed_invoke(
    this: *mut c_void,
    hr: usize,
    ctrl: usize,
) -> HResult {
    let cb = &*(this as *const ComCallback<mpsc::Sender<std::result::Result<usize, HResult>>>);
    let hr_i32 = hr as i32;
    let ctrl_ptr = ctrl as *mut c_void;
    if hr_i32 >= 0 && !ctrl_ptr.is_null() {
        com_add_ref(ctrl_ptr);
        let _ = cb.payload.send(Ok(ctrl));
    } else {
        let _ = cb.payload.send(Err(if hr_i32 < 0 { hr_i32 } else { E_POINTER }));
    }
    S_OK
}

unsafe extern "system" fn add_script_completed_invoke(
    _this: *mut c_void,
    _hr: usize,
    _id: usize,
) -> HResult {
    S_OK
}

unsafe extern "system" fn nav_starting_invoke(
    this: *mut c_void,
    _sender: usize,
    args_usize: usize,
) -> HResult {
    let args = args_usize as *mut c_void;
    if args.is_null() {
        return S_OK;
    }
    let cb = &*(this as *const ComCallback<CaptureContext>);
    let get_uri: unsafe extern "system" fn(*mut c_void, *mut *mut u16) -> HResult =
        std::mem::transmute(*com_vtable(args).add(3));
    let mut uri_pw: *mut u16 = ptr::null_mut();
    if get_uri(args, &mut uri_pw) >= 0 && !uri_pw.is_null() {
        let uri_str = from_pwstr_and_free(uri_pw);
        if let Some(captured) = extract_installable_url_from_navigation(&uri_str) {
            let set_cancel: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                std::mem::transmute(*com_vtable(args).add(8));
            let _ = set_cancel(args, 1);
            emit_captured_and_close(&cb.payload, &captured);
        } else {
            emit_state_change(&cb.payload, true, &uri_str);
        }
    }
    S_OK
}

unsafe extern "system" fn nav_completed_invoke(
    this: *mut c_void,
    _sender: usize,
    _args_usize: usize,
) -> HResult {
    let cb = &*(this as *const ComCallback<CaptureContext>);
    emit_state_change(&cb.payload, false, "");
    S_OK
}

unsafe extern "system" fn new_window_invoke(
    this: *mut c_void,
    _sender: usize,
    args_usize: usize,
) -> HResult {
    let args = args_usize as *mut c_void;
    if args.is_null() {
        return S_OK;
    }
    let cb = &*(this as *const ComCallback<CaptureContext>);
    let get_uri: unsafe extern "system" fn(*mut c_void, *mut *mut u16) -> HResult =
        std::mem::transmute(*com_vtable(args).add(3));
    let mut uri_pw: *mut u16 = ptr::null_mut();
    if get_uri(args, &mut uri_pw) >= 0 && !uri_pw.is_null() {
        let uri_str = from_pwstr_and_free(uri_pw);
        if let Some(captured) = extract_installable_url_from_navigation(&uri_str) {
            let set_handled: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                std::mem::transmute(*com_vtable(args).add(6));
            let _ = set_handled(args, 1);
            emit_captured_and_close(&cb.payload, &captured);
        }
    }
    S_OK
}

unsafe extern "system" fn web_message_invoke(
    this: *mut c_void,
    _sender: usize,
    args_usize: usize,
) -> HResult {
    let args = args_usize as *mut c_void;
    if args.is_null() {
        return S_OK;
    }
    let cb = &*(this as *const ComCallback<CaptureContext>);
    let try_get_str: unsafe extern "system" fn(*mut c_void, *mut *mut u16) -> HResult =
        std::mem::transmute(*com_vtable(args).add(5));
    let mut msg_pw: *mut u16 = ptr::null_mut();
    if try_get_str(args, &mut msg_pw) >= 0 && !msg_pw.is_null() {
        let msg_str = from_pwstr_and_free(msg_pw);
        if let Some(raw_url) = msg_str.strip_prefix("nuvio-install:") {
            let candidate = extract_installable_url_from_navigation(raw_url)
                .unwrap_or_else(|| raw_url.trim().to_string());
            if !candidate.is_empty() {
                emit_captured_and_close(&cb.payload, &candidate);
            }
        }
    }
    S_OK
}

fn pump_until_received<T>(rx: mpsc::Receiver<T>) -> Option<T> {
    let mut msg = Msg::default();
    loop {
        if let Ok(val) = rx.try_recv() {
            return Some(val);
        }
        unsafe {
            let ret = GetMessageW(&mut msg, ptr::null_mut(), 0, 0);
            if ret <= 0 {
                return None;
            }
            let _ = TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }
}

fn run_webview_session(
    handle: isize,
    record: Arc<SessionRecord>,
    mode: HostMode,
    url: String,
    user_data_dir: Option<String>,
    on_url_captured: Option<OnUrlCapturedCallback>,
    on_state_changed: Option<OnStateChangedCallback>,
    on_closed: Option<OnClosedCallback>,
    user_data: usize,
) {
    let Some(loader) = load_webview2_loader() else {
        cleanup_session(handle, on_closed, user_data);
        return;
    };

    unsafe {
        let _ = CoInitializeEx(ptr::null_mut(), COINIT_APARTMENTTHREADED);
    }

    ensure_window_class();
    let class_w = to_wide_null("NuvioAddonWebViewHost");
    let hinstance = unsafe { GetModuleHandleW(ptr::null()) };

    let (hwnd, parent_hwnd, is_child) = match &mode {
        HostMode::Popup { owner_hwnd, title } => {
            let owner = if *owner_hwnd != 0 {
                *owner_hwnd as Hwnd
            } else {
                ptr::null_mut()
            };
            let (x, y, width, height) = centered_rect_for_owner(owner);
            let title_w = to_wide_null(title);
            let created = unsafe {
                CreateWindowExW(
                    0,
                    class_w.as_ptr(),
                    title_w.as_ptr(),
                    WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
                    x,
                    y,
                    width,
                    height,
                    owner,
                    ptr::null_mut(),
                    hinstance,
                    ptr::null_mut(),
                )
            };
            (created, ptr::null_mut(), false)
        }
        HostMode::Child { parent_hwnd } => {
            let parent = *parent_hwnd as Hwnd;
            if parent.is_null() || unsafe { IsWindow(parent) } == 0 {
                cleanup_session(handle, on_closed, user_data);
                unsafe { CoUninitialize() };
                return;
            }
            let mut prect = Rect::default();
            unsafe {
                let pstyle = GetWindowLongPtrW(parent, GWL_STYLE);
                let _ = SetWindowLongPtrW(parent, GWL_STYLE, pstyle | WS_CLIPCHILDREN as isize);
                let _ = GetClientRect(parent, &mut prect);
            }
            let w = (prect.right - prect.left).max(1);
            let h = (prect.bottom - prect.top).max(1);
            let empty_title = to_wide_null("");
            let created = unsafe {
                CreateWindowExW(
                    0,
                    class_w.as_ptr(),
                    empty_title.as_ptr(),
                    WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS | WS_CLIPCHILDREN,
                    0,
                    0,
                    w,
                    h,
                    parent,
                    ptr::null_mut(),
                    hinstance,
                    ptr::null_mut(),
                )
            };
            (created, parent, true)
        }
    };

    if hwnd.is_null() {
        cleanup_session(handle, on_closed, user_data);
        unsafe { CoUninitialize() };
        return;
    }

    record.hwnd.store(hwnd as isize, Ordering::SeqCst);
    if !is_child {
        unsafe { set_immersive_dark_mode(hwnd) };
    }

    let captured_once = Arc::new(AtomicBool::new(false));
    let mut state = Box::new(WindowHostState {
        parent_hwnd,
        controller: ptr::null_mut(),
        webview: ptr::null_mut(),
        is_child,
    });
    let state_ptr: *mut WindowHostState = &mut *state;
    unsafe {
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, state_ptr as isize);
        if !is_child {
            let _ = ShowWindow(hwnd, SW_SHOWNORMAL);
        } else {
            let _ = SetTimer(hwnd, NUVIO_RESIZE_TIMER_ID, 250, ptr::null());
        }
    }

    if record.closing.load(Ordering::SeqCst) {
        unsafe {
            let _ = KillTimer(hwnd, NUVIO_RESIZE_TIMER_ID);
            let _ = DestroyWindow(hwnd);
        }
        cleanup_session(handle, on_closed, user_data);
        unsafe { CoUninitialize() };
        return;
    }

    let mut env_ptr: *mut c_void = ptr::null_mut();

    unsafe {
        let (tx, rx) = mpsc::channel::<std::result::Result<usize, HResult>>();
        let env_handler = ComCallback::new_raw(IID_ENV_COMPLETED, tx, env_completed_invoke);
        let udf_wide = user_data_dir.as_deref().map(to_wide_null);
        let udf_ptr = udf_wide.as_ref().map(|v| v.as_ptr()).unwrap_or(ptr::null());
        let hr = (loader.create_env_with_options)(ptr::null(), udf_ptr, ptr::null_mut(), env_handler);
        com_release(env_handler);
        if hr >= 0 {
            if let Some(Ok(raw_env)) = pump_until_received(rx) {
                env_ptr = raw_env as *mut c_void;
            }
        }
    }

    if !env_ptr.is_null() && !record.closing.load(Ordering::SeqCst) {
        unsafe {
            let (tx, rx) = mpsc::channel::<std::result::Result<usize, HResult>>();
            let ctrl_handler = ComCallback::new_raw(IID_CTRL_COMPLETED, tx, ctrl_completed_invoke);
            let create_ctrl: unsafe extern "system" fn(
                *mut c_void,
                Hwnd,
                *mut c_void,
            ) -> HResult = std::mem::transmute(*com_vtable(env_ptr).add(3));
            let hr = create_ctrl(env_ptr, hwnd, ctrl_handler);
            com_release(ctrl_handler);
            if hr >= 0 {
                if let Some(Ok(raw_ctrl)) = pump_until_received(rx) {
                    state.controller = raw_ctrl as *mut c_void;
                }
            }
        }
    }

    if !state.controller.is_null() && !record.closing.load(Ordering::SeqCst) {
        let ctrl = state.controller;
        unsafe {
            sync_host_and_controller_bounds(hwnd, state_ptr);

            let mut ctrl2: *mut c_void = ptr::null_mut();
            if com_query_interface(ctrl, &IID_CONTROLLER2, &mut ctrl2) >= 0 && !ctrl2.is_null() {
                let set_bg: unsafe extern "system" fn(*mut c_void, CoreWebView2Color) -> HResult =
                    std::mem::transmute(*com_vtable(ctrl2).add(27));
                let _ = set_bg(
                    ctrl2,
                    CoreWebView2Color {
                        a: 255,
                        r: 13,
                        g: 13,
                        b: 13,
                    },
                );
                com_release(ctrl2);
            }

            let set_visible: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                std::mem::transmute(*com_vtable(ctrl).add(4));
            let _ = set_visible(ctrl, 1);

            let mut wv_ptr: *mut c_void = ptr::null_mut();
            let get_wv: unsafe extern "system" fn(*mut c_void, *mut *mut c_void) -> HResult =
                std::mem::transmute(*com_vtable(ctrl).add(25));
            if get_wv(ctrl, &mut wv_ptr) >= 0 && !wv_ptr.is_null() {
                state.webview = wv_ptr;
                let get_settings: unsafe extern "system" fn(
                    *mut c_void,
                    *mut *mut c_void,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(3));
                let mut settings_ptr: *mut c_void = ptr::null_mut();
                if get_settings(wv_ptr, &mut settings_ptr) >= 0 && !settings_ptr.is_null() {
                    let set_status: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                        std::mem::transmute(*com_vtable(settings_ptr).add(10));
                    let set_devtools: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                        std::mem::transmute(*com_vtable(settings_ptr).add(12));
                    let set_ctx: unsafe extern "system" fn(*mut c_void, i32) -> HResult =
                        std::mem::transmute(*com_vtable(settings_ptr).add(14));
                    let _ = set_status(settings_ptr, 1);
                    let _ = set_devtools(settings_ptr, 0);
                    let _ = set_ctx(settings_ptr, 1);
                    com_release(settings_ptr);
                }

                let script_w = to_wide_null(CAPTURE_HOOK_JS);
                let add_script_done =
                    ComCallback::new_raw(IID_ADD_SCRIPT_COMPLETED, (), add_script_completed_invoke);
                let add_script: unsafe extern "system" fn(
                    *mut c_void,
                    *const u16,
                    *mut c_void,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(27));
                let _ = add_script(wv_ptr, script_w.as_ptr(), add_script_done);
                com_release(add_script_done);

                let nav_handler = ComCallback::new_raw(
                    IID_NAV_STARTING,
                    CaptureContext {
                        hwnd,
                        captured_once: captured_once.clone(),
                        on_url_captured,
                        on_state_changed,
                        webview_ref: Some(WebViewRef::clone_ref(wv_ptr)),
                        user_data,
                    },
                    nav_starting_invoke,
                );
                let add_nav: unsafe extern "system" fn(
                    *mut c_void,
                    *mut c_void,
                    *mut i64,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(7));
                let mut nav_token = 0i64;
                let _ = add_nav(wv_ptr, nav_handler, &mut nav_token);
                com_release(nav_handler);

                let nav_done_handler = ComCallback::new_raw(
                    IID_NAV_COMPLETED,
                    CaptureContext {
                        hwnd,
                        captured_once: captured_once.clone(),
                        on_url_captured,
                        on_state_changed,
                        webview_ref: Some(WebViewRef::clone_ref(wv_ptr)),
                        user_data,
                    },
                    nav_completed_invoke,
                );
                let add_nav_done: unsafe extern "system" fn(
                    *mut c_void,
                    *mut c_void,
                    *mut i64,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(15));
                let mut nav_done_token = 0i64;
                let _ = add_nav_done(wv_ptr, nav_done_handler, &mut nav_done_token);
                com_release(nav_done_handler);

                let new_win_handler = ComCallback::new_raw(
                    IID_NEW_WINDOW,
                    CaptureContext {
                        hwnd,
                        captured_once: captured_once.clone(),
                        on_url_captured,
                        on_state_changed: None,
                        webview_ref: None,
                        user_data,
                    },
                    new_window_invoke,
                );
                let add_new_win: unsafe extern "system" fn(
                    *mut c_void,
                    *mut c_void,
                    *mut i64,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(44));
                let mut new_win_token = 0i64;
                let _ = add_new_win(wv_ptr, new_win_handler, &mut new_win_token);
                com_release(new_win_handler);

                let msg_handler = ComCallback::new_raw(
                    IID_WEB_MESSAGE,
                    CaptureContext {
                        hwnd,
                        captured_once: captured_once.clone(),
                        on_url_captured,
                        on_state_changed: None,
                        webview_ref: None,
                        user_data,
                    },
                    web_message_invoke,
                );
                let add_msg: unsafe extern "system" fn(
                    *mut c_void,
                    *mut c_void,
                    *mut i64,
                ) -> HResult = std::mem::transmute(*com_vtable(wv_ptr).add(34));
                let mut msg_token = 0i64;
                let _ = add_msg(wv_ptr, msg_handler, &mut msg_token);
                com_release(msg_handler);

                let url_w = to_wide_null(&url);
                let navigate: unsafe extern "system" fn(*mut c_void, *const u16) -> HResult =
                    std::mem::transmute(*com_vtable(wv_ptr).add(5));
                let _ = navigate(wv_ptr, url_w.as_ptr());
            }
        }
    }

    let mut msg = Msg::default();
    loop {
        unsafe {
            let ret = GetMessageW(&mut msg, ptr::null_mut(), 0, 0);
            if ret <= 0 {
                break;
            }
            let _ = TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }

    unsafe {
        if !state.webview.is_null() {
            com_release(state.webview);
            state.webview = ptr::null_mut();
        }
        if !state.controller.is_null() {
            let close_ctrl: unsafe extern "system" fn(*mut c_void) -> HResult =
                std::mem::transmute(*com_vtable(state.controller).add(24));
            let _ = close_ctrl(state.controller);
            com_release(state.controller);
            state.controller = ptr::null_mut();
        }
        if !env_ptr.is_null() {
            com_release(env_ptr);
        }
    }

    record.hwnd.store(0, Ordering::SeqCst);
    cleanup_session(handle, on_closed, user_data);
    unsafe { CoUninitialize() };
}

fn cleanup_session(handle: isize, on_closed: Option<OnClosedCallback>, user_data: usize) {
    if let Ok(mut map) = sessions_map().lock() {
        map.remove(&handle);
    }
    if let Some(cb) = on_closed {
        unsafe {
            cb(user_data);
        }
    }
}

fn spawn_session(
    mode: HostMode,
    url: String,
    user_data_dir: Option<String>,
    on_url_captured: Option<OnUrlCapturedCallback>,
    on_state_changed: Option<OnStateChangedCallback>,
    on_closed: Option<OnClosedCallback>,
    user_data: usize,
) -> isize {
    let handle = NEXT_SESSION_HANDLE.fetch_add(1, Ordering::SeqCst);
    let record = Arc::new(SessionRecord {
        hwnd: AtomicIsize::new(0),
        closing: AtomicBool::new(false),
    });

    if let Ok(mut map) = sessions_map().lock() {
        map.insert(handle, record.clone());
    }

    let spawn_result = thread::Builder::new()
        .name(format!("nuvio-webview2-{handle}"))
        .spawn(move || {
            run_webview_session(
                handle,
                record,
                mode,
                url,
                user_data_dir,
                on_url_captured,
                on_state_changed,
                on_closed,
                user_data,
            );
        });

    if spawn_result.is_err() {
        if let Ok(mut map) = sessions_map().lock() {
            map.remove(&handle);
        }
        return 0;
    }

    handle
}

unsafe fn post_to_session(handle: isize, msg: u32) {
    let record = sessions_map()
        .lock()
        .ok()
        .and_then(|map| map.get(&handle).cloned());
    if let Some(record) = record {
        let raw_hwnd = record.hwnd.load(Ordering::SeqCst);
        if raw_hwnd != 0 {
            let _ = PostMessageW(raw_hwnd as Hwnd, msg, 0, 0);
        }
    }
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_is_supported() -> i32 {
    let Some(loader) = load_webview2_loader() else {
        return 0;
    };
    let mut version_pw: *mut u16 = ptr::null_mut();
    let hr = (loader.get_browser_version)(ptr::null(), &mut version_pw);
    if hr >= 0 && !version_pw.is_null() {
        let ver = from_pwstr_and_free(version_pw);
        if !ver.trim().is_empty() {
            return 1;
        }
    }
    0
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_open(
    owner_hwnd: usize,
    url_utf8: *const c_char,
    title_utf8: *const c_char,
    user_data_dir_utf8: *const c_char,
    on_url_captured: Option<OnUrlCapturedCallback>,
    on_closed: Option<OnClosedCallback>,
    user_data: usize,
) -> isize {
    let Some(url) = ptr_to_string(url_utf8) else {
        return 0;
    };
    let title = ptr_to_string(title_utf8).unwrap_or_else(|| "Configure Addon — Nuvio".to_string());
    let user_data_dir = ptr_to_string(user_data_dir_utf8);
    spawn_session(
        HostMode::Popup { owner_hwnd, title },
        url,
        user_data_dir,
        on_url_captured,
        None,
        on_closed,
        user_data,
    )
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_attach_child(
    parent_hwnd: usize,
    url_utf8: *const c_char,
    user_data_dir_utf8: *const c_char,
    on_url_captured: Option<OnUrlCapturedCallback>,
    on_state_changed: Option<OnStateChangedCallback>,
    on_closed: Option<OnClosedCallback>,
    user_data: usize,
) -> isize {
    if parent_hwnd == 0 {
        return 0;
    }
    let Some(url) = ptr_to_string(url_utf8) else {
        return 0;
    };
    let user_data_dir = ptr_to_string(user_data_dir_utf8);
    spawn_session(
        HostMode::Child { parent_hwnd },
        url,
        user_data_dir,
        on_url_captured,
        on_state_changed,
        on_closed,
        user_data,
    )
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_sync_bounds(handle: isize) {
    post_to_session(handle, WM_NUVIO_SYNC_BOUNDS);
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_go_back(handle: isize) {
    post_to_session(handle, WM_NUVIO_GO_BACK);
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_reload(handle: isize) {
    post_to_session(handle, WM_NUVIO_RELOAD);
}

#[no_mangle]
pub unsafe extern "C" fn nuvio_addon_webview_close(handle: isize) {
    let record = sessions_map()
        .lock()
        .ok()
        .and_then(|map| map.get(&handle).cloned());
    if let Some(record) = record {
        record.closing.store(true, Ordering::SeqCst);
        let raw_hwnd = record.hwnd.load(Ordering::SeqCst);
        if raw_hwnd != 0 {
            let hwnd = raw_hwnd as Hwnd;
            let _ = PostMessageW(hwnd, WM_NUVIO_CLOSE_REQUEST, 0, 0);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guid_from_u128_matches_windows_layout() {
        assert_eq!(
            IID_IUNKNOWN,
            Guid {
                data1: 0x0000_0000,
                data2: 0x0000,
                data3: 0x0000,
                data4: [0xc0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46],
            }
        );
        assert_eq!(
            IID_CONTROLLER2,
            Guid {
                data1: 0xc979_903e,
                data2: 0xd4ca,
                data3: 0x4228,
                data4: [0x92, 0xeb, 0x47, 0xee, 0x3f, 0xa9, 0x6e, 0xab],
            }
        );
        assert_eq!(
            IID_NAV_COMPLETED,
            Guid {
                data1: 0xd33a_35bf,
                data2: 0x1c49,
                data3: 0x4f98,
                data4: [0x93, 0xab, 0x00, 0x6e, 0x05, 0x33, 0xfe, 0x1c],
            }
        );
    }

    #[test]
    fn captures_stremio_and_non_auth_nuvio_urls() {
        assert_eq!(
            extract_installable_url_from_navigation(
                "stremio://torrentio.strem.fun/providers=yts/manifest.json"
            ),
            Some("stremio://torrentio.strem.fun/providers=yts/manifest.json".to_string())
        );
        assert_eq!(
            extract_installable_url_from_navigation("nuvio://tmdb.elfhosted.com/manifest.json"),
            Some("nuvio://tmdb.elfhosted.com/manifest.json".to_string())
        );
        assert_eq!(
            extract_installable_url_from_navigation("nuvio://auth/callback?code=abc"),
            None
        );
    }

    #[test]
    fn extracts_stremio_web_addon_parameter() {
        assert_eq!(
            extract_installable_url_from_navigation(
                "https://web.stremio.com/#/addons?addon=https%3A%2F%2Ftmdb.elfhosted.com%2F%257B%257D%2Fmanifest.json"
            ),
            Some("https://tmdb.elfhosted.com/%7B%7D/manifest.json".to_string())
        );
        assert_eq!(
            extract_installable_url_from_navigation(
                "https://app.strem.io/#/addons?addon=https%3A%2F%2Ftorrentio.strem.fun%2Fmanifest.json"
            ),
            Some("https://torrentio.strem.fun/manifest.json".to_string())
        );
        assert_eq!(
            extract_installable_url_from_navigation("https://web.stremio.com/#/addons"),
            None
        );
    }

    #[test]
    fn captures_direct_manifest_json_but_allows_configure_pages() {
        assert_eq!(
            extract_installable_url_from_navigation("https://tmdb.elfhosted.com/manifest.json"),
            Some("https://tmdb.elfhosted.com/manifest.json".to_string())
        );
        assert_eq!(
            extract_installable_url_from_navigation("https://tmdb.elfhosted.com/configure"),
            None
        );
        assert_eq!(
            extract_installable_url_from_navigation("https://www.themoviedb.org/authenticate/123"),
            None
        );
    }
}
