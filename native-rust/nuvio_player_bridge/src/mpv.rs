#![allow(non_snake_case, non_camel_case_types, dead_code)]

use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::path::PathBuf;
use std::ptr;
use std::sync::OnceLock;

pub type MpvHandle = *mut c_void;

pub const MPV_FORMAT_NONE: c_int = 0;
pub const MPV_FORMAT_STRING: c_int = 1;
pub const MPV_FORMAT_OSD_STRING: c_int = 2;
pub const MPV_FORMAT_FLAG: c_int = 3;
pub const MPV_FORMAT_INT64: c_int = 4;
pub const MPV_FORMAT_DOUBLE: c_int = 5;

pub const MPV_EVENT_NONE: c_int = 0;
pub const MPV_EVENT_SHUTDOWN: c_int = 1;
pub const MPV_EVENT_LOG_MESSAGE: c_int = 2;
pub const MPV_EVENT_START_FILE: c_int = 6;
pub const MPV_EVENT_END_FILE: c_int = 7;
pub const MPV_EVENT_VIDEO_RECONFIG: c_int = 17;
pub const MPV_EVENT_PLAYBACK_RESTART: c_int = 21;

pub const MPV_RENDER_PARAM_INVALID: c_int = 0;
pub const MPV_RENDER_PARAM_API_TYPE: c_int = 1;
pub const MPV_RENDER_PARAM_OPENGL_INIT_PARAMS: c_int = 2;
pub const MPV_RENDER_PARAM_OPENGL_FBO: c_int = 3;
pub const MPV_RENDER_PARAM_FLIP_Y: c_int = 4;
pub const MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME: c_int = 12;
pub const MPV_RENDER_PARAM_SW_SIZE: c_int = 17;
pub const MPV_RENDER_PARAM_SW_FORMAT: c_int = 18;
pub const MPV_RENDER_PARAM_SW_STRIDE: c_int = 19;
pub const MPV_RENDER_PARAM_SW_POINTER: c_int = 20;
pub const MPV_RENDER_UPDATE_FRAME: u64 = 1;

pub type MpvRenderContext = *mut c_void;

#[repr(C)]
pub struct MpvRenderParam {
    pub param_type: c_int,
    pub data: *mut c_void,
}

#[repr(C)]
pub struct MpvOpenGlInitParams {
    pub get_proc_address: unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_void,
    pub get_proc_address_ctx: *mut c_void,
}

#[repr(C)]
pub struct MpvOpenGlFbo {
    pub fbo: c_int,
    pub w: c_int,
    pub h: c_int,
    pub internal_format: c_int,
}

pub const MPV_END_FILE_REASON_ERROR: c_int = 4;

#[repr(C)]
pub struct MpvEventEndFile {
    pub reason: c_int,
    pub error: c_int,
}

#[repr(C)]
pub struct MpvEventLogMessage {
    pub prefix: *const c_char,
    pub level: *const c_char,
    pub text: *const c_char,
    pub log_level: c_int,
}

#[repr(C)]
pub struct MpvEvent {
    pub event_id: c_int,
    pub error: c_int,
    pub reply_userdata: u64,
    pub data: *mut c_void,
}

pub type MpvCreateFn = unsafe extern "C" fn() -> MpvHandle;
pub type MpvInitializeFn = unsafe extern "C" fn(MpvHandle) -> c_int;
pub type MpvTerminateDestroyFn = unsafe extern "C" fn(MpvHandle);
pub type MpvSetOptionFn = unsafe extern "C" fn(MpvHandle, *const c_char, c_int, *mut c_void) -> c_int;
pub type MpvSetOptionStringFn =
    unsafe extern "C" fn(MpvHandle, *const c_char, *const c_char) -> c_int;
pub type MpvSetPropertyFn =
    unsafe extern "C" fn(MpvHandle, *const c_char, c_int, *mut c_void) -> c_int;
pub type MpvSetPropertyStringFn =
    unsafe extern "C" fn(MpvHandle, *const c_char, *const c_char) -> c_int;
pub type MpvGetPropertyFn =
    unsafe extern "C" fn(MpvHandle, *const c_char, c_int, *mut c_void) -> c_int;
pub type MpvCommandFn = unsafe extern "C" fn(MpvHandle, *const *const c_char) -> c_int;
pub type MpvErrorStringFn = unsafe extern "C" fn(c_int) -> *const c_char;
pub type MpvFreeFn = unsafe extern "C" fn(*mut c_void);
pub type MpvWaitEventFn = unsafe extern "C" fn(MpvHandle, f64) -> *mut MpvEvent;
pub type MpvWakeupFn = unsafe extern "C" fn(MpvHandle);
pub type MpvRequestLogMessagesFn = unsafe extern "C" fn(MpvHandle, *const c_char) -> c_int;
pub type MpvRenderUpdateCallbackFn = unsafe extern "C" fn(*mut c_void);
pub type MpvRenderContextCreateFn =
    unsafe extern "C" fn(*mut MpvRenderContext, MpvHandle, *mut MpvRenderParam) -> c_int;
