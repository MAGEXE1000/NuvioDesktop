use std::collections::HashMap;
use std::ffi::{c_char, c_int, c_void, CString};
use std::ptr;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{mpsc, Arc, Condvar, Mutex, Once, OnceLock, Weak};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::d3d_interop::D3d11WglInterop;

use crate::mpv::{
    get_property_f64, get_property_i64, get_property_string, mpv_api, set_property_string,
    MpvHandle, MpvOpenGlFbo, MpvOpenGlInitParams, MpvRenderContext, MpvRenderParam,
    MPV_RENDER_PARAM_API_TYPE, MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME, MPV_RENDER_PARAM_FLIP_Y,
    MPV_RENDER_PARAM_INVALID, MPV_RENDER_PARAM_OPENGL_FBO, MPV_RENDER_PARAM_OPENGL_INIT_PARAMS,
    MPV_RENDER_PARAM_SW_FORMAT, MPV_RENDER_PARAM_SW_POINTER, MPV_RENDER_PARAM_SW_SIZE,
    MPV_RENDER_PARAM_SW_STRIDE, MPV_RENDER_UPDATE_FRAME,
};
use crate::win32::{
    choose_pixel_format, module_instance, set_pixel_format, set_stretch_blt_mode, stretch_di_bits,
    to_wide_null, BitmapInfo, BitmapInfoHeader, CreateWindowExW, DefWindowProcW, DestroyWindow,
    GetClientRect, GetDC, GetProcAddress, Hdc, Hwnd, InvalidateRect, LoadLibraryA,
    PixelFormatDescriptor, Rect, RegisterClassExW, ReleaseDC, RgbQuad, WndClassExW, BI_RGB,
    CS_OWNDC, HALFTONE, PFD_DOUBLEBUFFER, PFD_DRAW_TO_WINDOW, PFD_MAIN_PLANE, PFD_SUPPORT_OPENGL,
    PFD_TYPE_RGBA, WS_POPUP,
};

const MAX_CAPTURE_WIDTH: i32 = 1920;
const MAX_CAPTURE_HEIGHT: i32 = 1080;
const MAX_ZEROCOPY_CAPTURE_WIDTH: i32 = 3840;
const MAX_ZEROCOPY_CAPTURE_HEIGHT: i32 = 2160;
const MIN_CAPTURE_SIDE: i32 = 16;
const DEFAULT_COMPOSE_CAPTURE_WIDTH: i32 = 1280;
const DEFAULT_COMPOSE_CAPTURE_HEIGHT: i32 = 720;

const WGL_DUMMY_CLASS: &str = "NuvioCaptureRenderDummyGl";

const GL_NO_ERROR: u32 = 0;
const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE0: u32 = 0x84C0;
const GL_RGBA8: c_int = 0x8058;
const GL_RGBA: u32 = 0x1908;
const GL_BGRA: u32 = 0x80E1;
const GL_UNSIGNED_BYTE: u32 = 0x1401;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_LINEAR: c_int = 0x2601;
const GL_FRAMEBUFFER: u32 = 0x8D40;
const GL_COLOR_ATTACHMENT0: u32 = 0x8CE0;
const GL_FRAMEBUFFER_COMPLETE: u32 = 0x8CD5;
const GL_PIXEL_PACK_BUFFER: u32 = 0x88EB;
const GL_PIXEL_UNPACK_BUFFER: u32 = 0x88EC;
const GL_STREAM_READ: u32 = 0x88E1;
const GL_MAP_READ_BIT: u32 = 0x0001;
const GL_UNPACK_ROW_LENGTH: u32 = 0x0CF2;
const GL_UNPACK_ALIGNMENT: u32 = 0x0CF5;
const GL_PACK_ROW_LENGTH: u32 = 0x0D02;
const GL_PACK_SKIP_ROWS: u32 = 0x0D03;
const GL_PACK_SKIP_PIXELS: u32 = 0x0D04;
const GL_PACK_ALIGNMENT: u32 = 0x0D05;

type Hglrc = *mut c_void;
type HModule = *mut c_void;

type WglCreateContextFn = unsafe extern "system" fn(Hdc) -> Hglrc;
type WglMakeCurrentFn = unsafe extern "system" fn(Hdc, Hglrc) -> i32;
type WglDeleteContextFn = unsafe extern "system" fn(Hglrc) -> i32;
type WglGetProcAddressFn = unsafe extern "system" fn(*const c_char) -> *mut c_void;

type GlGenFramebuffersFn = unsafe extern "system" fn(c_int, *mut u32);
type GlBindFramebufferFn = unsafe extern "system" fn(u32, u32);
type GlFramebufferTexture2DFn = unsafe extern "system" fn(u32, u32, u32, u32, c_int);
type GlCheckFramebufferStatusFn = unsafe extern "system" fn(u32) -> u32;
type GlDeleteFramebuffersFn = unsafe extern "system" fn(c_int, *const u32);
type GlGenTexturesFn = unsafe extern "system" fn(c_int, *mut u32);
type GlBindTextureFn = unsafe extern "system" fn(u32, u32);
type GlTexImage2DFn =
    unsafe extern "system" fn(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
type GlTexParameteriFn = unsafe extern "system" fn(u32, u32, c_int);
type GlDeleteTexturesFn = unsafe extern "system" fn(c_int, *const u32);
type GlReadPixelsFn =
    unsafe extern "system" fn(c_int, c_int, c_int, c_int, u32, u32, *mut c_void);
type GlFlushFn = unsafe extern "system" fn();
type GlBindBufferFn = unsafe extern "system" fn(u32, u32);
type GlGenBuffersFn = unsafe extern "system" fn(c_int, *mut u32);
type GlDeleteBuffersFn = unsafe extern "system" fn(c_int, *const u32);
type GlBufferDataFn = unsafe extern "system" fn(u32, isize, *const c_void, u32);
type GlMapBufferRangeFn = unsafe extern "system" fn(u32, isize, isize, u32) -> *mut c_void;
type GlUnmapBufferFn = unsafe extern "system" fn(u32) -> u8;
type GlActiveTextureFn = unsafe extern "system" fn(u32);
type GlPixelStoreiFn = unsafe extern "system" fn(u32, c_int);
type GlReadBufferFn = unsafe extern "system" fn(u32);
type GlGetErrorFn = unsafe extern "system" fn() -> u32;

#[derive(Default)]
struct FrameBuffer {
    width: i32,
    height: i32,
    pixels: Vec<u8>,
    has_frame: bool,
    seq: u64,
}

#[derive(Default, Copy, Clone)]
pub struct SharedGpuFrameMeta {
    pub seq: u64,
    pub slot_idx: i32,
    pub width: i32,
    pub height: i32,
    pub generation: u64,
    pub nt_handle: usize,
}

struct ScreenshotRequest {
    include_subtitles: bool,
    reply: mpsc::SyncSender<Option<(i32, i32, Vec<u8>)>>,
}

pub struct CaptureRenderShared {
    front_frame: Mutex<FrameBuffer>,
    gpu_frame: Mutex<SharedGpuFrameMeta>,
    screenshot_req: Mutex<Option<ScreenshotRequest>>,
    desired_size: AtomicU64,
    next_seq_alloc: AtomicU64,
    frame_seq: AtomicU64,
    gpu_frame_seq: AtomicU64,
    compose_mode: AtomicBool,
    d3d12_adapter_ptr: AtomicUsize,
    zero_copy_requested: AtomicBool,
    zero_copy_active: AtomicBool,
    zero_copy_failed: AtomicBool,
    opengl_active: AtomicBool,
    wake_signal: Arc<(Mutex<bool>, Condvar)>,
    frame_ready: (Mutex<u64>, Condvar),
    stopping: AtomicBool,
}

impl CaptureRenderShared {
    fn new(initial_w: i32, initial_h: i32, compose_mode: bool) -> Arc<Self> {
        let packed = pack_size(initial_w, initial_h);
        Arc::new(Self {
            front_frame: Mutex::new(FrameBuffer::default()),
            gpu_frame: Mutex::new(SharedGpuFrameMeta::default()),
            screenshot_req: Mutex::new(None),
            desired_size: AtomicU64::new(packed),
            next_seq_alloc: AtomicU64::new(0),
            frame_seq: AtomicU64::new(0),
            gpu_frame_seq: AtomicU64::new(0),
            compose_mode: AtomicBool::new(compose_mode),
            d3d12_adapter_ptr: AtomicUsize::new(0),
            zero_copy_requested: AtomicBool::new(false),
            zero_copy_active: AtomicBool::new(false),
            zero_copy_failed: AtomicBool::new(false),
            opengl_active: AtomicBool::new(false),
            wake_signal: Arc::new((Mutex::new(true), Condvar::new())),
            frame_ready: (Mutex::new(0), Condvar::new()),
            stopping: AtomicBool::new(false),
        })
    }

    fn alloc_seq(&self) -> u64 {
        self.next_seq_alloc.fetch_add(1, Ordering::Relaxed) + 1
    }

    fn current_active_seq(&self) -> u64 {
        if self.zero_copy_active.load(Ordering::Acquire) {
            self.gpu_frame_seq.load(Ordering::Acquire)
        } else {
            self.frame_seq.load(Ordering::Acquire)
        }
    }

    pub fn wait_for_frame(&self, last_seq: u64, timeout_ms: i32) -> u64 {
        let cur = self.current_active_seq();
        if self.stopping.load(Ordering::Acquire) || (cur != 0 && cur != last_seq) {
            return cur;
        }
        let wait_dur = Duration::from_millis(timeout_ms.clamp(1, 500) as u64);
        let (m, cv) = &self.frame_ready;
        if let Ok(mut guard) = m.lock() {
            let deadline = std::time::Instant::now() + wait_dur;
            loop {
                let latest = self.current_active_seq();
                if self.stopping.load(Ordering::Acquire) || (latest != 0 && latest != last_seq) {
                    return latest;
                }
                let now = std::time::Instant::now();
                if now >= deadline {
                    return latest;
                }
                match cv.wait_timeout(guard, deadline - now) {
                    Ok((next_guard, res)) => {
                        guard = next_guard;
                        if res.timed_out() {
                            return self.current_active_seq();
                        }
                    }
                    Err(_) => return self.current_active_seq(),
                }
            }
        }
        self.current_active_seq()
    }

    fn signal_frame_ready(&self, seq: u64) {
        let (m, cv) = &self.frame_ready;
        if let Ok(mut ready_seq) = m.lock() {
            *ready_seq = seq;
            cv.notify_all();
        }
    }

    fn signal_wake(&self) {
        let (m, cv) = &*self.wake_signal;
        if let Ok(mut dirty) = m.lock() {
            *dirty = true;
            cv.notify_all();
        }
    }

    fn set_desired_size(&self, w: i32, h: i32) {
        let packed = pack_size(w, h);
        if self.desired_size.swap(packed, Ordering::SeqCst) != packed {
            self.signal_wake();
        }
    }
}

fn pack_size(w: i32, h: i32) -> u64 {
    let sw = w.max(MIN_CAPTURE_SIDE) as u32 as u64;
    let sh = h.max(MIN_CAPTURE_SIDE) as u32 as u64;
    (sw << 32) | sh
}

fn unpack_size(packed: u64) -> (i32, i32) {
    let w = (packed >> 32) as u32 as i32;
    let h = (packed & 0xFFFF_FFFF) as u32 as i32;
    (w.max(MIN_CAPTURE_SIDE), h.max(MIN_CAPTURE_SIDE))
}

/// Computes bounded capture-render dimensions preserving aspect ratio and even stride alignment.
pub fn compute_capture_render_size(
    client_w: i32,
    client_h: i32,
    max_w: i32,
    max_h: i32,
) -> (i32, i32) {
    let w = client_w.max(MIN_CAPTURE_SIDE) as f64;
    let h = client_h.max(MIN_CAPTURE_SIDE) as f64;
    let scale = (max_w.max(MIN_CAPTURE_SIDE) as f64 / w)
        .min(max_h.max(MIN_CAPTURE_SIDE) as f64 / h)
        .min(1.0);
    let rw = (((w * scale).round() as i32) & !1).clamp(MIN_CAPTURE_SIDE, max_w.max(MIN_CAPTURE_SIDE));
    let rh = (((h * scale).round() as i32) & !1).clamp(MIN_CAPTURE_SIDE, max_h.max(MIN_CAPTURE_SIDE));
    (rw, rh)
}

pub(crate) fn compute_source_bounded_capture_cap(
    video_w: i32,
    video_h: i32,
    zero_copy: bool,
) -> (i32, i32) {
    if !zero_copy {
        return (MAX_CAPTURE_WIDTH, MAX_CAPTURE_HEIGHT);
    }
    if video_w > 0 && video_h > 0 && video_w <= MAX_CAPTURE_WIDTH && video_h <= MAX_CAPTURE_HEIGHT {
        return (MAX_CAPTURE_WIDTH, MAX_CAPTURE_HEIGHT);
    }
    (MAX_ZEROCOPY_CAPTURE_WIDTH, MAX_ZEROCOPY_CAPTURE_HEIGHT)
}

/// Shrinks the capture target rectangle to match the video's display aspect ratio when
/// letterboxing/pillarboxing is active (`keep_aspect` && `panscan < 0.01`), so OpenGL and
/// D3D11 textures contain only active movie pixels and never empty sidebars.
pub fn compute_aspect_fitted_render_size(
    viewport_w: i32,
    viewport_h: i32,
    video_aspect: f64,
    keep_aspect: bool,
    panscan: f64,
) -> (i32, i32) {
    let vw = viewport_w.max(MIN_CAPTURE_SIDE);
    let vh = viewport_h.max(MIN_CAPTURE_SIDE);
    if !keep_aspect
        || panscan >= 0.01
        || !video_aspect.is_finite()
        || video_aspect <= 0.1
        || video_aspect >= 10.0
    {
        return (vw, vh);
    }
    let viewport_aspect = vw as f64 / vh as f64;
    if (video_aspect - viewport_aspect).abs() < 0.01 {
        return (vw, vh);
    }
    if video_aspect < viewport_aspect {
        let fit_w = (((vh as f64) * video_aspect).round() as i32 & !1).clamp(MIN_CAPTURE_SIDE, vw);
        (fit_w, vh)
    } else {
        let fit_h = (((vw as f64) / video_aspect).round() as i32 & !1).clamp(MIN_CAPTURE_SIDE, vh);
        (vw, fit_h)
    }
}

static CONTAINER_REGISTRY: OnceLock<Mutex<HashMap<usize, Arc<CaptureRenderShared>>>> =
    OnceLock::new();

fn registry() -> &'static Mutex<HashMap<usize, Arc<CaptureRenderShared>>> {
    CONTAINER_REGISTRY.get_or_init(|| Mutex::new(HashMap::new()))
}