pub type MpvRenderContextSetUpdateCallbackFn =
    unsafe extern "C" fn(MpvRenderContext, Option<MpvRenderUpdateCallbackFn>, *mut c_void);
pub type MpvRenderContextUpdateFn = unsafe extern "C" fn(MpvRenderContext) -> u64;
pub type MpvRenderContextRenderFn =
    unsafe extern "C" fn(MpvRenderContext, *mut MpvRenderParam) -> c_int;
pub type MpvRenderContextReportSwapFn = unsafe extern "C" fn(MpvRenderContext);
pub type MpvRenderContextFreeFn = unsafe extern "C" fn(MpvRenderContext);

#[link(name = "kernel32")]
extern "system" {
    fn LoadLibraryW(lp_lib_file_name: *const u16) -> *mut c_void;
    fn LoadLibraryExW(lp_lib_file_name: *const u16, h_file: *mut c_void, dw_flags: u32)
        -> *mut c_void;
    fn FreeLibrary(h_lib_module: *mut c_void) -> i32;
    fn GetProcAddress(h_module: *mut c_void, lp_proc_name: *const u8) -> *const c_void;
    fn GetEnvironmentVariableW(lp_name: *const u16, lp_buffer: *mut u16, n_size: u32) -> u32;
}

extern "C" {
    fn setlocale(category: c_int, locale: *const c_char) -> *const c_char;
}

const LC_NUMERIC: c_int = 4; // Windows msvcrt/ucrt LC_NUMERIC
const LOAD_WITH_ALTERED_SEARCH_PATH: u32 = 0x00000008;

pub struct MpvApi {
    library: *mut c_void,
    pub create: MpvCreateFn,
    pub initialize: MpvInitializeFn,
    pub terminate_destroy: MpvTerminateDestroyFn,
    pub set_option: MpvSetOptionFn,
    pub set_option_string: MpvSetOptionStringFn,
    pub set_property: MpvSetPropertyFn,
    pub set_property_string: MpvSetPropertyStringFn,
    pub get_property: MpvGetPropertyFn,
    pub command: MpvCommandFn,
    pub error_string: MpvErrorStringFn,
    pub free: MpvFreeFn,
    pub wait_event: MpvWaitEventFn,
    pub wakeup: MpvWakeupFn,
    pub request_log_messages: MpvRequestLogMessagesFn,
    pub render_context_create: Option<MpvRenderContextCreateFn>,
    pub render_context_set_update_callback: Option<MpvRenderContextSetUpdateCallbackFn>,
    pub render_context_update: Option<MpvRenderContextUpdateFn>,
    pub render_context_render: Option<MpvRenderContextRenderFn>,
    pub render_context_report_swap: Option<MpvRenderContextReportSwapFn>,
    pub render_context_free: Option<MpvRenderContextFreeFn>,
}

unsafe impl Send for MpvApi {}
unsafe impl Sync for MpvApi {}

static MPV_API: OnceLock<Result<MpvApi, String>> = OnceLock::new();

pub fn ensure_c_numeric_locale() -> bool {
    unsafe { !setlocale(LC_NUMERIC, b"C\0".as_ptr() as *const c_char).is_null() }
}

pub fn mpv_api() -> Result<&'static MpvApi, String> {
    let res = MPV_API.get_or_init(|| unsafe { MpvApi::load() });
    res.as_ref().map_err(Clone::clone)
}

impl MpvApi {
    pub fn error_text(&self, code: c_int) -> String {
        unsafe {
            let ptr = (self.error_string)(code);
            if ptr.is_null() {
                "unknown".to_string()
            } else {
                CStr::from_ptr(ptr).to_string_lossy().into_owned()
            }
        }
    }