fn get_registered(hwnd: Hwnd) -> Option<Arc<CaptureRenderShared>> {
    if hwnd.is_null() {
        return None;
    }
    registry()
        .lock()
        .ok()
        .and_then(|map| map.get(&(hwnd as usize)).cloned())
}

pub fn is_container_registered(hwnd: Hwnd) -> bool {
    get_registered(hwnd).is_some()
}

pub fn container_has_frame(hwnd: Hwnd) -> bool {
    let Some(shared) = get_registered(hwnd) else {
        return false;
    };
    shared
        .front_frame
        .lock()
        .map(|f| f.has_frame)
        .unwrap_or(false)
}

pub fn notify_container_resized(hwnd: Hwnd, width: i32, height: i32) {
    if let Some(shared) = get_registered(hwnd) {
        shared.set_desired_size(width, height);
    }
}

pub fn unregister_container(hwnd: Hwnd) {
    if hwnd.is_null() {
        return;
    }
    if let Ok(mut map) = registry().lock() {
        map.remove(&(hwnd as usize));
    }
}

pub unsafe fn paint_container_to_hdc(hwnd: Hwnd, hdc: Hdc) -> bool {
    if hwnd.is_null() || hdc.is_null() {
        return false;
    }
    let Some(shared) = get_registered(hwnd) else {
        return false;
    };
    let Ok(frame) = shared.front_frame.lock() else {
        return false;
    };
    if !frame.has_frame
        || frame.width <= 0
        || frame.height <= 0
        || frame.pixels.len() != (frame.width * frame.height * 4) as usize
    {
        return false;
    }
    let mut rc = Rect::default();
    if GetClientRect(hwnd, &mut rc) == 0 {
        return false;
    }
    let dst_w = (rc.right - rc.left).max(1);
    let dst_h = (rc.bottom - rc.top).max(1);
    if dst_w != frame.width || dst_h != frame.height {
        set_stretch_blt_mode(hdc, HALFTONE);
    }
    let bmi = BitmapInfo {
        bmi_header: BitmapInfoHeader {
            bi_size: std::mem::size_of::<BitmapInfoHeader>() as u32,
            bi_width: frame.width,
            bi_height: -frame.height, // top-down DIB matching glReadPixels(FLIP_Y=0) and sw bgr0
            bi_planes: 1,
            bi_bit_count: 32,
            bi_compression: BI_RGB,
            bi_size_image: 0,
            bi_x_pels_per_meter: 0,
            bi_y_pels_per_meter: 0,
            bi_clr_used: 0,
            bi_clr_important: 0,
        },
        bmi_colors: [RgbQuad {
            rgb_blue: 0,
            rgb_green: 0,
            rgb_red: 0,
            rgb_reserved: 0,
        }],
    };
    stretch_di_bits(
        hdc,
        0,
        0,
        dst_w,
        dst_h,
        0,
        0,
        frame.width,
        frame.height,
        frame.pixels.as_ptr().cast(),
        &bmi,
    ) > 0
}

unsafe extern "C" fn mpv_render_wake_cb(ctx: *mut c_void) {
    if ctx.is_null() {
        return;
    }
    let weak = &*(ctx as *const Weak<(Mutex<bool>, Condvar)>);
    if let Some(signal) = weak.upgrade() {
        let (m, cv) = &*signal;
        if let Ok(mut dirty) = m.lock() {
            *dirty = true;
            cv.notify_all();
        }
    }
}

unsafe extern "system" fn dummy_gl_wnd_proc(
    hwnd: Hwnd,
    msg: u32,
    w_param: usize,
    l_param: isize,
) -> isize {
    DefWindowProcW(hwnd, msg, w_param, l_param)
}

static DUMMY_GL_ONCE: Once = Once::new();

fn register_dummy_gl_class() {
    DUMMY_GL_ONCE.call_once(|| {
        let cls = to_wide_null(WGL_DUMMY_CLASS);
        let mut wc = WndClassExW {
            cb_size: std::mem::size_of::<WndClassExW>() as u32,
            style: CS_OWNDC,
            lpfn_wnd_proc: dummy_gl_wnd_proc,
            cb_cls_extra: 0,
            cb_wnd_extra: 0,
            h_instance: module_instance(),
            h_icon: ptr::null_mut(),
            h_cursor: ptr::null_mut(),
            hbr_background: ptr::null_mut(),
            lpsz_menu_name: ptr::null(),
            lpsz_class_name: cls.as_ptr(),
            h_icon_sm: ptr::null_mut(),
        };
        unsafe {
            RegisterClassExW(&mut wc as *mut WndClassExW);
        }
    });
}