    unsafe fn load() -> Result<Self, String> {
        let mut candidates: Vec<PathBuf> = Vec::new();

        let mut env_buf = vec![0u16; 32768];
        let env_name: Vec<u16> = "NUVIO_LIBMPV_PATH\0".encode_utf16().collect();
        let env_len = GetEnvironmentVariableW(
            env_name.as_ptr(),
            env_buf.as_mut_ptr(),
            env_buf.len() as u32,
        );
        if env_len > 0 && (env_len as usize) < env_buf.len() {
            let path = String::from_utf16_lossy(&env_buf[..env_len as usize]);
            candidates.push(PathBuf::from(path));
        }

        if let Some(dir) = crate::win32::module_directory() {
            candidates.push(dir.join("libmpv-2.dll"));
        }
        candidates.push(PathBuf::from("libmpv-2.dll"));
        candidates.push(PathBuf::from(
            r"C:\Program Files (x86)\Nuvio\app\native\libmpv-2.dll",
        ));

        let mut library: *mut c_void = ptr::null_mut();
        for candidate in candidates {
            let s = candidate.to_string_lossy();
            let wide: Vec<u16> = s.encode_utf16().chain(std::iter::once(0)).collect();
            library = if s.contains('\\') || s.contains('/') {
                LoadLibraryExW(wide.as_ptr(), ptr::null_mut(), LOAD_WITH_ALTERED_SEARCH_PATH)
            } else {
                LoadLibraryW(wide.as_ptr())
            };
            if !library.is_null() {
                break;
            }
        }

        if library.is_null() {
            return Err(
                "Unable to load libmpv-2.dll. Bundle it under native/windows or set NUVIO_LIBMPV_PATH."
                    .to_string(),
            );
        }

        macro_rules! load_sym {
            ($name:literal, $ty:ty) => {{
                let proc_ptr = GetProcAddress(library, concat!($name, "\0").as_ptr());
                if proc_ptr.is_null() {
                    FreeLibrary(library);
                    return Err(format!("libmpv-2.dll is missing export {}.", $name));
                }
                std::mem::transmute::<*const c_void, $ty>(proc_ptr)
            }};
        }

        macro_rules! load_opt_sym {
            ($name:literal, $ty:ty) => {{
                let proc_ptr = GetProcAddress(library, concat!($name, "\0").as_ptr());
                if proc_ptr.is_null() {
                    None
                } else {
                    Some(std::mem::transmute::<*const c_void, $ty>(proc_ptr))
                }
            }};
        }

        Ok(Self {
            library,
            create: load_sym!("mpv_create", MpvCreateFn),
            initialize: load_sym!("mpv_initialize", MpvInitializeFn),
            terminate_destroy: load_sym!("mpv_terminate_destroy", MpvTerminateDestroyFn),
            set_option: load_sym!("mpv_set_option", MpvSetOptionFn),
            set_option_string: load_sym!("mpv_set_option_string", MpvSetOptionStringFn),
            set_property: load_sym!("mpv_set_property", MpvSetPropertyFn),
            set_property_string: load_sym!("mpv_set_property_string", MpvSetPropertyStringFn),
            get_property: load_sym!("mpv_get_property", MpvGetPropertyFn),
            command: load_sym!("mpv_command", MpvCommandFn),
            error_string: load_sym!("mpv_error_string", MpvErrorStringFn),
            free: load_sym!("mpv_free", MpvFreeFn),
            wait_event: load_sym!("mpv_wait_event", MpvWaitEventFn),
            wakeup: load_sym!("mpv_wakeup", MpvWakeupFn),
            request_log_messages: load_sym!("mpv_request_log_messages", MpvRequestLogMessagesFn),
            render_context_create: load_opt_sym!("mpv_render_context_create", MpvRenderContextCreateFn),
            render_context_set_update_callback: load_opt_sym!("mpv_render_context_set_update_callback", MpvRenderContextSetUpdateCallbackFn),
            render_context_update: load_opt_sym!("mpv_render_context_update", MpvRenderContextUpdateFn),
            render_context_render: load_opt_sym!("mpv_render_context_render", MpvRenderContextRenderFn),
            render_context_report_swap: load_opt_sym!("mpv_render_context_report_swap", MpvRenderContextReportSwapFn),
            render_context_free: load_opt_sym!("mpv_render_context_free", MpvRenderContextFreeFn),
        })
    }
}

pub fn set_option_string(mpv: MpvHandle, name: &str, value: &str) {
    if mpv.is_null() {
        return;
    }
    if let (Ok(api), Ok(c_name), Ok(c_val)) = (mpv_api(), CString::new(name), CString::new(value)) {
        unsafe {
            let _ = (api.set_option_string)(mpv, c_name.as_ptr(), c_val.as_ptr());
        }
    }
}

pub fn set_property_string(mpv: MpvHandle, name: &str, value: &str) {
    if mpv.is_null() {
        return;
    }
    if let (Ok(api), Ok(c_name), Ok(c_val)) = (mpv_api(), CString::new(name), CString::new(value)) {
        unsafe {
            let _ = (api.set_property_string)(mpv, c_name.as_ptr(), c_val.as_ptr());
        }
    }
}

pub fn set_property_flag(mpv: MpvHandle, name: &str, value: bool) {
    if mpv.is_null() {
        return;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut flag: c_int = if value { 1 } else { 0 };
        unsafe {
            let _ = (api.set_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_FLAG,
                (&mut flag as *mut c_int).cast(),
            );
        }
    }
}

pub fn set_property_i64(mpv: MpvHandle, name: &str, value: i64) {
    if mpv.is_null() {
        return;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut val = value;
        unsafe {
            let _ = (api.set_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_INT64,
                (&mut val as *mut i64).cast(),
            );
        }
    }
}

pub fn set_property_f64(mpv: MpvHandle, name: &str, value: f64) {
    if mpv.is_null() {
        return;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut val = value;
        unsafe {
            let _ = (api.set_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_DOUBLE,
                (&mut val as *mut f64).cast(),
            );
        }
    }
}

pub fn get_property_f64(mpv: MpvHandle, name: &str, fallback: f64) -> f64 {
    if mpv.is_null() {
        return fallback;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut val = fallback;
        let rc = unsafe {
            (api.get_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_DOUBLE,
                (&mut val as *mut f64).cast(),
            )
        };
        if rc >= 0 {
            return val;
        }
    }
    fallback
}

pub fn get_property_i64(mpv: MpvHandle, name: &str, fallback: i64) -> i64 {
    if mpv.is_null() {
        return fallback;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut val = fallback;
        let rc = unsafe {
            (api.get_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_INT64,
                (&mut val as *mut i64).cast(),
            )
        };
        if rc >= 0 {
            return val;
        }
    }
    fallback
}

pub fn get_property_flag(mpv: MpvHandle, name: &str, fallback: bool) -> bool {
    if mpv.is_null() {
        return fallback;
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut flag: c_int = if fallback { 1 } else { 0 };
        let rc = unsafe {
            (api.get_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_FLAG,
                (&mut flag as *mut c_int).cast(),
            )
        };
        if rc >= 0 {
            return flag != 0;
        }
    }
    fallback
}

pub fn get_property_string(mpv: MpvHandle, name: &str, fallback: &str) -> String {
    if mpv.is_null() {
        return fallback.to_string();
    }
    if let (Ok(api), Ok(c_name)) = (mpv_api(), CString::new(name)) {
        let mut raw: *mut c_char = ptr::null_mut();
        let rc = unsafe {
            (api.get_property)(
                mpv,
                c_name.as_ptr(),
                MPV_FORMAT_STRING,
                (&mut raw as *mut *mut c_char).cast(),
            )
        };
        if rc >= 0 && !raw.is_null() {
            let out = unsafe { CStr::from_ptr(raw).to_string_lossy().into_owned() };
            unsafe { (api.free)(raw.cast()) };
            return out;
        }
    }
    fallback.to_string()
}

pub fn run_command(mpv: MpvHandle, args: &[&str]) -> Result<(), String> {
    if mpv.is_null() || args.is_empty() {
        return Ok(());
    }
    let api = mpv_api()?;
    let c_args: Vec<CString> = args
        .iter()
        .map(|s| CString::new(*s).unwrap_or_else(|_| CString::new("").expect("empty")))
        .collect();
    let mut ptrs: Vec<*const c_char> = c_args.iter().map(|s| s.as_ptr()).collect();
    ptrs.push(ptr::null());
    let rc = unsafe { (api.command)(mpv, ptrs.as_ptr()) };
    if rc < 0 {
        Err(api.error_text(rc))
    } else {
        Ok(())
    }
}

pub fn shader_cache_dir() -> Option<String> {
    let base = std::env::var_os("LOCALAPPDATA")?;
    let dir = PathBuf::from(base).join("Nuvio").join("Cache").join("mpv-shaders");
    if std::fs::create_dir_all(&dir).is_ok() {
        Some(dir.to_string_lossy().into_owned())
    } else {
        None
    }
}

pub fn demuxer_cache_dir() -> Option<String> {
    let base = std::env::var_os("LOCALAPPDATA")?;
    let dir = PathBuf::from(base).join("Nuvio").join("Cache").join("mpv-demuxer");
    if std::fs::create_dir_all(&dir).is_ok() {
        Some(dir.to_string_lossy().into_owned())
    } else {
        None
    }
}

/// Best-effort removes orphaned temporary mpv demuxer cache files on startup/teardown.
pub fn cleanup_stale_demuxer_cache() {
    let Some(base) = std::env::var_os("LOCALAPPDATA") else {
        return;
    };
    let dir = PathBuf::from(base).join("Nuvio").join("Cache").join("mpv-demuxer");
    let Ok(entries) = std::fs::read_dir(&dir) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_file() {
            let _ = std::fs::remove_file(&path);
        } else if path.is_dir() {
            let _ = std::fs::remove_dir_all(&path);
        }
    }
}