struct GlProcCtx {
    gl32: HModule,
    wgl_get_proc: WglGetProcAddressFn,
}

unsafe extern "C" fn get_gl_proc(ctx: *mut c_void, name: *const c_char) -> *mut c_void {
    if ctx.is_null() || name.is_null() {
        return ptr::null_mut();
    }
    let proc_ctx = &*(ctx as *const GlProcCtx);
    let p = (proc_ctx.wgl_get_proc)(name);
    let val = p as isize;
    if val != 0 && val != 1 && val != 2 && val != 3 && val != -1 {
        return p;
    }
    GetProcAddress(proc_ctx.gl32, name as *const u8) as *mut c_void
}

struct OffscreenGl {
    dummy_hwnd: Hwnd,
    dummy_dc: Hdc,
    hglrc: Hglrc,
    wgl_make_current: WglMakeCurrentFn,
    wgl_delete_context: WglDeleteContextFn,
    gl_gen_fb: GlGenFramebuffersFn,
    gl_bind_fb: GlBindFramebufferFn,
    gl_fb_tex: GlFramebufferTexture2DFn,
    gl_check_fb: GlCheckFramebufferStatusFn,
    gl_del_fb: GlDeleteFramebuffersFn,
    gl_gen_tex: GlGenTexturesFn,
    gl_bind_tex: GlBindTextureFn,
    gl_tex_img: GlTexImage2DFn,
    gl_tex_param: GlTexParameteriFn,
    gl_del_tex: GlDeleteTexturesFn,
    gl_read_pixels: GlReadPixelsFn,
    gl_flush: Option<GlFlushFn>,
    gl_bind_buffer: Option<GlBindBufferFn>,
    gl_gen_buffers: Option<GlGenBuffersFn>,
    gl_delete_buffers: Option<GlDeleteBuffersFn>,
    gl_buffer_data: Option<GlBufferDataFn>,
    gl_map_buffer_range: Option<GlMapBufferRangeFn>,
    gl_unmap_buffer: Option<GlUnmapBufferFn>,
    gl_active_texture: Option<GlActiveTextureFn>,
    gl_pixel_storei: Option<GlPixelStoreiFn>,
    gl_read_buffer: Option<GlReadBufferFn>,
    gl_get_error: Option<GlGetErrorFn>,
    fbo: u32,
    tex: u32,
    fbo_w: i32,
    fbo_h: i32,
    pbos: [u32; 2],
    pbo_size: usize,
    pbo_write_idx: usize,
    pbo_primed: bool,
    pbo_pending_flush: bool,
    d3d_interop: Option<D3d11WglInterop>,
    _proc_ctx: Box<GlProcCtx>,
}

impl OffscreenGl {
    unsafe fn create() -> Result<(Self, *mut c_void), String> {
        register_dummy_gl_class();
        let cls = to_wide_null(WGL_DUMMY_CLASS);
        let empty = to_wide_null("");
        let dummy_hwnd = CreateWindowExW(
            0,
            cls.as_ptr(),
            empty.as_ptr(),
            WS_POPUP as u32,
            0,
            0,
            16,
            16,
            ptr::null_mut(),
            ptr::null_mut(),
            module_instance(),
            ptr::null_mut(),
        );
        if dummy_hwnd.is_null() {
            return Err("dummy WGL window creation failed".to_string());
        }
        let dummy_dc = GetDC(dummy_hwnd);
        if dummy_dc.is_null() {
            DestroyWindow(dummy_hwnd);
            return Err("GetDC for dummy WGL window failed".to_string());
        }
        let pfd = PixelFormatDescriptor {
            n_size: std::mem::size_of::<PixelFormatDescriptor>() as u16,
            n_version: 1,
            dw_flags: PFD_DRAW_TO_WINDOW | PFD_SUPPORT_OPENGL | PFD_DOUBLEBUFFER,
            i_pixel_type: PFD_TYPE_RGBA,
            c_color_bits: 32,
            c_red_bits: 0,
            c_red_shift: 0,
            c_green_bits: 0,
            c_green_shift: 0,
            c_blue_bits: 0,
            c_blue_shift: 0,
            c_alpha_bits: 8,
            c_alpha_shift: 0,
            c_accum_bits: 0,
            c_accum_red_bits: 0,
            c_accum_green_bits: 0,
            c_accum_blue_bits: 0,
            c_accum_alpha_bits: 0,
            c_depth_bits: 0,
            c_stencil_bits: 0,
            c_aux_buffers: 0,
            i_layer_type: PFD_MAIN_PLANE,
            b_reserved: 0,
            dw_layer_mask: 0,
            dw_visible_mask: 0,
            dw_damage_mask: 0,
        };
        let pf = choose_pixel_format(dummy_dc, &pfd);
        if pf == 0 || set_pixel_format(dummy_dc, pf, &pfd) == 0 {
            ReleaseDC(dummy_hwnd, dummy_dc);
            DestroyWindow(dummy_hwnd);
            return Err("SetPixelFormat failed for offscreen WGL".to_string());
        }

        let gl32 = LoadLibraryA(b"opengl32.dll\0".as_ptr());
        if gl32.is_null() {
            ReleaseDC(dummy_hwnd, dummy_dc);
            DestroyWindow(dummy_hwnd);
            return Err("LoadLibraryA(opengl32.dll) failed".to_string());
        }
        let wgl_create_p = GetProcAddress(gl32, b"wglCreateContext\0".as_ptr());
        let wgl_make_p = GetProcAddress(gl32, b"wglMakeCurrent\0".as_ptr());
        let wgl_del_p = GetProcAddress(gl32, b"wglDeleteContext\0".as_ptr());
        let wgl_get_p = GetProcAddress(gl32, b"wglGetProcAddress\0".as_ptr());
        if wgl_create_p.is_null()
            || wgl_make_p.is_null()
            || wgl_del_p.is_null()
            || wgl_get_p.is_null()
        {
            ReleaseDC(dummy_hwnd, dummy_dc);
            DestroyWindow(dummy_hwnd);
            return Err("Missing core WGL exports in opengl32.dll".to_string());
        }
        let wgl_create: WglCreateContextFn = std::mem::transmute(wgl_create_p);
        let wgl_make_current: WglMakeCurrentFn = std::mem::transmute(wgl_make_p);
        let wgl_delete_context: WglDeleteContextFn = std::mem::transmute(wgl_del_p);
        let wgl_get_proc: WglGetProcAddressFn = std::mem::transmute(wgl_get_p);

        let hglrc = wgl_create(dummy_dc);
        if hglrc.is_null() || wgl_make_current(dummy_dc, hglrc) == 0 {
            if !hglrc.is_null() {
                let _ = wgl_delete_context(hglrc);
            }
            ReleaseDC(dummy_hwnd, dummy_dc);
            DestroyWindow(dummy_hwnd);
            return Err("wglCreateContext/wglMakeCurrent failed".to_string());
        }

        let mut proc_ctx = Box::new(GlProcCtx { gl32, wgl_get_proc });
        let proc_ctx_ptr: *mut c_void = (&mut *proc_ctx as *mut GlProcCtx).cast();

        macro_rules! load_gl {
            ($name:literal, $ty:ty) => {{
                let p = get_gl_proc(proc_ctx_ptr, concat!($name, "\0").as_ptr().cast());
                if p.is_null() {
                    let _ = wgl_make_current(ptr::null_mut(), ptr::null_mut());
                    let _ = wgl_delete_context(hglrc);
                    ReleaseDC(dummy_hwnd, dummy_dc);
                    DestroyWindow(dummy_hwnd);
                    return Err(format!("Missing OpenGL proc {}", $name));
                }
                std::mem::transmute::<*mut c_void, $ty>(p)
            }};
        }
        macro_rules! opt_gl {
            ($name:literal, $ty:ty) => {{
                let p = get_gl_proc(proc_ctx_ptr, concat!($name, "\0").as_ptr().cast());
                if p.is_null() {
                    None
                } else {
                    Some(std::mem::transmute::<*mut c_void, $ty>(p))
                }
            }};
        }

        let state = Self {
            dummy_hwnd,
            dummy_dc,
            hglrc,
            wgl_make_current,
            wgl_delete_context,
            gl_gen_fb: load_gl!("glGenFramebuffers", GlGenFramebuffersFn),
            gl_bind_fb: load_gl!("glBindFramebuffer", GlBindFramebufferFn),
            gl_fb_tex: load_gl!("glFramebufferTexture2D", GlFramebufferTexture2DFn),
            gl_check_fb: load_gl!("glCheckFramebufferStatus", GlCheckFramebufferStatusFn),
            gl_del_fb: load_gl!("glDeleteFramebuffers", GlDeleteFramebuffersFn),
            gl_gen_tex: load_gl!("glGenTextures", GlGenTexturesFn),
            gl_bind_tex: load_gl!("glBindTexture", GlBindTextureFn),
            gl_tex_img: load_gl!("glTexImage2D", GlTexImage2DFn),
            gl_tex_param: load_gl!("glTexParameteri", GlTexParameteriFn),
            gl_del_tex: load_gl!("glDeleteTextures", GlDeleteTexturesFn),
            gl_read_pixels: load_gl!("glReadPixels", GlReadPixelsFn),
            gl_flush: opt_gl!("glFlush", GlFlushFn),
            gl_bind_buffer: opt_gl!("glBindBuffer", GlBindBufferFn),
            gl_gen_buffers: opt_gl!("glGenBuffers", GlGenBuffersFn),
            gl_delete_buffers: opt_gl!("glDeleteBuffers", GlDeleteBuffersFn),
            gl_buffer_data: opt_gl!("glBufferData", GlBufferDataFn),
            gl_map_buffer_range: opt_gl!("glMapBufferRange", GlMapBufferRangeFn),
            gl_unmap_buffer: opt_gl!("glUnmapBuffer", GlUnmapBufferFn),
            gl_active_texture: opt_gl!("glActiveTexture", GlActiveTextureFn),
            gl_pixel_storei: opt_gl!("glPixelStorei", GlPixelStoreiFn),
            gl_read_buffer: opt_gl!("glReadBuffer", GlReadBufferFn),
            gl_get_error: opt_gl!("glGetError", GlGetErrorFn),
            fbo: 0,
            tex: 0,
            fbo_w: 0,
            fbo_h: 0,
            pbos: [0, 0],
            pbo_size: 0,
            pbo_write_idx: 0,
            pbo_primed: false,
            pbo_pending_flush: false,
            d3d_interop: None,
            _proc_ctx: proc_ctx,
        };
        Ok((state, proc_ctx_ptr))
    }

    unsafe fn ensure_fbo(&mut self, w: i32, h: i32) -> Result<u32, String> {
        if self.fbo != 0 && self.fbo_w == w && self.fbo_h == h {
            return Ok(self.fbo);
        }
        if let Some(active_tex) = self.gl_active_texture {
            active_tex(GL_TEXTURE0);
        }
        if let Some(bind_buf) = self.gl_bind_buffer {
            bind_buf(GL_PIXEL_UNPACK_BUFFER, 0);
        }
        if let Some(pixel_store) = self.gl_pixel_storei {
            pixel_store(GL_UNPACK_ALIGNMENT, 4);
            pixel_store(GL_UNPACK_ROW_LENGTH, 0);
        }
        if self.tex == 0 {
            (self.gl_gen_tex)(1, &mut self.tex);
            (self.gl_bind_tex)(GL_TEXTURE_2D, self.tex);
            (self.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            (self.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        } else {
            (self.gl_bind_tex)(GL_TEXTURE_2D, self.tex);
        }
        (self.gl_tex_img)(
            GL_TEXTURE_2D,
            0,
            GL_RGBA8,
            w,
            h,
            0,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            ptr::null(),
        );
        if self.fbo == 0 {
            (self.gl_gen_fb)(1, &mut self.fbo);
        }
        (self.gl_bind_fb)(GL_FRAMEBUFFER, self.fbo);
        (self.gl_fb_tex)(
            GL_FRAMEBUFFER,
            GL_COLOR_ATTACHMENT0,
            GL_TEXTURE_2D,
            self.tex,
            0,
        );
        if (self.gl_check_fb)(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE {
            return Err("OpenGL FBO incomplete".to_string());
        }
        self.fbo_w = w;
        self.fbo_h = h;
        Ok(self.fbo)
    }

    unsafe fn read_bgra(&mut self, fbo: u32, w: i32, h: i32, out_pixels: &mut Vec<u8>) -> bool {
        let needed = (w * h * 4) as usize;
        if out_pixels.len() != needed {
            out_pixels.resize(needed, 0);
        }
        if let Some(get_err) = self.gl_get_error {
            for _ in 0..8 {
                if get_err() == GL_NO_ERROR {
                    break;
                }
            }
        }
        (self.gl_bind_fb)(GL_FRAMEBUFFER, fbo);
        if let Some(read_buf) = self.gl_read_buffer {
            read_buf(GL_COLOR_ATTACHMENT0);
        }
        if let Some(pixel_store) = self.gl_pixel_storei {
            pixel_store(GL_PACK_ALIGNMENT, 4);
            pixel_store(GL_PACK_ROW_LENGTH, 0);
            pixel_store(GL_PACK_SKIP_PIXELS, 0);
            pixel_store(GL_PACK_SKIP_ROWS, 0);
        }

        if let (
            Some(bind_buf),
            Some(gen_bufs),
            Some(buf_data),
            Some(map_range),
            Some(unmap_buf),
        ) = (
            self.gl_bind_buffer,
            self.gl_gen_buffers,
            self.gl_buffer_data,
            self.gl_map_buffer_range,
            self.gl_unmap_buffer,
        ) {
            if self.pbos[0] == 0 {
                gen_bufs(2, self.pbos.as_mut_ptr());
            }
            if self.pbos[0] != 0 && self.pbos[1] != 0 {
                if self.pbo_size != needed {
                    for &pbo in &self.pbos {
                        bind_buf(GL_PIXEL_PACK_BUFFER, pbo);
                        buf_data(GL_PIXEL_PACK_BUFFER, needed as isize, ptr::null(), GL_STREAM_READ);
                    }
                    self.pbo_size = needed;
                    self.pbo_primed = false;
                    self.pbo_write_idx = 0;
                    self.pbo_pending_flush = false;
                }

                let write_idx = self.pbo_write_idx;
                bind_buf(GL_PIXEL_PACK_BUFFER, self.pbos[write_idx]);
                (self.gl_read_pixels)(0, 0, w, h, GL_BGRA, GL_UNSIGNED_BYTE, ptr::null_mut());
                if let Some(flush_fn) = self.gl_flush {
                    flush_fn();
                }

                let read_idx = if self.pbo_primed {
                    1 - write_idx
                } else {
                    write_idx
                };
                bind_buf(GL_PIXEL_PACK_BUFFER, self.pbos[read_idx]);
                let mapped = map_range(GL_PIXEL_PACK_BUFFER, 0, needed as isize, GL_MAP_READ_BIT);
                let mut copied = false;
                if !mapped.is_null() {
                    ptr::copy_nonoverlapping(mapped.cast::<u8>(), out_pixels.as_mut_ptr(), needed);
                    unmap_buf(GL_PIXEL_PACK_BUFFER);
                    copied = true;
                }
                bind_buf(GL_PIXEL_PACK_BUFFER, 0);

                if self.pbo_primed {
                    self.pbo_write_idx = 1 - write_idx;
                    self.pbo_pending_flush = true;
                } else {
                    self.pbo_primed = true;
                    self.pbo_write_idx = 1;
                    self.pbo_pending_flush = false;
                }

                let gl_ok = match self.gl_get_error {
                    Some(get_err) => get_err() == GL_NO_ERROR,
                    None => true,
                };
                if copied && gl_ok {
                    return true;
                }
            }
        }

        if let Some(bind_buf) = self.gl_bind_buffer {
            bind_buf(GL_PIXEL_PACK_BUFFER, 0);
        }
        (self.gl_read_pixels)(
            0,
            0,
            w,
            h,
            GL_BGRA,
            GL_UNSIGNED_BYTE,
            out_pixels.as_mut_ptr().cast(),
        );
        self.pbo_pending_flush = false;
        match self.gl_get_error {
            Some(get_err) => get_err() == GL_NO_ERROR,
            None => true,
        }
    }

    unsafe fn flush_pending_pbo(&mut self, w: i32, h: i32, out_pixels: &mut Vec<u8>) -> bool {
        if !self.pbo_pending_flush || !self.pbo_primed {
            return false;
        }
        self.pbo_pending_flush = false;
        let needed = (w * h * 4) as usize;
        if self.pbo_size != needed || self.pbos[0] == 0 || self.pbos[1] == 0 {
            return false;
        }
        let (Some(bind_buf), Some(map_range), Some(unmap_buf)) = (
            self.gl_bind_buffer,
            self.gl_map_buffer_range,
            self.gl_unmap_buffer,
        ) else {
            return false;
        };
        if out_pixels.len() != needed {
            out_pixels.resize(needed, 0);
        }
        let latest_idx = 1 - self.pbo_write_idx;
        let _ = (self.wgl_make_current)(self.dummy_dc, self.hglrc);
        bind_buf(GL_PIXEL_PACK_BUFFER, self.pbos[latest_idx]);
        let mapped = map_range(GL_PIXEL_PACK_BUFFER, 0, needed as isize, GL_MAP_READ_BIT);
        let mut copied = false;
        if !mapped.is_null() {
            ptr::copy_nonoverlapping(mapped.cast::<u8>(), out_pixels.as_mut_ptr(), needed);
            unmap_buf(GL_PIXEL_PACK_BUFFER);
            copied = true;
        }
        bind_buf(GL_PIXEL_PACK_BUFFER, 0);
        // After flushing, advance pbo_primed cleanly so next new frame updates synchronously first
        // or re-primes without duplicating the same frame twice.
        self.pbo_primed = false;
        copied
    }

    unsafe fn render_screenshot_bgra(
        &self,
        w: i32,
        h: i32,
        render_fn: impl FnOnce(u32) -> bool,
    ) -> Option<Vec<u8>> {
        if w <= 0 || h <= 0 {
            return None;
        }
        if let Some(active_tex) = self.gl_active_texture {
            active_tex(GL_TEXTURE0);
        }
        if let Some(bind_buf) = self.gl_bind_buffer {
            bind_buf(GL_PIXEL_UNPACK_BUFFER, 0);
        }
        if let Some(pixel_store) = self.gl_pixel_storei {
            pixel_store(GL_UNPACK_ALIGNMENT, 4);
            pixel_store(GL_UNPACK_ROW_LENGTH, 0);
        }
        let mut shot_tex: u32 = 0;
        let mut shot_fbo: u32 = 0;
        (self.gl_gen_tex)(1, &mut shot_tex);
        (self.gl_gen_fb)(1, &mut shot_fbo);
        if shot_tex == 0 || shot_fbo == 0 {
            if shot_fbo != 0 {
                (self.gl_del_fb)(1, &shot_fbo);
            }
            if shot_tex != 0 {
                (self.gl_del_tex)(1, &shot_tex);
            }
            return None;
        }
        (self.gl_bind_tex)(GL_TEXTURE_2D, shot_tex);
        (self.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        (self.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        (self.gl_tex_img)(
            GL_TEXTURE_2D,
            0,
            GL_RGBA8,
            w,
            h,
            0,
            GL_RGBA,
            GL_UNSIGNED_BYTE,
            ptr::null(),
        );
        (self.gl_bind_fb)(GL_FRAMEBUFFER, shot_fbo);
        (self.gl_fb_tex)(
            GL_FRAMEBUFFER,
            GL_COLOR_ATTACHMENT0,
            GL_TEXTURE_2D,
            shot_tex,
            0,
        );
        let result = if (self.gl_check_fb)(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
            && render_fn(shot_fbo)
        {
            (self.gl_bind_fb)(GL_FRAMEBUFFER, shot_fbo);
            if let Some(read_buf) = self.gl_read_buffer {
                read_buf(GL_COLOR_ATTACHMENT0);
            }
            if let Some(bind_buf) = self.gl_bind_buffer {
                bind_buf(GL_PIXEL_PACK_BUFFER, 0);
            }
            if let Some(pixel_store) = self.gl_pixel_storei {
                pixel_store(GL_PACK_ALIGNMENT, 4);
                pixel_store(GL_PACK_ROW_LENGTH, 0);
                pixel_store(GL_PACK_SKIP_PIXELS, 0);
                pixel_store(GL_PACK_SKIP_ROWS, 0);
            }
            let mut pixels = vec![0u8; (w * h * 4) as usize];
            (self.gl_read_pixels)(
                0,
                0,
                w,
                h,
                GL_BGRA,
                GL_UNSIGNED_BYTE,
                pixels.as_mut_ptr().cast(),
            );
            Some(pixels)
        } else {
            None
        };
        (self.gl_bind_fb)(GL_FRAMEBUFFER, 0);
        (self.gl_bind_tex)(GL_TEXTURE_2D, 0);
        (self.gl_del_fb)(1, &shot_fbo);
        (self.gl_del_tex)(1, &shot_tex);
        result
    }

    unsafe fn destroy(&mut self) {
        let _ = (self.wgl_make_current)(self.dummy_dc, self.hglrc);
        if let Some(ref mut interop) = self.d3d_interop {
            interop.destroy();
        }
        self.d3d_interop = None;
        if self.pbos[0] != 0 || self.pbos[1] != 0 {
            if let Some(del_bufs) = self.gl_delete_buffers {
                del_bufs(2, self.pbos.as_ptr());
            }
            self.pbos = [0, 0];
            self.pbo_size = 0;
            self.pbo_primed = false;
            self.pbo_pending_flush = false;
        }
        if self.fbo != 0 {
            (self.gl_del_fb)(1, &self.fbo);
            self.fbo = 0;
        }
        if self.tex != 0 {
            (self.gl_del_tex)(1, &self.tex);
            self.tex = 0;
        }
        let _ = (self.wgl_make_current)(ptr::null_mut(), ptr::null_mut());
        let _ = (self.wgl_delete_context)(self.hglrc);
        ReleaseDC(self.dummy_hwnd, self.dummy_dc);
        DestroyWindow(self.dummy_hwnd);
    }
}

enum RenderBackend {
    OpenGl(OffscreenGl),
    Software,
}

pub struct CaptureRenderWorker {
    cont_hwnd: usize,
    shared: Arc<CaptureRenderShared>,
    thread: Option<JoinHandle<()>>,
}

impl CaptureRenderWorker {
    pub fn start(
        mpv: MpvHandle,
        cont_hwnd: Hwnd,
        initial_compose_mode: bool,
    ) -> Result<Self, String> {
        if mpv.is_null() || cont_hwnd.is_null() {
            return Err("Cannot start capture renderer without valid mpv/hwnd".to_string());
        }
        let api = mpv_api()?;
        if api.render_context_create.is_none()
            || api.render_context_update.is_none()
            || api.render_context_render.is_none()
            || api.render_context_free.is_none()
        {
            return Err("libmpv-2.dll is missing mpv_render_context_* exports".to_string());
        }

        let mut rc = Rect::default();
        unsafe {
            GetClientRect(cont_hwnd, &mut rc);
        }
        let raw_w = rc.right - rc.left;
        let raw_h = rc.bottom - rc.top;
        let (init_w, init_h) = if initial_compose_mode && (raw_w < 32 || raw_h < 32) {
            (DEFAULT_COMPOSE_CAPTURE_WIDTH, DEFAULT_COMPOSE_CAPTURE_HEIGHT)
        } else {
            (raw_w, raw_h)
        };
        let shared = CaptureRenderShared::new(init_w, init_h, initial_compose_mode);
        if let Ok(mut map) = registry().lock() {
            map.insert(cont_hwnd as usize, Arc::clone(&shared));
        }

        let mpv_addr = mpv as usize;
        let cont_addr = cont_hwnd as usize;
        let shared_worker = Arc::clone(&shared);
        let init_done = Arc::new((Mutex::new(Option::<Result<(), String>>::None), Condvar::new()));
        let init_signal = Arc::clone(&init_done);

        let handle = thread::Builder::new()
            .name("nuvio-capture-render".to_string())
            .spawn(move || {
                Self::worker_main(mpv_addr, cont_addr, shared_worker, init_signal);
            })
            .map_err(|e| format!("Failed to spawn capture render thread: {e}"))?;

        let (m, cv) = &*init_done;
        let mut g = m.lock().map_err(|_| "Capture init lock poisoned".to_string())?;
        while g.is_none() {
            g = cv.wait(g).map_err(|_| "Capture init wait failed".to_string())?;
        }
        let res = g.take().unwrap_or(Err("Capture render init failed".to_string()));
        drop(g);
        if let Err(err) = res {
            shared.stopping.store(true, Ordering::SeqCst);
            shared.signal_wake();
            let _ = handle.join();
            unregister_container(cont_hwnd);
            return Err(err);
        }

        Ok(Self {
            cont_hwnd: cont_addr,
            shared,
            thread: Some(handle),
        })
    }

    pub fn shared_handle(&self) -> Arc<CaptureRenderShared> {
        Arc::clone(&self.shared)
    }

    pub fn notify_resized(&self, width: i32, height: i32) {
        self.shared.set_desired_size(width, height);
    }

    pub fn set_compose_mode(&self, enabled: bool) {
        self.shared.compose_mode.store(enabled, Ordering::Release);
        if !enabled {
            self.disable_zero_copy();
            unsafe {
                InvalidateRect(self.cont_hwnd as Hwnd, ptr::null(), 0);
            }
        } else {
            self.shared.signal_wake();
        }
    }

    pub fn enable_zero_copy(&self, dxgi_adapter_ptr: usize) -> bool {
        if self.shared.stopping.load(Ordering::Acquire) || self.shared.zero_copy_failed.load(Ordering::Acquire) {
            return false;
        }
        if !self.shared.compose_mode.load(Ordering::Acquire) {
            return false;
        }
        self.shared.d3d12_adapter_ptr.store(dxgi_adapter_ptr, Ordering::Release);
        self.shared.zero_copy_requested.store(true, Ordering::Release);
        self.shared.signal_wake();
        true
    }

    pub fn disable_zero_copy(&self) {
        self.shared.zero_copy_failed.store(true, Ordering::Release);
        self.shared.zero_copy_requested.store(false, Ordering::Release);
        self.shared.zero_copy_active.store(false, Ordering::Release);
        self.shared.signal_wake();
        let seq = self.shared.current_active_seq();
        self.shared.signal_frame_ready(seq);
    }

    pub fn is_zero_copy_active(&self) -> bool {
        self.shared.zero_copy_active.load(Ordering::Acquire)
            && !self.shared.zero_copy_failed.load(Ordering::Acquire)
    }

    pub fn capture_screenshot_bgra(&self, include_subtitles: bool) -> Option<(i32, i32, Vec<u8>)> {
        if self.shared.stopping.load(Ordering::Acquire) {
            return None;
        }
        let (tx, rx) = mpsc::sync_channel(1);
        if let Ok(mut slot) = self.shared.screenshot_req.lock() {
            *slot = Some(ScreenshotRequest {
                include_subtitles,
                reply: tx,
            });
        } else {
            return None;
        }
        self.shared.signal_wake();
        rx.recv_timeout(Duration::from_secs(3)).ok().flatten()
    }

    /// Returns:
    /// - `-1`: zero-copy mode is not active (caller should use PBO `copy_front_frame`)
    /// - `0`: no new frame since `last_seq`
    /// - `> 0`: new frame seq (metadata populated)
    pub fn get_zero_copy_frame(&self, last_seq: u64) -> (i64, SharedGpuFrameMeta) {
        if !self.is_zero_copy_active() {
            return (-1, SharedGpuFrameMeta::default());
        }
        let cur = self.shared.gpu_frame_seq.load(Ordering::Acquire);
        if cur == 0 || cur == last_seq {
            return (0, SharedGpuFrameMeta::default());
        }
        let Ok(gpu) = self.shared.gpu_frame.lock() else {
            return (0, SharedGpuFrameMeta::default());
        };
        if gpu.seq == 0 || gpu.nt_handle == 0 || gpu.width <= 0 || gpu.height <= 0 {
            return (0, SharedGpuFrameMeta::default());
        }
        if gpu.seq == last_seq {
            return (0, *gpu);
        }
        (gpu.seq as i64, *gpu)
    }

    /// Copies the newest rendered BGRA top-down frame into `dst_ptr`.
    /// Returns:
    /// - `0`: no new frame since `last_seq` (or no frame ready yet)
    /// - `-1`: caller buffer dimensions do not match `front.width x front.height` (`w` and `h` carry required dimensions)
    /// - `> 0`: new frame sequence number copied
    pub fn copy_front_frame(
        &self,
        last_seq: u64,
        dst_ptr: *mut u8,
        dst_w: i32,
        dst_h: i32,
    ) -> (i64, i32, i32, u64) {
        let cur = self.shared.frame_seq.load(Ordering::Acquire);
        if cur == 0 || cur == last_seq {
            return (0, 0, 0, cur);
        }
        let Ok(front) = self.shared.front_frame.lock() else {
            return (0, 0, 0, 0);
        };
        if !front.has_frame || front.width <= 0 || front.height <= 0 || front.seq == 0 {
            return (0, 0, 0, 0);
        }
        if front.seq == last_seq {
            return (0, front.width, front.height, front.seq);
        }
        let needed = (front.width as usize) * (front.height as usize) * 4;
        if front.pixels.len() != needed {
            return (0, 0, 0, 0);
        }
        if dst_ptr.is_null() || dst_w != front.width || dst_h != front.height {
            return (-1, front.width, front.height, front.seq);
        }
        let dst_cap = (dst_w as usize).saturating_mul(dst_h as usize).saturating_mul(4);
        if dst_cap < needed {
            return (-1, front.width, front.height, front.seq);
        }
        unsafe {
            ptr::copy_nonoverlapping(front.pixels.as_ptr(), dst_ptr, needed);
        }
        (front.seq as i64, front.width, front.height, front.seq)
    }

    pub fn stop_and_join(&mut self) {
        self.shared.stopping.store(true, Ordering::SeqCst);
        self.shared.signal_wake();
        self.shared.signal_frame_ready(self.shared.current_active_seq());
        if let Some(handle) = self.thread.take() {
            let _ = handle.join();
        }
        unregister_container(self.cont_hwnd as Hwnd);
    }

    fn worker_main(
        mpv_addr: usize,
        cont_addr: usize,
        shared: Arc<CaptureRenderShared>,
        init_signal: Arc<(Mutex<Option<Result<(), String>>>, Condvar)>,
    ) {
        struct MmcssGuard(*mut c_void);
        impl Drop for MmcssGuard {
            fn drop(&mut self) {
                unsafe {
                    crate::win32::revert_mmcss_thread(self.0);
                }
            }
        }
        unsafe {
            let _ = crate::win32::raise_current_thread_priority();
        }
        let _mmcss_guard = MmcssGuard(unsafe { crate::win32::register_mmcss_playback_thread() });
        let notify_init = |result: Result<(), String>| {
            let (m, cv) = &*init_signal;
            if let Ok(mut g) = m.lock() {
                *g = Some(result);
                cv.notify_all();
            }
        };

        let Ok(api) = mpv_api() else {
            notify_init(Err("libmpv unavailable".to_string()));
            return;
        };
        let (
            Some(rc_create),
            Some(rc_set_cb),
            Some(rc_update),
            Some(rc_render),
            Some(rc_free),
        ) = (
            api.render_context_create,
            api.render_context_set_update_callback,
            api.render_context_update,
            api.render_context_render,
            api.render_context_free,
        )
        else {
            notify_init(Err("libmpv render exports missing".to_string()));
            return;
        };
        let rc_swap = api.render_context_report_swap;
        let mpv = mpv_addr as MpvHandle;
        let cont = cont_addr as Hwnd;

        let mut backend_opt: Option<(MpvRenderContext, RenderBackend)> = None;

        unsafe {
            if let Ok((mut gl, proc_ctx_ptr)) = OffscreenGl::create() {
                let api_gl = b"opengl\0";
                let mut gl_init = MpvOpenGlInitParams {
                    get_proc_address: get_gl_proc,
                    get_proc_address_ctx: proc_ctx_ptr,
                };
                let mut params = [
                    MpvRenderParam {
                        param_type: MPV_RENDER_PARAM_API_TYPE,
                        data: api_gl.as_ptr() as *mut c_void,
                    },
                    MpvRenderParam {
                        param_type: MPV_RENDER_PARAM_OPENGL_INIT_PARAMS,
                        data: (&mut gl_init as *mut MpvOpenGlInitParams).cast(),
                    },
                    MpvRenderParam {
                        param_type: MPV_RENDER_PARAM_INVALID,
                        data: ptr::null_mut(),
                    },
                ];
                let mut rctx: MpvRenderContext = ptr::null_mut();
                if rc_create(&mut rctx, mpv, params.as_mut_ptr()) >= 0 && !rctx.is_null() {
                    shared.opengl_active.store(true, Ordering::Release);
                    backend_opt = Some((rctx, RenderBackend::OpenGl(gl)));
                } else {
                    gl.destroy();
                }
            }

            if backend_opt.is_none() {
                let api_sw = b"sw\0";
                let mut params = [
                    MpvRenderParam {
                        param_type: MPV_RENDER_PARAM_API_TYPE,
                        data: api_sw.as_ptr() as *mut c_void,
                    },
                    MpvRenderParam {
                        param_type: MPV_RENDER_PARAM_INVALID,
                        data: ptr::null_mut(),
                    },
                ];
                let mut rctx: MpvRenderContext = ptr::null_mut();
                let rc = rc_create(&mut rctx, mpv, params.as_mut_ptr());
                if rc < 0 || rctx.is_null() {
                    notify_init(Err(format!(
                        "mpv_render_context_create failed: {}",
                        api.error_text(rc)
                    )));
                    return;
                }
                backend_opt = Some((rctx, RenderBackend::Software));
            }
        }

        let (mut rctx, mut backend) = backend_opt.expect("render backend initialized");

        let weak_wake: Weak<(Mutex<bool>, Condvar)> = Arc::downgrade(&shared.wake_signal);
        let weak_box_ptr = Box::into_raw(Box::new(weak_wake));
        unsafe {
            rc_set_cb(rctx, Some(mpv_render_wake_cb), weak_box_ptr.cast());
        }

        notify_init(Ok(()));

        let mut back_pixels: Vec<u8> = Vec::new();
        let mut last_rendered_size: (i32, i32) = (0, 0);
        let mut last_raw_size: (i32, i32) = (0, 0);
        let mut cached_video_aspect: f64 = 0.0;
        let mut cached_keep_aspect: bool = true;
        let mut cached_panscan: f64 = 0.0;
        let mut cached_video_src_size: (i32, i32) = (0, 0);
        let mut last_aspect_query_at: Option<Instant> = None;
        let mut gl_consecutive_failures: u32 = 0;
        let mut was_zero_copy = false;
        let sw_fmt = CString::new("bgr0").expect("static");

        while !shared.stopping.load(Ordering::SeqCst) {
            let has_pending_pbo = match &backend {
                RenderBackend::OpenGl(gl) => gl.pbo_pending_flush && !shared.zero_copy_active.load(Ordering::Acquire),
                RenderBackend::Software => false,
            };
            {
                let (m, cv) = &*shared.wake_signal;
                let timeout = if has_pending_pbo {
                    Duration::from_millis(35)
                } else {
                    Duration::from_millis(250)
                };
                if let Ok(mut dirty_opt) = m.lock().map(Some) {
                    while let Some(mut dirty) = dirty_opt.take() {
                        if *dirty || shared.stopping.load(Ordering::SeqCst) {
                            *dirty = false;
                            break;
                        }
                        match cv.wait_timeout(dirty, timeout) {
                            Ok((guard, res)) => {
                                if res.timed_out() {
                                    break;
                                }
                                dirty_opt = Some(guard);
                            }
                            Err(_) => break,
                        }
                    }
                }
            }
            if shared.stopping.load(Ordering::SeqCst) {
                break;
            }

            if let Some(req) = shared.screenshot_req.lock().ok().and_then(|mut g| g.take()) {
                let raw_dw = get_property_i64(mpv, "video-out-params/dw", 0) as i32;
                let raw_dh = get_property_i64(mpv, "video-out-params/dh", 0) as i32;
                let (fb_w, fb_h) = if raw_dw >= MIN_CAPTURE_SIDE && raw_dh >= MIN_CAPTURE_SIDE {
                    (raw_dw, raw_dh)
                } else {
                    let vw = get_property_i64(mpv, "video-params/w", 0) as i32;
                    let vh = get_property_i64(mpv, "video-params/h", 0) as i32;
                    if vw >= MIN_CAPTURE_SIDE && vh >= MIN_CAPTURE_SIDE {
                        (vw, vh)
                    } else if last_rendered_size.0 >= MIN_CAPTURE_SIDE && last_rendered_size.1 >= MIN_CAPTURE_SIDE {
                        last_rendered_size
                    } else {
                        (DEFAULT_COMPOSE_CAPTURE_WIDTH, DEFAULT_COMPOSE_CAPTURE_HEIGHT)
                    }
                };
                let (shot_w, shot_h) = compute_capture_render_size(
                    fb_w,
                    fb_h,
                    MAX_ZEROCOPY_CAPTURE_WIDTH,
                    MAX_ZEROCOPY_CAPTURE_HEIGHT,
                );
                let prev_sub_vis = if !req.include_subtitles {
                    let cur = get_property_string(mpv, "sub-visibility", "yes");
                    if cur != "no" {
                        set_property_string(mpv, "sub-visibility", "no");
                        Some(cur)
                    } else {
                        None
                    }
                } else {
                    None
                };

                let shot_pixels: Option<Vec<u8>> = unsafe {
                    match &mut backend {
                        RenderBackend::OpenGl(gl) => {
                            let _ = (gl.wgl_make_current)(gl.dummy_dc, gl.hglrc);
                            gl.render_screenshot_bgra(shot_w, shot_h, |fbo| {
                                let mut fbo_desc = MpvOpenGlFbo {
                                    fbo: fbo as c_int,
                                    w: shot_w,
                                    h: shot_h,
                                    internal_format: GL_RGBA8,
                                };
                                let mut flip_y: c_int = 0;
                                let mut block_for_target_time: c_int = 0;
                                let mut params = [
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_OPENGL_FBO,
                                        data: (&mut fbo_desc as *mut MpvOpenGlFbo).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_FLIP_Y,
                                        data: (&mut flip_y as *mut c_int).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                                        data: (&mut block_for_target_time as *mut c_int).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_INVALID,
                                        data: ptr::null_mut(),
                                    },
                                ];
                                rc_render(rctx, params.as_mut_ptr()) >= 0
                            })
                        }
                        RenderBackend::Software => {
                            let mut buf = vec![0u8; (shot_w * shot_h * 4) as usize];
                            let mut sz = [shot_w, shot_h];
                            let mut stride: usize = (shot_w * 4) as usize;
                            let mut params = [
                                MpvRenderParam {
                                    param_type: MPV_RENDER_PARAM_SW_SIZE,
                                    data: sz.as_mut_ptr().cast(),
                                },
                                MpvRenderParam {
                                    param_type: MPV_RENDER_PARAM_SW_FORMAT,
                                    data: sw_fmt.as_ptr() as *mut c_void,
                                },
                                MpvRenderParam {
                                    param_type: MPV_RENDER_PARAM_SW_STRIDE,
                                    data: (&mut stride as *mut usize).cast(),
                                },
                                MpvRenderParam {
                                    param_type: MPV_RENDER_PARAM_SW_POINTER,
                                    data: buf.as_mut_ptr().cast(),
                                },
                                MpvRenderParam {
                                    param_type: MPV_RENDER_PARAM_INVALID,
                                    data: ptr::null_mut(),
                                },
                            ];
                            if rc_render(rctx, params.as_mut_ptr()) >= 0 {
                                Some(buf)
                            } else {
                                None
                            }
                        }
                    }
                };

                if let Some(prev) = prev_sub_vis {
                    set_property_string(mpv, "sub-visibility", &prev);
                }
                let _ = req.reply.send(shot_pixels.map(|pixels| (shot_w, shot_h, pixels)));
            }

            let update_flags = unsafe { rc_update(rctx) };
            let wants_zero_copy = matches!(backend, RenderBackend::OpenGl(_))
                && shared.compose_mode.load(Ordering::Acquire)
                && shared.zero_copy_requested.load(Ordering::Acquire)
                && !shared.zero_copy_failed.load(Ordering::Acquire);

            if !wants_zero_copy {
                if let RenderBackend::OpenGl(ref mut gl) = backend {
                    if let Some(ref mut interop) = gl.d3d_interop {
                        unsafe {
                            let _ = (gl.wgl_make_current)(gl.dummy_dc, gl.hglrc);
                            interop.destroy();
                        }
                        gl.d3d_interop = None;
                    }
                }
                shared.zero_copy_active.store(false, Ordering::Release);
            }

            let (raw_w, raw_h) = unpack_size(shared.desired_size.load(Ordering::SeqCst));
            let mode_changed = wants_zero_copy != was_zero_copy;
            let raw_size_changed = (raw_w, raw_h) != last_raw_size;
            let should_refresh_aspect = last_aspect_query_at
                .map(|t| t.elapsed() >= Duration::from_millis(500))
                .unwrap_or(true)
                || cached_video_aspect <= 0.1
                || cached_video_src_size.0 <= 0
                || raw_size_changed
                || mode_changed;
            if should_refresh_aspect {
                let out_a = get_property_f64(mpv, "video-out-params/aspect", 0.0);
                cached_video_aspect = if out_a.is_finite() && out_a > 0.1 {
                    out_a
                } else {
                    get_property_f64(mpv, "video-params/aspect", 0.0)
                };
                cached_keep_aspect = get_property_string(mpv, "keepaspect", "yes") != "no";
                cached_panscan = get_property_f64(mpv, "panscan", 0.0).max(0.0);
                let src_dw = get_property_i64(mpv, "video-out-params/dw", 0) as i32;
                let src_dh = get_property_i64(mpv, "video-out-params/dh", 0) as i32;
                cached_video_src_size = if src_dw >= MIN_CAPTURE_SIDE && src_dh >= MIN_CAPTURE_SIDE {
                    (src_dw, src_dh)
                } else {
                    let vw = get_property_i64(mpv, "video-params/w", 0) as i32;
                    let vh = get_property_i64(mpv, "video-params/h", 0) as i32;
                    if vw >= MIN_CAPTURE_SIDE && vh >= MIN_CAPTURE_SIDE {
                        (vw, vh)
                    } else {
                        (0, 0)
                    }
                };
                last_aspect_query_at = Some(Instant::now());
                last_raw_size = (raw_w, raw_h);
            }
            let (max_w, max_h) = compute_source_bounded_capture_cap(
                cached_video_src_size.0,
                cached_video_src_size.1,
                wants_zero_copy,
            );
            let (vp_w, vp_h) = compute_capture_render_size(raw_w, raw_h, max_w, max_h);
            let video_aspect = cached_video_aspect;
            let keep_aspect = cached_keep_aspect;
            let panscan = cached_panscan;
            let (render_w, render_h) = compute_aspect_fitted_render_size(
                vp_w,
                vp_h,
                video_aspect,
                keep_aspect,
                panscan,
            );
            let size_changed = (render_w, render_h) != last_rendered_size;

            if (update_flags & MPV_RENDER_UPDATE_FRAME) == 0 && !size_changed && !mode_changed {
                let flushed = unsafe {
                    if let RenderBackend::OpenGl(ref mut gl) = backend {
                        let (lw, lh) = last_rendered_size;
                        !wants_zero_copy && lw > 0 && lh > 0 && gl.flush_pending_pbo(lw, lh, &mut back_pixels)
                    } else {
                        false
                    }
                };
                if flushed {
                    let (lw, lh) = last_rendered_size;
                    if let Ok(mut front) = shared.front_frame.lock() {
                        let next_seq = shared.alloc_seq();
                        std::mem::swap(&mut front.pixels, &mut back_pixels);
                        front.width = lw;
                        front.height = lh;
                        front.has_frame = true;
                        front.seq = next_seq;
                        shared.frame_seq.store(next_seq, Ordering::Release);
                        shared.signal_frame_ready(next_seq);
                    }
                    if !shared.compose_mode.load(Ordering::Acquire) {
                        unsafe {
                            InvalidateRect(cont, ptr::null(), 0);
                        }
                    }
                }
                continue;
            }

            let mut rendered_ok = false;
            let mut rendered_zero_copy = false;
            unsafe {
                match &mut backend {
                    RenderBackend::OpenGl(gl) => {
                        if wants_zero_copy {
                            if gl.d3d_interop.is_none() {
                                let proc_ctx_ptr: *mut c_void = (&mut *gl._proc_ctx as *mut GlProcCtx).cast();
                                match D3d11WglInterop::create(
                                    shared.d3d12_adapter_ptr.load(Ordering::Acquire),
                                    proc_ctx_ptr,
                                    get_gl_proc,
                                    gl.gl_gen_tex,
                                    gl.gl_bind_tex,
                                    gl.gl_tex_param,
                                    gl.gl_del_tex,
                                    gl.gl_gen_fb,
                                    gl.gl_bind_fb,
                                    gl.gl_fb_tex,
                                    gl.gl_check_fb,
                                    gl.gl_del_fb,
                                    gl.gl_flush,
                                ) {
                                    Ok(interop) => {
                                        gl.d3d_interop = Some(interop);
                                        shared.zero_copy_active.store(true, Ordering::Release);
                                    }
                                    Err(_) => {
                                        shared.zero_copy_failed.store(true, Ordering::Release);
                                        shared.zero_copy_requested.store(false, Ordering::Release);
                                        shared.zero_copy_active.store(false, Ordering::Release);
                                    }
                                }
                            }
                            if let Some(ref mut interop) = gl.d3d_interop {
                                match interop.render_into_next_slot(render_w, render_h, |gl_fbo| {
                                    let mut fbo_desc = MpvOpenGlFbo {
                                        fbo: gl_fbo as c_int,
                                        w: render_w,
                                        h: render_h,
                                        internal_format: GL_RGBA8,
                                    };
                                    let mut flip_y: c_int = 0;
                                    let mut block_for_target_time: c_int = 1;
                                    let mut params = [
                                        MpvRenderParam {
                                            param_type: MPV_RENDER_PARAM_OPENGL_FBO,
                                            data: (&mut fbo_desc as *mut MpvOpenGlFbo).cast(),
                                        },
                                        MpvRenderParam {
                                            param_type: MPV_RENDER_PARAM_FLIP_Y,
                                            data: (&mut flip_y as *mut c_int).cast(),
                                        },
                                        MpvRenderParam {
                                            param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                                            data: (&mut block_for_target_time as *mut c_int).cast(),
                                        },
                                        MpvRenderParam {
                                            param_type: MPV_RENDER_PARAM_INVALID,
                                            data: ptr::null_mut(),
                                        },
                                    ];
                                    rc_render(rctx, params.as_mut_ptr()) >= 0
                                }) {
                                    Ok((slot_idx, nt_handle, generation)) => {
                                        let next_seq = shared.alloc_seq();
                                        if let Ok(mut gpu) = shared.gpu_frame.lock() {
                                            gpu.seq = next_seq;
                                            gpu.slot_idx = slot_idx;
                                            gpu.width = render_w;
                                            gpu.height = render_h;
                                            gpu.generation = generation;
                                            gpu.nt_handle = nt_handle;
                                            shared.zero_copy_active.store(true, Ordering::Release);
                                            shared.gpu_frame_seq.store(next_seq, Ordering::Release);
                                            shared.signal_frame_ready(next_seq);
                                        }
                                        if let Some(swap_fn) = rc_swap {
                                            swap_fn(rctx);
                                        }
                                        gl_consecutive_failures = 0;
                                        rendered_ok = true;
                                        rendered_zero_copy = true;
                                    }
                                    Err(_) => {
                                        interop.destroy();
                                        gl.d3d_interop = None;
                                        shared.zero_copy_failed.store(true, Ordering::Release);
                                        shared.zero_copy_requested.store(false, Ordering::Release);
                                        shared.zero_copy_active.store(false, Ordering::Release);
                                    }
                                }
                            }
                        }

                        if !rendered_zero_copy && !shared.zero_copy_active.load(Ordering::Acquire) {
                            let (base_pbo_w, base_pbo_h) = compute_capture_render_size(
                                raw_w,
                                raw_h,
                                MAX_CAPTURE_WIDTH,
                                MAX_CAPTURE_HEIGHT,
                            );
                            let (pbo_w, pbo_h) = compute_aspect_fitted_render_size(
                                base_pbo_w,
                                base_pbo_h,
                                video_aspect,
                                keep_aspect,
                                panscan,
                            );
                            if let Ok(fbo) = gl.ensure_fbo(pbo_w, pbo_h) {
                                let mut fbo_desc = MpvOpenGlFbo {
                                    fbo: fbo as c_int,
                                    w: pbo_w,
                                    h: pbo_h,
                                    internal_format: GL_RGBA8,
                                };
                                let mut flip_y: c_int = 0;
                                let mut block_for_target_time: c_int = 1;
                                let mut params = [
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_OPENGL_FBO,
                                        data: (&mut fbo_desc as *mut MpvOpenGlFbo).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_FLIP_Y,
                                        data: (&mut flip_y as *mut c_int).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_BLOCK_FOR_TARGET_TIME,
                                        data: (&mut block_for_target_time as *mut c_int).cast(),
                                    },
                                    MpvRenderParam {
                                        param_type: MPV_RENDER_PARAM_INVALID,
                                        data: ptr::null_mut(),
                                    },
                                ];
                                if rc_render(rctx, params.as_mut_ptr()) >= 0
                                    && gl.read_bgra(fbo, pbo_w, pbo_h, &mut back_pixels)
                                {
                                    if let Some(swap_fn) = rc_swap {
                                        swap_fn(rctx);
                                    }
                                    gl_consecutive_failures = 0;
                                    last_rendered_size = (pbo_w, pbo_h);
                                    rendered_ok = true;
                                } else {
                                    gl_consecutive_failures = gl_consecutive_failures.saturating_add(1);
                                }
                            } else {
                                gl_consecutive_failures = gl_consecutive_failures.saturating_add(1);
                            }
                        }
                    }
                    RenderBackend::Software => {
                        let (base_sw_w, base_sw_h) = compute_capture_render_size(
                            raw_w,
                            raw_h,
                            MAX_CAPTURE_WIDTH,
                            MAX_CAPTURE_HEIGHT,
                        );
                        let (sw_w, sw_h) = compute_aspect_fitted_render_size(
                            base_sw_w,
                            base_sw_h,
                            video_aspect,
                            keep_aspect,
                            panscan,
                        );
                        let needed = (sw_w * sw_h * 4) as usize;
                        if back_pixels.len() != needed {
                            back_pixels.resize(needed, 0);
                        }
                        let mut sz = [sw_w, sw_h];
                        let mut stride: usize = (sw_w * 4) as usize;
                        let mut params = [
                            MpvRenderParam {
                                param_type: MPV_RENDER_PARAM_SW_SIZE,
                                data: sz.as_mut_ptr().cast(),
                            },
                            MpvRenderParam {
                                param_type: MPV_RENDER_PARAM_SW_FORMAT,
                                data: sw_fmt.as_ptr() as *mut c_void,
                            },
                            MpvRenderParam {
                                param_type: MPV_RENDER_PARAM_SW_STRIDE,
                                data: (&mut stride as *mut usize).cast(),
                            },
                            MpvRenderParam {
                                param_type: MPV_RENDER_PARAM_SW_POINTER,
                                data: back_pixels.as_mut_ptr().cast(),
                            },
                            MpvRenderParam {
                                param_type: MPV_RENDER_PARAM_INVALID,
                                data: ptr::null_mut(),
                            },
                        ];
                        if rc_render(rctx, params.as_mut_ptr()) >= 0 {
                            if let Some(swap_fn) = rc_swap {
                                swap_fn(rctx);
                            }
                            last_rendered_size = (sw_w, sw_h);
                            rendered_ok = true;
                        }
                    }
                }
            }

            if !rendered_ok && gl_consecutive_failures >= 3 {
                unsafe {
                    rc_set_cb(rctx, None, ptr::null_mut());
                    if let RenderBackend::OpenGl(ref gl) = backend {
                        let _ = (gl.wgl_make_current)(gl.dummy_dc, gl.hglrc);
                    }
                    rc_free(rctx);
                    rctx = ptr::null_mut();
                    if let RenderBackend::OpenGl(ref mut gl) = backend {
                        gl.destroy();
                    }
                    backend = RenderBackend::Software;
                    shared.opengl_active.store(false, Ordering::Release);
                    shared.zero_copy_active.store(false, Ordering::Release);
                    gl_consecutive_failures = 0;

                    let api_sw = b"sw\0";
                    let mut sw_params = [
                        MpvRenderParam {
                            param_type: MPV_RENDER_PARAM_API_TYPE,
                            data: api_sw.as_ptr() as *mut c_void,
                        },
                        MpvRenderParam {
                            param_type: MPV_RENDER_PARAM_INVALID,
                            data: ptr::null_mut(),
                        },
                    ];
                    let mut next_ctx: MpvRenderContext = ptr::null_mut();
                    if rc_create(&mut next_ctx, mpv, sw_params.as_mut_ptr()) >= 0
                        && !next_ctx.is_null()
                    {
                        rctx = next_ctx;
                        rc_set_cb(rctx, Some(mpv_render_wake_cb), weak_box_ptr.cast());
                        shared.signal_wake();
                    } else {
                        break;
                    }
                }
            }

            if rendered_ok {
                was_zero_copy = rendered_zero_copy;
                if rendered_zero_copy {
                    last_rendered_size = (render_w, render_h);
                } else {
                    let (lw, lh) = last_rendered_size;
                    if let Ok(mut front) = shared.front_frame.lock() {
                        let next_seq = shared.alloc_seq();
                        std::mem::swap(&mut front.pixels, &mut back_pixels);
                        front.width = lw;
                        front.height = lh;
                        front.has_frame = true;
                        front.seq = next_seq;
                        shared.frame_seq.store(next_seq, Ordering::Release);
                        shared.signal_frame_ready(next_seq);
                    }
                    if !shared.compose_mode.load(Ordering::Acquire) {
                        unsafe {
                            InvalidateRect(cont, ptr::null(), 0);
                        }
                    }
                }
            }
        }

        unsafe {
            if !rctx.is_null() {
                rc_set_cb(rctx, None, ptr::null_mut());
                if let RenderBackend::OpenGl(ref gl) = backend {
                    let _ = (gl.wgl_make_current)(gl.dummy_dc, gl.hglrc);
                }
                rc_free(rctx);
            }
            drop(Box::from_raw(weak_box_ptr));
            if let RenderBackend::OpenGl(ref mut gl) = backend {
                gl.destroy();
            }
        }
    }
}

impl Drop for CaptureRenderWorker {
    fn drop(&mut self) {
        self.stop_and_join();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wait_for_frame_wakes_immediately_when_seq_advances() {
        let shared = CaptureRenderShared::new(1280, 720, true);
        let shared_bg = Arc::clone(&shared);
        let t = thread::spawn(move || {
            thread::sleep(Duration::from_millis(20));
            shared_bg.frame_seq.store(7, Ordering::Release);
            shared_bg.signal_frame_ready(7);
        });
        let got = shared.wait_for_frame(0, 500);
        let _ = t.join();
        assert_eq!(got, 7);
    }

    #[test]
    fn wait_for_frame_returns_immediately_if_newer_seq_already_present() {
        let shared = CaptureRenderShared::new(1280, 720, true);
        shared.frame_seq.store(12, Ordering::Release);
        assert_eq!(shared.wait_for_frame(11, 200), 12);
    }

    #[test]
    fn compute_aspect_fitted_render_size_eliminates_pillarboxes_and_letterboxes() {
        // 3:2 movie (e.g. Primetime) on 1920x1080 -> 1620x1080
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 1.5, true, 0.0),
            (1620, 1080),
        );
        // 4:3 on 1920x1080 -> 1440x1080
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 4.0 / 3.0, true, 0.0),
            (1440, 1080),
        );
        // 2.39:1 widescreen on 1920x1080 -> 1920 / 2.39 = 803.35 -> even aligned 802
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 2.39, true, 0.0),
            (1920, 802),
        );
        // 16:9 stays full viewport
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 16.0 / 9.0, true, 0.0),
            (1920, 1080),
        );
        // panscan/zoom or stretch keeps full viewport
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 1.5, true, 1.0),
            (1920, 1080),
        );
        assert_eq!(
            compute_aspect_fitted_render_size(1920, 1080, 1.5, false, 0.0),
            (1920, 1080),
        );
    }

    #[test]
    fn bounds_zerocopy_capture_cap_for_1080p_and_4k_sources() {
        assert_eq!(compute_source_bounded_capture_cap(1920, 1080, false), (1920, 1080));
        assert_eq!(compute_source_bounded_capture_cap(3840, 2160, false), (1920, 1080));
        assert_eq!(compute_source_bounded_capture_cap(1280, 720, true), (1920, 1080));
        assert_eq!(compute_source_bounded_capture_cap(1920, 1080, true), (1920, 1080));
        assert_eq!(compute_source_bounded_capture_cap(3840, 2160, true), (3840, 2160));
        assert_eq!(compute_source_bounded_capture_cap(0, 0, true), (3840, 2160));
    }
}
