#![allow(non_snake_case, non_camel_case_types)]

mod capture_render;
mod d3d_interop;
mod jni_abi;
mod mpv;
mod thumb_preview;
mod win32;

use std::collections::VecDeque;
use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::ptr;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use jni_abi::{
    bytes_to_jbytearray, detach_current_thread, get_env_did_attach, jstring_array_to_vec,
    jstring_to_string, set_long_array_region, string_to_jstring, throw_illegal_state, JBoolean,
    JByteArray, JFloat, JInt, JLong, JLongArray, JNIEnv, JMethodID, JObject, JObjectArray,
    JString, JValue, JavaVM, JNI_FALSE, JNI_TRUE,
};
use mpv::{
    cleanup_stale_demuxer_cache, demuxer_cache_dir, ensure_c_numeric_locale, get_property_f64,
    get_property_flag, get_property_i64, get_property_string, mpv_api, run_command,
    set_option_string, set_property_f64, set_property_flag, set_property_i64, set_property_string,
    shader_cache_dir, MpvEventEndFile, MpvEventLogMessage, MpvHandle, MPV_END_FILE_REASON_ERROR,
    MPV_EVENT_END_FILE, MPV_EVENT_LOG_MESSAGE, MPV_EVENT_PLAYBACK_RESTART, MPV_EVENT_SHUTDOWN,
    MPV_EVENT_START_FILE, MPV_EVENT_VIDEO_RECONFIG, MPV_FORMAT_INT64,
};
use win32::{
    apply_dwm_window_chrome, has_pip_subclass, mark_pip_player_prop, query_dwm_refresh_rate_hz,
    register_container_class,
    rgb_to_colorref, set_borderless_fullscreen, set_display_sleep_inhibited, set_module,
    set_window_aspect_ratio, set_window_resizable, to_wide_null, trim_process_working_set,
    CONTAINER_WINDOW_CLASS, CreateWindowExW, DestroyWindow, DefWindowProcW, DispatchMessageW,
    GetAncestor, GetClientRect, GetCurrentThreadId, GetCursorPos, GetMessageW, GetWindowLongPtrW,
    HWND_TOP, IsWindow, IsWindowVisible, KillTimer, Msg, Point, PostMessageW, PostQuitMessage, Rect,
    RegisterClassExW, ReleaseCapture, SendMessageTimeoutW, SetFocus, SetParent, SetTimer,
    SetWindowLongPtrW, SetWindowPos, ShowWindow, TranslateMessage, WndClassExW, GA_ROOT, GWL_STYLE,
    GWLP_USERDATA, HTCAPTION, Hwnd, NUVIO_TIMER_ID, SMTO_ABORTIFHUNG, SMTO_NORMAL, SW_HIDE,
    SW_SHOW, SWP_ASYNCWINDOWPOS, SWP_HIDEWINDOW, SWP_NOACTIVATE, SWP_NOCOPYBITS, SWP_NOMOVE,
    SWP_NOSIZE, SWP_NOZORDER, SWP_SHOWWINDOW, WM_NCDESTROY, WM_NCLBUTTONDOWN, WM_NUVIO_TASK,
    WM_TIMER, WS_CHILD, WS_CLIPCHILDREN, WS_CLIPSIBLINGS, WS_POPUP, WS_VISIBLE,
};

const MAX_VOLUME_PERCENT: f64 = 200.0;
const UI_TASK_TIMEOUT_MS: u32 = 2000;
const SHUTDOWN_JOIN_TIMEOUT_MS: u64 = 3000;
const MESSAGE_WINDOW_CLASS: &str = "NuvioPlayerBridgeMessageWindow";

static DEMUXER_MAX_MIB: AtomicU32 = AtomicU32::new(1536);
static STREAMING_FRIENDLY_MODE: AtomicBool = AtomicBool::new(true);

#[derive(Clone, Debug, Eq, PartialEq)]
struct WindowsRenderProfile {
    use_capture_render: bool,
    vo: &'static str,
    hwdec: &'static str,
    hwdec_extra_frames: &'static str,
    vd_lavc_software_fallback: &'static str,
    vd_lavc_threads: &'static str,
    video_sync: &'static str,
    gpu_api: Option<&'static str>,
    d3d11_flip: Option<&'static str>,
    d3d11_exclusive_fs: &'static str,
    target_colorspace_hint: &'static str,
    target_prim: Option<&'static str>,
    target_trc: Option<&'static str>,
    tone_mapping: &'static str,
    hdr_compute_peak: &'static str,
    dither_depth: &'static str,
    ao: &'static str,
    audio_exclusive: &'static str,
    audio_channels: Option<&'static str>,
    audio_normalize_downmix: Option<&'static str>,
    rtx_enabled: bool,
    profile_fast: bool,
}

fn build_windows_render_profile(
    streaming_friendly: bool,
    rtx_super_resolution: bool,
    rtx_hdr: bool,
    decoder_priority: i32,
) -> WindowsRenderProfile {
    let vd_lavc_software_fallback = match decoder_priority {
        0 => "no",
        _ => "yes",
    };
    let vd_lavc_threads = select_lavc_threads(decoder_priority);

    if streaming_friendly {
        let hwdec = if decoder_priority == 2 {
            "no"
        } else {
            "d3d11va-copy,auto-copy"
        };
        return WindowsRenderProfile {
            use_capture_render: true,
            vo: "libmpv",
            hwdec,
            hwdec_extra_frames: "2",
            vd_lavc_software_fallback,
            vd_lavc_threads,
            video_sync: "audio",
            gpu_api: None,
            d3d11_flip: None,
            d3d11_exclusive_fs: "no",
            target_colorspace_hint: "no",
            target_prim: Some("bt.709"),
            target_trc: Some("srgb"),
            tone_mapping: "bt.2390",
            hdr_compute_peak: "no",
            dither_depth: "8",
            ao: "wasapi",
            audio_exclusive: "no",
            audio_channels: Some("stereo"),
            audio_normalize_downmix: Some("yes"),
            rtx_enabled: false,
            profile_fast: true,
        };
    }

    let rtx_enabled = rtx_super_resolution || rtx_hdr;
    let hwdec = if decoder_priority == 2 {
        "no"
    } else if rtx_enabled {
        "d3d11va"
    } else {
        "d3d11va,auto-safe"
    };
    WindowsRenderProfile {
        use_capture_render: false,
        vo: select_vo_backend(rtx_enabled),
        hwdec,
        hwdec_extra_frames: "0",
        vd_lavc_software_fallback,
        vd_lavc_threads,
        video_sync: "display-resample",
        gpu_api: Some("d3d11"),
        d3d11_flip: Some("yes"),
        d3d11_exclusive_fs: "no",
        target_colorspace_hint: "yes",
        target_prim: None,
        target_trc: None,
        tone_mapping: "bt.2390",
        hdr_compute_peak: "yes",
        dither_depth: "auto",
        ao: "wasapi",
        audio_exclusive: "no",
        audio_channels: None,
        audio_normalize_downmix: None,
        rtx_enabled,
        profile_fast: !rtx_enabled,
    }
}

const LOCAL_P2P_DEMUXER_MAX_MIB: u32 = 96;
const LOCAL_P2P_DEMUXER_BACK_MIB: u32 = 12;
const REMOTE_DISK_DEMUXER_BACK_MIB: u32 = 32;
const REMOTE_RAM_FALLBACK_MAX_MIB: u32 = 80;
const REMOTE_RAM_FALLBACK_BACK_MIB: u32 = 12;
const LOCAL_FILE_DEMUXER_MAX_MIB: u32 = 32;
const LOCAL_FILE_DEMUXER_BACK_MIB: u32 = 8;

fn clamped_demuxer_max_mib(mib: i32) -> u32 {
    mib.clamp(256, 4096) as u32
}

#[derive(Copy, Clone, Debug, Eq, PartialEq)]
enum SourceKind {
    LocalFile,
    LocalLoopbackHttp,
    RemoteNetwork,
}

#[derive(Clone, Debug, Eq, PartialEq)]
struct DemuxerCachePlan {
    cache_on_disk: bool,
    demuxer_max_mib: u32,
    demuxer_max_back_mib: u32,
    readahead_secs: u32,
    stream_buffer_size: &'static str,
    cache_pause_initial: &'static str,
    cache_pause_wait: &'static str,
    lavf_analyzeduration: &'static str,
    network_timeout: &'static str,
    stream_lavf_o: &'static str,
}

fn classify_source_kind(source_url: &str) -> SourceKind {
    let trimmed = source_url.trim();
    let lower = trimmed.to_ascii_lowercase();
    let after_scheme = if let Some(rest) = lower.strip_prefix("http://") {
        Some(rest)
    } else if let Some(rest) = lower.strip_prefix("https://") {
        Some(rest)
    } else {
        None
    };

    if let Some(rest) = after_scheme {
        let authority = rest.split('/').next().unwrap_or("");
        let host = if let Some(bracketed) = authority.strip_prefix('[') {
            bracketed.split(']').next().unwrap_or("")
        } else {
            authority.split(':').next().unwrap_or("")
        };
        if host == "127.0.0.1" || host == "localhost" || host == "::1" {
            return SourceKind::LocalLoopbackHttp;
        }
        return SourceKind::RemoteNetwork;
    }

    if lower.starts_with("rtsp://") || lower.starts_with("rtmp://") || lower.starts_with("mms://") {
        return SourceKind::RemoteNetwork;
    }

    SourceKind::LocalFile
}

fn build_demuxer_cache_plan(
    kind: SourceKind,
    configured_max_mib: u32,
    has_demux_dir: bool,
) -> DemuxerCachePlan {
    match kind {
        SourceKind::LocalLoopbackHttp => DemuxerCachePlan {
            // nuvio_engine already stores the verified torrent payload on local SSD; keep a
            // healthy 144 MiB (~75s at 15 Mbps) RAM ring in libmpv without double disk writes.
            // Use 512KiB stream reads and 1.5s cache-pause-wait for fast startup/post-seek resume,
            // 90s network-timeout (> nuvio_engine's 60s piece_wait_timeout), and omit
            // reconnect_streamed=1 so FFmpeg never resets seekable HTTP Range reads to bytes=0-.
            cache_on_disk: false,
            demuxer_max_mib: configured_max_mib.min(LOCAL_P2P_DEMUXER_MAX_MIB),
            demuxer_max_back_mib: LOCAL_P2P_DEMUXER_BACK_MIB,
            readahead_secs: 600,
            stream_buffer_size: "512KiB",
            cache_pause_initial: "yes",
            cache_pause_wait: "1.5",
            lavf_analyzeduration: "1.5",
            network_timeout: "90",
            stream_lavf_o: "reconnect=1,reconnect_on_network_error=1,reconnect_delay_max=2",
        },
        SourceKind::RemoteNetwork => {
            if has_demux_dir {
                DemuxerCachePlan {
                    cache_on_disk: true,
                    demuxer_max_mib: configured_max_mib,
                    demuxer_max_back_mib: REMOTE_DISK_DEMUXER_BACK_MIB,
                    readahead_secs: 3600,
                    stream_buffer_size: "512KiB",
                    cache_pause_initial: "yes",
                    cache_pause_wait: "2",
                    lavf_analyzeduration: "1.2",
                    network_timeout: "30",
                    stream_lavf_o: "reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_on_http_error=408,429,500,502,503,504,reconnect_delay_max=15",
                }
            } else {
                DemuxerCachePlan {
                    cache_on_disk: false,
                    demuxer_max_mib: configured_max_mib.min(REMOTE_RAM_FALLBACK_MAX_MIB),
                    demuxer_max_back_mib: REMOTE_RAM_FALLBACK_BACK_MIB,
                    readahead_secs: 1800,
                    stream_buffer_size: "512KiB",
                    cache_pause_initial: "yes",
                    cache_pause_wait: "2",
                    lavf_analyzeduration: "1.2",
                    network_timeout: "30",
                    stream_lavf_o: "reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_on_http_error=408,429,500,502,503,504,reconnect_delay_max=15",
                }
            }
        }
        SourceKind::LocalFile => DemuxerCachePlan {
            cache_on_disk: false,
            demuxer_max_mib: LOCAL_FILE_DEMUXER_MAX_MIB,
            demuxer_max_back_mib: LOCAL_FILE_DEMUXER_BACK_MIB,
            readahead_secs: 60,
            stream_buffer_size: "256KiB",
            cache_pause_initial: "no",
            cache_pause_wait: "0.5",
            lavf_analyzeduration: "1.0",
            network_timeout: "30",
            stream_lavf_o: "",
        },
    }
}

#[allow(dead_code)]
fn next_working_set_trim_delay_ms(trim_index: u32) -> u64 {
    match trim_index {
        0 => 3_500,  // Post-startup trim: reclaims decoder/shader init + Compose UI pages.
        1 => 25_000, // Steady-state trim after initial playback warm-up settles.
        _ => 45_000, // Periodic maintenance trim to keep 4K playback RAM bounded below 600-800 MB.
    }
}

fn resolve_buffered_ahead_secs(
    raw_pos: f64,
    eff_pos: f64,
    cache_time: f64,
    cache_duration: f64,
) -> f64 {
    let ahead_from_time = if cache_time.is_finite() && cache_time > 0.0 {
        if cache_time >= eff_pos - 5.0 {
            (cache_time - eff_pos).max(0.0)
        } else {
            (cache_time - raw_pos).max(0.0)
        }
    } else {
        0.0
    };
    let ahead_from_duration = if cache_duration.is_finite() && cache_duration > 0.0 {
        cache_duration
    } else {
        0.0
    };
    ahead_from_time.max(ahead_from_duration)
}

#[repr(transparent)]
#[derive(Copy, Clone)]
struct SendHwnd(usize);

impl SendHwnd {
    fn as_hwnd(self) -> Hwnd {
        self.0 as Hwnd
    }
    fn from_hwnd(h: Hwnd) -> Self {
        Self(h as usize)
    }
}

struct SafeJavaSink {
    vm: *mut JavaVM,
    event_sink: JObject,
    event_method: JMethodID,
    log_method: JMethodID,
}

unsafe impl Send for SafeJavaSink {}
unsafe impl Sync for SafeJavaSink {}

#[derive(Default)]
struct SubtitleStyleCache {
    has_applied: bool,
    use_libass: bool,
    text_color: String,
    background_color: String,
    outline_color: String,
    outline_size: f64,
    bold: bool,
    font_size: f64,
    raw_position: i64,
    position: i64,
    scale: f64,
    track_codec: String,
    ass_override: String,
    ass_style_override: String,
    strip_sdh: bool,
}

struct UiTaskQueue {
    tasks: Mutex<VecDeque<Box<dyn FnOnce() + Send>>>,
}

impl UiTaskQueue {
    fn new() -> Self {
        Self {
            tasks: Mutex::new(VecDeque::new()),
        }
    }

    fn push(&self, task: Box<dyn FnOnce() + Send>) {
        if let Ok(mut q) = self.tasks.lock() {
            q.push_back(task);
        }
    }

    fn drain_and_run(&self) {
        let mut drained = VecDeque::new();
        if let Ok(mut q) = self.tasks.lock() {
            std::mem::swap(&mut drained, &mut *q);
        }
        for task in drained {
            task();
        }
    }
}

struct AdaptiveRebufferState {
    is_local_p2p: bool,
    has_started_playback: bool,
    last_seek_at: Option<Instant>,
    was_buffering: bool,
    recent_mid_playback_stalls: u32,
    last_stall_at: Option<Instant>,
    applied_wait_secs: f64,
}

impl AdaptiveRebufferState {
    fn new(is_local_p2p: bool) -> Self {
        Self {
            is_local_p2p,
            has_started_playback: false,
            last_seek_at: None,
            was_buffering: false,
            recent_mid_playback_stalls: 0,
            last_stall_at: None,
            applied_wait_secs: if is_local_p2p { 1.5 } else { 2.0 },
        }
    }

    fn note_seek(&mut self) {
        self.last_seek_at = Some(Instant::now());
        self.was_buffering = false;
    }

    fn note_playback_started(&mut self) {
        self.has_started_playback = true;
    }

    fn update_and_next_wait(&mut self, is_buffering: bool, buffered_ahead_secs: f64) -> Option<f64> {
        if !self.is_local_p2p {
            return None;
        }
        if !is_buffering {
            self.has_started_playback = true;
        }
        let now = Instant::now();
        let since_seek_secs = if let Some(seek_at) = self.last_seek_at {
            now.saturating_duration_since(seek_at).as_secs_f64()
        } else {
            f64::INFINITY
        };

        if !self.has_started_playback {
            self.was_buffering = is_buffering;
            return None;
        }

        if is_buffering && !self.was_buffering && since_seek_secs >= 8.0 {
            let stale_window = self
                .last_stall_at
                .map(|prev| now.saturating_duration_since(prev).as_secs_f64() > 180.0)
                .unwrap_or(true);
            self.recent_mid_playback_stalls = if stale_window {
                1
            } else {
                self.recent_mid_playback_stalls.saturating_add(1)
            };
            self.last_stall_at = Some(now);
        } else if !is_buffering && buffered_ahead_secs >= 20.0 {
            self.recent_mid_playback_stalls = 0;
        }
        self.was_buffering = is_buffering;

        let next_wait = compute_adaptive_cache_pause_wait_secs(
            true,
            is_buffering,
            since_seek_secs,
            self.recent_mid_playback_stalls,
            buffered_ahead_secs,
            self.applied_wait_secs,
        );
        if (next_wait - self.applied_wait_secs).abs() >= 0.05 {
            self.applied_wait_secs = next_wait;
            Some(next_wait)
        } else {
            None
        }
    }
}

struct MpvState {
    mpv: MpvHandle,
    applied_video_filter: String,
    cached_video_w: i32,
    cached_video_h: i32,
}

unsafe impl Send for MpvState {}

struct WindowsMpvPlayer {
    host_hwnd: Mutex<SendHwnd>,
    container_hwnd: Mutex<SendHwnd>,
    message_hwnd: Mutex<SendHwnd>,
    ui_thread_id: AtomicU32,
    ui_thread: Mutex<Option<JoinHandle<()>>>,
    ui_tasks: UiTaskQueue,
    layout_pending: AtomicBool,

    mpv_state: Mutex<MpvState>,
    capture_renderer: Mutex<Option<capture_render::CaptureRenderWorker>>,
    thumb_preview: Arc<thumb_preview::ThumbPreviewManager>,
    event_thread: Mutex<Option<JoinHandle<()>>>,
    stopping: AtomicBool,
    shutting_down: AtomicBool,
    startup_trim_scheduled: AtomicBool,

    target_volume_percent: Mutex<f64>,
    audio_fade_gen: AtomicU64,
    logical_paused: AtomicBool,
    pause_fade_active: AtomicBool,
    initial_start_fade_pending: AtomicBool,

    streaming_friendly: bool,
    compose_video_mode: AtomicBool,
    rtx_super_resolution: AtomicBool,
    rtx_hdr: AtomicBool,
    initial_start_seconds: f64,

    rebuffer_state: Mutex<AdaptiveRebufferState>,
    subtitle_style: Mutex<SubtitleStyleCache>,
    sink: Mutex<Option<SafeJavaSink>>,
}

#[allow(dead_code)]
const _ASSERT_SEND_SYNC: fn() = || {
    fn check<T: Send + Sync>() {}
    check::<WindowsMpvPlayer>();
};

struct InitConfig {
    host_hwnd: SendHwnd,
    source_url: String,
    header_lines: Vec<String>,
    lavf_options: String,
    play_when_ready: bool,
    initial_position_ms: i64,
    decoder_priority: i32,
    streaming_friendly: bool,
    rtx_super_resolution: bool,
    rtx_hdr: bool,
}

unsafe extern "system" fn message_wnd_proc(
    hwnd: Hwnd,
    message: u32,
    w_param: usize,
    l_param: isize,
) -> isize {
    if message == 0x0081 /* WM_NCCREATE */ {
        let cs = &*(l_param as *const CreateStructW);
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, cs.lpCreateParams as isize);
        return 1;
    }
    let ptr = GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *const WindowsMpvPlayer;
    match message {
        WM_NUVIO_TASK => {
            if !ptr.is_null() {
                (*ptr).ui_tasks.drain_and_run();
            }
            0
        }
        WM_TIMER => {
            if !ptr.is_null() && w_param == NUVIO_TIMER_ID {
                let player = &*ptr;
                if !player.shutting_down.load(Ordering::SeqCst) {
                    player.layout_native_subviews();
                }
            }
            0
        }
        WM_NCDESTROY => {
            SetWindowLongPtrW(hwnd, GWLP_USERDATA, 0);
            0
        }
        _ => DefWindowProcW(hwnd, message, w_param, l_param),
    }
}

#[repr(C)]
struct CreateStructW {
    lpCreateParams: *mut c_void,
    hInstance: *mut c_void,
    hMenu: *mut c_void,
    hwndParent: Hwnd,
    cy: c_int,
    cx: c_int,
    y: c_int,
    x: c_int,
    style: isize,
    lpszName: *const u16,
    lpszClass: *const u16,
    dwExStyle: u32,
}

static MSG_CLASS_ONCE: std::sync::Once = std::sync::Once::new();
fn register_message_window_class() {
    MSG_CLASS_ONCE.call_once(|| {
        let cls = to_wide_null(MESSAGE_WINDOW_CLASS);
        let mut wc = WndClassExW {
            cb_size: std::mem::size_of::<WndClassExW>() as u32,
            style: 0,
            lpfn_wnd_proc: message_wnd_proc,
            cb_cls_extra: 0,
            cb_wnd_extra: 0,
            h_instance: win32::module_instance(),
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

fn join_or_detach(handle: Option<JoinHandle<()>>) {
    let Some(h) = handle else {
        return;
    };
    let done = Arc::new((Mutex::new(false), Condvar::new()));
    let done_clone = Arc::clone(&done);
    let waiter = thread::spawn(move || {
        let _ = h.join();
        let (m, cv) = &*done_clone;
        if let Ok(mut flag) = m.lock() {
            *flag = true;
            cv.notify_all();
        }
    });
    let (m, cv) = &*done;
    let deadline = Instant::now() + Duration::from_millis(SHUTDOWN_JOIN_TIMEOUT_MS);
    let mut joined = false;
    if let Ok(mut flag) = m.lock() {
        loop {
            if *flag {
                joined = true;
                break;
            }
            let now = Instant::now();
            if now >= deadline {
                break;
            }
            match cv.wait_timeout(flag, deadline - now) {
                Ok((new_flag, res)) => {
                    flag = new_flag;
                    if *flag {
                        joined = true;
                        break;
                    }
                    if res.timed_out() {
                        break;
                    }
                }
                Err(_) => break,
            }
        }
    };
    if joined {
        let _ = waiter.join();
    }
}

impl WindowsMpvPlayer {
    fn create_and_start(cfg: InitConfig, sink: SafeJavaSink) -> Result<Arc<Self>, String> {
        let host = cfg.host_hwnd.as_hwnd();
        if host.is_null() || unsafe { IsWindow(host) } == 0 {
            return Err("Unable to resolve the AWT host HWND for native playback.".to_string());
        }

        let initial_sec = if cfg.initial_position_ms > 0 {
            cfg.initial_position_ms as f64 / 1000.0
        } else {
            0.0
        };
        let is_local_p2p = classify_source_kind(&cfg.source_url) == SourceKind::LocalLoopbackHttp;
        let thumb_headers = if cfg.header_lines.is_empty() {
            String::new()
        } else {
            format_http_header_fields(&cfg.header_lines)
        };
        let thumb_preview = thumb_preview::ThumbPreviewManager::new(
            cfg.source_url.clone(),
            thumb_headers,
            cfg.lavf_options.clone(),
        );

        let player = Arc::new(Self {
            host_hwnd: Mutex::new(cfg.host_hwnd),
            container_hwnd: Mutex::new(SendHwnd(0)),
            message_hwnd: Mutex::new(SendHwnd(0)),
            ui_thread_id: AtomicU32::new(0),
            ui_thread: Mutex::new(None),
            ui_tasks: UiTaskQueue::new(),
            layout_pending: AtomicBool::new(false),
            mpv_state: Mutex::new(MpvState {
                mpv: ptr::null_mut(),
                applied_video_filter: String::new(),
                cached_video_w: 0,
                cached_video_h: 0,
            }),
            capture_renderer: Mutex::new(None),
            thumb_preview,
            event_thread: Mutex::new(None),
            stopping: AtomicBool::new(false),
            shutting_down: AtomicBool::new(false),
            startup_trim_scheduled: AtomicBool::new(false),
            target_volume_percent: Mutex::new(100.0),
            audio_fade_gen: AtomicU64::new(0),
            logical_paused: AtomicBool::new(!cfg.play_when_ready),
            pause_fade_active: AtomicBool::new(false),
            initial_start_fade_pending: AtomicBool::new(cfg.play_when_ready),
            streaming_friendly: cfg.streaming_friendly,
            compose_video_mode: AtomicBool::new(cfg.streaming_friendly),
            rtx_super_resolution: AtomicBool::new(cfg.rtx_super_resolution && !cfg.streaming_friendly),
            rtx_hdr: AtomicBool::new(cfg.rtx_hdr && !cfg.streaming_friendly),
            initial_start_seconds: initial_sec,
            rebuffer_state: Mutex::new(AdaptiveRebufferState::new(is_local_p2p)),
            subtitle_style: Mutex::new(SubtitleStyleCache {
                raw_position: 90,
                scale: 1.0,
                ..Default::default()
            }),
            sink: Mutex::new(Some(sink)),
        });

        let init_done = Arc::new((Mutex::new(Option::<Result<(), String>>::None), Condvar::new()));
        let init_clone = Arc::clone(&init_done);
        let player_clone = Arc::clone(&player);

        let ui_handle = thread::Builder::new()
            .name("nuvio-player-ui".to_string())
            .spawn(move || {
                let res = player_clone.init_on_ui_thread(&cfg);
                let ok = res.is_ok();
                if !ok {
                    player_clone.cleanup_ui_resources();
                }
                {
                    let (m, cv) = &*init_clone;
                    if let Ok(mut g) = m.lock() {
                        *g = Some(res);
                        cv.notify_all();
                    }
                }
                if !ok {
                    return;
                }
                unsafe {
                    let mut msg = Msg {
                        hwnd: ptr::null_mut(),
                        message: 0,
                        w_param: 0,
                        l_param: 0,
                        time: 0,
                        pt: Point::default(),
                    };
                    while GetMessageW(&mut msg, ptr::null_mut(), 0, 0) > 0 {
                        TranslateMessage(&msg);
                        DispatchMessageW(&msg);
                    }
                }
            })
            .map_err(|e| format!("Unable to spawn player UI thread: {e}"))?;

        if let Ok(mut g) = player.ui_thread.lock() {
            *g = Some(ui_handle);
        }

        let (m, cv) = &*init_done;
        let mut g = m.lock().map_err(|_| "UI init lock poisoned".to_string())?;
        while g.is_none() {
            g = cv.wait(g).map_err(|_| "UI init wait failed".to_string())?;
        }
        let outcome = g.take().unwrap_or(Err("Missing init status".to_string()));
        drop(g);

        if let Err(err) = outcome {
            player.shutdown();
            return Err(err);
        }

        Ok(player)
    }

    fn init_on_ui_thread(&self, cfg: &InitConfig) -> Result<(), String> {
        register_message_window_class();
        register_container_class();
        self.ui_thread_id
            .store(unsafe { GetCurrentThreadId() }, Ordering::SeqCst);

        let msg_cls = to_wide_null(MESSAGE_WINDOW_CLASS);
        let empty = to_wide_null("");
        let self_ptr = self as *const WindowsMpvPlayer as *mut c_void;
        let hwnd_message = (-3isize) as Hwnd;
        let msg_hwnd = unsafe {
            CreateWindowExW(
                0,
                msg_cls.as_ptr(),
                empty.as_ptr(),
                0,
                0,
                0,
                0,
                0,
                hwnd_message,
                ptr::null_mut(),
                win32::module_instance(),
                self_ptr,
            )
        };
        if msg_hwnd.is_null() {
            return Err("Unable to create Windows player message window.".to_string());
        }
        if let Ok(mut m) = self.message_hwnd.lock() {
            *m = SendHwnd::from_hwnd(msg_hwnd);
        }

        let host = cfg.host_hwnd.as_hwnd();
        let mut bounds = Rect::default();
        unsafe {
            let host_style = GetWindowLongPtrW(host, GWL_STYLE);
            SetWindowLongPtrW(host, GWL_STYLE, host_style | WS_CLIPCHILDREN);
            GetClientRect(host, &mut bounds);
        }
        let w = (bounds.right - bounds.left).max(1);
        let h = (bounds.bottom - bounds.top).max(1);

        let cont_cls = to_wide_null(CONTAINER_WINDOW_CLASS);
        let cont_style = if cfg.streaming_friendly {
            (WS_CHILD | WS_CLIPSIBLINGS) as u32
        } else {
            (WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS) as u32
        };
        let cont_hwnd = unsafe {
            CreateWindowExW(
                0,
                cont_cls.as_ptr(),
                empty.as_ptr(),
                cont_style,
                0,
                0,
                w,
                h,
                host,
                ptr::null_mut(),
                win32::module_instance(),
                ptr::null_mut(),
            )
        };
        if cont_hwnd.is_null() {
            return Err("Unable to create native player container window.".to_string());
        }
        if let Ok(mut c) = self.container_hwnd.lock() {
            *c = SendHwnd::from_hwnd(cont_hwnd);
        }

        self.start_mpv(cfg, cont_hwnd)?;
        self.layout_native_subviews();
        unsafe {
            let _ = SetTimer(msg_hwnd, NUVIO_TIMER_ID, 500, ptr::null());
        }
        Ok(())
    }

    fn start_mpv(&self, cfg: &InitConfig, container: Hwnd) -> Result<(), String> {
        let api = mpv_api()?;
        let profile = build_windows_render_profile(
            cfg.streaming_friendly,
            cfg.rtx_super_resolution,
            cfg.rtx_hdr,
            cfg.decoder_priority,
        );
        {
            let mut st = self.mpv_state.lock().map_err(|_| "mpv lock poisoned")?;
            if !ensure_c_numeric_locale() {
                return Err("setlocale(LC_NUMERIC, \"C\") failed.".to_string());
            }
            let mpv = unsafe { (api.create)() };
            if mpv.is_null() {
                return Err("mpv_create failed.".to_string());
            }
            st.mpv = mpv;

            if let Ok(lvl) = CString::new("warn") {
                unsafe {
                    let _ = (api.request_log_messages)(mpv, lvl.as_ptr());
                }
            }

            set_option_string(mpv, "config", "no");
            set_option_string(mpv, "osc", "no");
            set_option_string(mpv, "input-default-bindings", "no");
            set_option_string(mpv, "input-vo-keyboard", "no");
            set_option_string(mpv, "keep-open", "yes");
            set_option_string(mpv, "sub-ass-override", "no");
            set_option_string(mpv, "volume-max", "200");
            set_option_string(mpv, "vo", profile.vo);

            if let Some(gpu_api) = profile.gpu_api {
                set_option_string(mpv, "gpu-api", gpu_api);
            }
            if profile.rtx_enabled {
                set_option_string(mpv, "d3d11-adapter", "NVIDIA");
            }
            if profile.profile_fast {
                set_option_string(mpv, "profile", "fast");
            }
            set_option_string(mpv, "hwdec", profile.hwdec);
            set_option_string(mpv, "hwdec-codecs", "all");
            set_option_string(mpv, "hwdec-extra-frames", profile.hwdec_extra_frames);
            if let Some(flip) = profile.d3d11_flip {
                set_option_string(mpv, "swapchain-depth", "2");
                set_option_string(mpv, "d3d11-flip", flip);
            }
            set_option_string(mpv, "d3d11-exclusive-fs", profile.d3d11_exclusive_fs);
            set_option_string(mpv, "video-sync", profile.video_sync);
            set_option_string(mpv, "framedrop", "vo");

            let vf = if profile.rtx_enabled {
                rtx_video_filter(cfg.rtx_super_resolution, cfg.rtx_hdr, false)
            } else {
                String::new()
            };
            st.applied_video_filter = vf.clone();
            if !vf.is_empty() {
                set_option_string(mpv, "vf", &vf);
            }
            set_option_string(mpv, "target-colorspace-hint", profile.target_colorspace_hint);
            if let Some(prim) = profile.target_prim {
                set_option_string(mpv, "target-prim", prim);
            }
            if let Some(trc) = profile.target_trc {
                set_option_string(mpv, "target-trc", trc);
            }
            set_option_string(mpv, "hdr-compute-peak", profile.hdr_compute_peak);
            set_option_string(mpv, "tone-mapping", profile.tone_mapping);
            set_option_string(mpv, "hwdec-software-fallback", profile.vd_lavc_software_fallback);
            set_option_string(mpv, "vd-lavc-threads", profile.vd_lavc_threads);
            set_option_string(mpv, "vd-lavc-dr", "yes");
            set_option_string(mpv, "dither-depth", profile.dither_depth);
            set_option_string(mpv, "icc-cache", "no");
            if cfg.streaming_friendly {
                // Keep OpenGL capture FBOs at 8-bit RGBA (matching our GL_RGBA8 target) to cut
                // integrated-GPU memory bandwidth in half, avoid WGL PBO stalls on Intel Iris Xe,
                // keep lightweight bilinear scalers, and preserve opaque black pillarboxes.
                set_option_string(mpv, "fbo-format", "rgba8");
                set_option_string(mpv, "opengl-pbo", "no");
                set_option_string(mpv, "scale", "bilinear");
                set_option_string(mpv, "cscale", "bilinear");
                set_option_string(mpv, "dscale", "bilinear");
                set_option_string(mpv, "correct-downscaling", "no");
                set_option_string(mpv, "sigmoid-upscaling", "no");
                set_option_string(mpv, "deband", "no");
                set_option_string(mpv, "background", "color");
                set_option_string(mpv, "background-color", "#000000");
                if let Some(hz) = unsafe { query_dwm_refresh_rate_hz() } {
                    set_option_string(mpv, "display-fps-override", &format!("{hz:.3}"));
                }
            }

            set_option_string(mpv, "ao", profile.ao);
            set_option_string(mpv, "audio-exclusive", profile.audio_exclusive);
            set_option_string(mpv, "audio-buffer", "0.2");
            if cfg.play_when_ready {
                set_option_string(mpv, "volume", "0");
            }
            if cfg.streaming_friendly {
                set_option_string(mpv, "audio-pitch-correction", "yes");
            }
            if let Some(ch) = profile.audio_channels {
                set_option_string(mpv, "audio-channels", ch);
            }
            if let Some(norm) = profile.audio_normalize_downmix {
                set_option_string(mpv, "audio-normalize-downmix", norm);
            }

            // Tailor demuxer caching to source type:
            // - Local P2P (127.0.0.1): keep fast 80 MiB RAM cache + zero double disk writes
            //   (nuvio_engine already persists the verified torrent payload on SSD).
            // - Remote HTTPS/Debrid: use disk-backed demuxer cache for deep seekable readahead.
            // - Local files: minimal 48 MiB RAM cache + instant start.
            let source_kind = classify_source_kind(&cfg.source_url);
            let demux_dir = if source_kind == SourceKind::RemoteNetwork {
                demuxer_cache_dir()
            } else {
                None
            };
            let cache_plan = build_demuxer_cache_plan(
                source_kind,
                DEMUXER_MAX_MIB.load(Ordering::Relaxed),
                demux_dir.is_some(),
            );
            let demux_max_opt = format!("{}MiB", cache_plan.demuxer_max_mib);
            let demux_back_opt = format!("{}MiB", cache_plan.demuxer_max_back_mib);
            let readahead_opt = cache_plan.readahead_secs.to_string();

            set_option_string(mpv, "cache", "yes");
            set_option_string(mpv, "demuxer-thread", "yes");
            set_option_string(mpv, "demuxer-seekable-cache", "yes");
            set_option_string(mpv, "demuxer-donate-buffer", "yes");
            set_option_string(mpv, "demuxer-hysteresis-secs", "0");
            set_option_string(mpv, "demuxer-cache-wait", "no");
            if cache_plan.cache_on_disk {
                if let Some(dir) = demux_dir.as_deref() {
                    cleanup_stale_demuxer_cache();
                    set_option_string(mpv, "cache-on-disk", "yes");
                    set_option_string(mpv, "demuxer-cache-dir", dir);
                    set_option_string(mpv, "demuxer-cache-unlink-files", "immediate");
                }
            } else {
                set_option_string(mpv, "cache-on-disk", "no");
            }
            set_option_string(mpv, "demuxer-max-bytes", &demux_max_opt);
            set_option_string(mpv, "demuxer-max-back-bytes", &demux_back_opt);
            set_option_string(mpv, "demuxer-readahead-secs", &readahead_opt);
            set_option_string(mpv, "cache-secs", &readahead_opt);
            set_option_string(mpv, "stream-buffer-size", cache_plan.stream_buffer_size);
            set_option_string(mpv, "cache-pause-initial", cache_plan.cache_pause_initial);
            set_option_string(mpv, "cache-pause-wait", cache_plan.cache_pause_wait);
            set_option_string(mpv, "demuxer-lavf-probesize", "1048576");
            set_option_string(mpv, "demuxer-lavf-analyzeduration", cache_plan.lavf_analyzeduration);
            set_option_string(mpv, "network-timeout", cache_plan.network_timeout);

            if !cache_plan.stream_lavf_o.is_empty() {
                set_option_string(mpv, "stream-lavf-o", cache_plan.stream_lavf_o);
            }
            if let Some(cache_dir) = shader_cache_dir() {
                set_option_string(mpv, "gpu-shader-cache-dir", &cache_dir);
            }

            if !profile.use_capture_render {
                let mut wid: i64 = container as usize as i64;
                if let Ok(opt) = CString::new("wid") {
                    let wid_rc = unsafe {
                        (api.set_option)(
                            mpv,
                            opt.as_ptr(),
                            MPV_FORMAT_INT64,
                            (&mut wid as *mut i64).cast(),
                        )
                    };
                    if wid_rc < 0 {
                        return Err(format!("mpv wid option failed: {}", api.error_text(wid_rc)));
                    }
                }
            }

            if !cfg.header_lines.is_empty() {
                let headers = format_http_header_fields(&cfg.header_lines);
                set_option_string(mpv, "http-header-fields", &headers);
            }
            if !cfg.lavf_options.is_empty() {
                set_option_string(mpv, "demuxer-lavf-o", &cfg.lavf_options);
            }

            let init_rc = unsafe { (api.initialize)(mpv) };
            if init_rc < 0 {
                return Err(format!("mpv_initialize failed: {}", api.error_text(init_rc)));
            }

            if profile.use_capture_render {
                let worker = capture_render::CaptureRenderWorker::start(
                    mpv,
                    container,
                    cfg.streaming_friendly,
                )?;
                if let Ok(mut cr) = self.capture_renderer.lock() {
                    *cr = Some(worker);
                }
            }

            let load_opts;
            let cmd_res = if cfg.initial_position_ms > 0 {
                load_opts = format!("start={:.3}", cfg.initial_position_ms as f64 / 1000.0);
                run_command(mpv, &["loadfile", &cfg.source_url, "replace", "-1", &load_opts])
            } else {
                run_command(mpv, &["loadfile", &cfg.source_url])
            };
            if let Err(err) = cmd_res {
                return Err(format!("mpv loadfile failed: {err}"));
            }
            set_property_flag(mpv, "pause", !cfg.play_when_ready);
        }

        Ok(())
    }

    fn start_event_thread(self: &Arc<Self>) {
        let weak = Arc::downgrade(self);
        if let Ok(handle) = thread::Builder::new()
            .name("nuvio-mpv-events".to_string())
            .spawn(move || {
                while let Some(player) = weak.upgrade() {
                    if player.stopping.load(Ordering::SeqCst) {
                        break;
                    }
                    let mpv = match player.mpv_state.lock() {
                        Ok(g) => g.mpv,
                        Err(_) => break,
                    };
                    if mpv.is_null() {
                        break;
                    }
                    let Ok(api) = mpv_api() else {
                        break;
                    };
                    let ev = unsafe { (api.wait_event)(mpv, 0.5) };
                    if ev.is_null() {
                        continue;
                    }
                    let (ev_id, ev_data) = unsafe { ((*ev).event_id, (*ev).data) };
                    if ev_id == MPV_EVENT_SHUTDOWN {
                        break;
                    }
                    match ev_id {
                        MPV_EVENT_LOG_MESSAGE if !ev_data.is_null() => {
                            let msg = unsafe { &*(ev_data as *const MpvEventLogMessage) };
                            let prefix = if msg.prefix.is_null() {
                                String::new()
                            } else {
                                unsafe { CStr::from_ptr(msg.prefix).to_string_lossy().into_owned() }
                            };
                            let text = if msg.text.is_null() {
                                String::new()
                            } else {
                                unsafe { CStr::from_ptr(msg.text).to_string_lossy().into_owned() }
                            };
                            if !text.is_empty() {
                                player.send_player_log(&prefix, msg.log_level, &text);
                            }
                        }
                        MPV_EVENT_START_FILE => {
                            if let Ok(mut st) = player.mpv_state.lock() {
                                st.cached_video_w = 0;
                                st.cached_video_h = 0;
                            }
                            player.sync_subtitle_track_override();
                        }
                        MPV_EVENT_VIDEO_RECONFIG => {
                            if let Ok(mut st) = player.mpv_state.lock() {
                                st.cached_video_w = 0;
                                st.cached_video_h = 0;
                            }
                            player.update_rtx_video_filter();
                            player.schedule_post_start_working_set_trim();
                        }
                        MPV_EVENT_PLAYBACK_RESTART => {
                            if let Ok(mut rb) = player.rebuffer_state.lock() {
                                rb.note_playback_started();
                            }
                            if player.initial_start_fade_pending.swap(false, Ordering::AcqRel)
                                && !player.logical_paused.load(Ordering::Acquire)
                            {
                                let target = player
                                    .target_volume_percent
                                    .lock()
                                    .map(|v| *v)
                                    .unwrap_or(100.0);
                                let gen = player.audio_fade_gen.fetch_add(1, Ordering::AcqRel) + 1;
                                if target > 0.5 {
                                    player.spawn_audio_fade(gen, 0.0, target, 420, false);
                                }
                            }
                            player.schedule_post_start_working_set_trim();
                        }
                        MPV_EVENT_END_FILE if !ev_data.is_null() => {
                            let end = unsafe { &*(ev_data as *const MpvEventEndFile) };
                            if end.reason == MPV_END_FILE_REASON_ERROR {
                                player.send_player_event("mpvEndFileError", end.error as f64);
                            }
                        }
                        _ => {}
                    }
                }
            })
        {
            if let Ok(mut ev_t) = self.event_thread.lock() {
                *ev_t = Some(handle);
            }
        }
    }

    fn schedule_post_start_working_set_trim(self: &Arc<Self>) {
        // Periodic mid-playback working-set eviction (K32EmptyWorkingSet) forcibly paged out hot
        // JVM/Skia/libmpv/GPU driver memory while a movie was actively playing, causing severe
        // page-fault stutter. Working set trimming is intentionally performed only on player exit.
        let _ = self.startup_trim_scheduled.swap(true, Ordering::SeqCst);
    }

    fn send_ui_task(self: &Arc<Self>, task: Box<dyn FnOnce() + Send>) {
        let msg_hwnd = self
            .message_hwnd
            .lock()
            .map(|m| m.as_hwnd())
            .unwrap_or(ptr::null_mut());
        let ui_tid = self.ui_thread_id.load(Ordering::SeqCst);
        if msg_hwnd.is_null() || unsafe { GetCurrentThreadId() } == ui_tid {
            task();
            return;
        }
        let done = Arc::new((Mutex::new(false), Condvar::new()));
        let done_clone = Arc::clone(&done);
        self.ui_tasks.push(Box::new(move || {
            task();
            let (m, cv) = &*done_clone;
            if let Ok(mut f) = m.lock() {
                *f = true;
                cv.notify_all();
            }
        }));
        let mut send_res: usize = 0;
        unsafe {
            SendMessageTimeoutW(
                msg_hwnd,
                WM_NUVIO_TASK,
                0,
                0,
                SMTO_ABORTIFHUNG | SMTO_NORMAL,
                UI_TASK_TIMEOUT_MS,
                &mut send_res,
            );
        }
        let (m, cv) = &*done;
        let deadline = Instant::now() + Duration::from_millis(UI_TASK_TIMEOUT_MS as u64);
        if let Ok(mut f) = m.lock() {
            while !*f {
                let now = Instant::now();
                if now >= deadline {
                    break;
                }
                match cv.wait_timeout(f, deadline - now) {
                    Ok((nf, res)) => {
                        f = nf;
                        if res.timed_out() {
                            break;
                        }
                    }
                    Err(_) => break,
                }
            }
        };
    }

    fn post_ui_task(self: &Arc<Self>, task: Box<dyn FnOnce() + Send>) {
        if self.shutting_down.load(Ordering::SeqCst) {
            return;
        }
        let msg_hwnd = self
            .message_hwnd
            .lock()
            .map(|m| m.as_hwnd())
            .unwrap_or(ptr::null_mut());
        if msg_hwnd.is_null() {
            return;
        }
        self.ui_tasks.push(task);
        unsafe {
            PostMessageW(msg_hwnd, WM_NUVIO_TASK, 0, 0);
        }
    }

    fn cleanup_ui_resources(&self) {
        if let Ok(m) = self.message_hwnd.lock() {
            let hwnd = m.as_hwnd();
            if !hwnd.is_null() {
                unsafe {
                    KillTimer(hwnd, NUVIO_TIMER_ID);
                }
            }
        }
        if let Ok(mut c) = self.container_hwnd.lock() {
            let hwnd = c.as_hwnd();
            *c = SendHwnd(0);
            capture_render::unregister_container(hwnd);
            if !hwnd.is_null() && unsafe { IsWindow(hwnd) } != 0 {
                unsafe {
                    DestroyWindow(hwnd);
                }
            }
        }
        if let Ok(mut m) = self.message_hwnd.lock() {
            let hwnd = m.as_hwnd();
            *m = SendHwnd(0);
            if !hwnd.is_null() && unsafe { IsWindow(hwnd) } != 0 {
                unsafe {
                    DestroyWindow(hwnd);
                }
            }
        }
    }

    fn shutdown(self: &Arc<Self>) {
        if self.shutting_down.swap(true, Ordering::SeqCst) {
            return;
        }

        let cont = self
            .container_hwnd
            .lock()
            .map(|c| c.as_hwnd())
            .unwrap_or(ptr::null_mut());
        if !cont.is_null() && unsafe { IsWindow(cont) } != 0 {
            unsafe {
                SetWindowPos(
                    cont,
                    ptr::null_mut(),
                    0,
                    0,
                    0,
                    0,
                    SWP_HIDEWINDOW
                        | SWP_NOMOVE
                        | SWP_NOSIZE
                        | SWP_NOZORDER
                        | SWP_NOACTIVATE
                        | SWP_ASYNCWINDOWPOS,
                );
            }
        }

        let self_for_ui = Arc::clone(self);
        self.send_ui_task(Box::new(move || {
            self_for_ui.cleanup_ui_resources();
            unsafe { PostQuitMessage(0) };
        }));

        self.stopping.store(true, Ordering::SeqCst);
        self.audio_fade_gen.fetch_add(1, Ordering::AcqRel);
        self.thumb_preview.shutdown();
        if let Ok(st) = self.mpv_state.lock() {
            if !st.mpv.is_null() {
                if let Ok(api) = mpv_api() {
                    unsafe {
                        (api.wakeup)(st.mpv);
                    }
                }
            }
        }
        let ev_handle = self.event_thread.lock().ok().and_then(|mut g| g.take());
        join_or_detach(ev_handle);

        let cr_worker = self.capture_renderer.lock().ok().and_then(|mut g| g.take());
        if let Some(mut worker) = cr_worker {
            worker.stop_and_join();
        }

        if let Ok(mut st) = self.mpv_state.lock() {
            if !st.mpv.is_null() {
                let handle = st.mpv;
                st.mpv = ptr::null_mut();
                if let Ok(api) = mpv_api() {
                    unsafe {
                        (api.terminate_destroy)(handle);
                    }
                }
            }
        }
        let _ = trim_process_working_set();
        cleanup_stale_demuxer_cache();

        let ui_tid = self.ui_thread_id.load(Ordering::SeqCst);
        if unsafe { GetCurrentThreadId() } != ui_tid {
            let ui_handle = self.ui_thread.lock().ok().and_then(|mut g| g.take());
            join_or_detach(ui_handle);
        }

        let sink_opt = self.sink.lock().ok().and_then(|mut g| g.take());
        if let Some(sink) = sink_opt {
            unsafe {
                let (env, attached) = get_env_did_attach(sink.vm, true);
                if !env.is_null() && !sink.event_sink.is_null() {
                    let vt = &*(*env).functions;
                    (vt.DeleteGlobalRef)(env, sink.event_sink);
                }
                if attached {
                    detach_current_thread(sink.vm);
                }
            }
        }
    }

    fn layout_native_subviews(&self) {
        let host = self
            .host_hwnd
            .lock()
            .map(|h| h.as_hwnd())
            .unwrap_or(ptr::null_mut());
        let cont = self
            .container_hwnd
            .lock()
            .map(|c| c.as_hwnd())
            .unwrap_or(ptr::null_mut());
        if host.is_null() || unsafe { IsWindow(host) } == 0 {
            return;
        }
        let mut bounds = Rect::default();
        unsafe {
            let root = GetAncestor(host, GA_ROOT);
            let in_pip = has_pip_subclass(root);
            if in_pip {
                GetClientRect(root, &mut bounds);
                let rw = (bounds.right - bounds.left).max(1);
                let rh = (bounds.bottom - bounds.top).max(1);
                SetWindowPos(
                    host,
                    ptr::null_mut(),
                    0,
                    0,
                    rw,
                    rh,
                    SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOCOPYBITS,
                );
            } else {
                GetClientRect(host, &mut bounds);
            }
            let w = (bounds.right - bounds.left).max(1);
            let h = (bounds.bottom - bounds.top).max(1);
            if !cont.is_null() && IsWindow(cont) != 0 {
                if !in_pip && self.compose_video_mode.load(Ordering::SeqCst) {
                    if let Ok(cr) = self.capture_renderer.lock() {
                        if let Some(ref worker) = *cr {
                            worker.set_compose_mode(true);
                        }
                    }
                    if IsWindowVisible(cont) != 0 {
                        SetWindowPos(
                            cont,
                            ptr::null_mut(),
                            0,
                            0,
                            0,
                            0,
                            SWP_HIDEWINDOW | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE,
                        );
                    }
                } else {
                    SetWindowPos(
                        cont,
                        HWND_TOP,
                        0,
                        0,
                        w,
                        h,
                        SWP_SHOWWINDOW | SWP_NOACTIVATE | SWP_NOCOPYBITS,
                    );
                    if let Ok(cr) = self.capture_renderer.lock() {
                        if let Some(ref worker) = *cr {
                            worker.set_compose_mode(false);
                            worker.notify_resized(w, h);
                        }
                    }
                }
            }
        }
    }

    fn layout_native_subviews_async(self: &Arc<Self>) {
        if self.layout_pending.swap(true, Ordering::SeqCst) {
            return;
        }
        let weak = Arc::downgrade(self);
        self.post_ui_task(Box::new(move || {
            if let Some(p) = weak.upgrade() {
                p.layout_pending.store(false, Ordering::SeqCst);
                if !p.shutting_down.load(Ordering::SeqCst) {
                    p.layout_native_subviews();
                }
            }
        }));
    }

    fn reparent_surface(self: &Arc<Self>, new_host: Hwnd) {
        if new_host.is_null() || unsafe { IsWindow(new_host) } == 0 {
            return;
        }
        let new_host_wrap = SendHwnd::from_hwnd(new_host);
        let self_clone = Arc::clone(self);
        self.send_ui_task(Box::new(move || {
            if self_clone.shutting_down.load(Ordering::SeqCst) {
                return;
            }
            let nh = new_host_wrap.as_hwnd();
            if unsafe { IsWindow(nh) } == 0 {
                return;
            }
            let cont = self_clone
                .container_hwnd
                .lock()
                .map(|c| c.as_hwnd())
                .unwrap_or(ptr::null_mut());
            if cont.is_null() {
                return;
            }
            if let Ok(mut h) = self_clone.host_hwnd.lock() {
                *h = new_host_wrap;
            }
            unsafe {
                let entering_pip = has_pip_subclass(GetAncestor(nh, GA_ROOT));
                let next_compose = if entering_pip {
                    false
                } else {
                    self_clone.streaming_friendly
                };
                self_clone
                    .compose_video_mode
                    .store(next_compose, Ordering::SeqCst);
                if let Ok(cr) = self_clone.capture_renderer.lock() {
                    if let Some(ref worker) = *cr {
                        worker.set_compose_mode(next_compose);
                    }
                }
                let host_style = GetWindowLongPtrW(nh, GWL_STYLE);
                SetWindowLongPtrW(nh, GWL_STYLE, host_style | WS_CLIPCHILDREN);
                SetParent(cont, nh);
                let style = (GetWindowLongPtrW(cont, GWL_STYLE) | WS_CHILD) & !WS_POPUP;
                SetWindowLongPtrW(cont, GWL_STYLE, style);
                self_clone.layout_native_subviews();
                ShowWindow(cont, if next_compose { SW_HIDE } else { SW_SHOW });
            }
        }));
    }

    fn begin_window_drag(&self) {
        let cont = self
            .container_hwnd
            .lock()
            .map(|c| c.as_hwnd())
            .unwrap_or(ptr::null_mut());
        let host = self
            .host_hwnd
            .lock()
            .map(|h| h.as_hwnd())
            .unwrap_or(ptr::null_mut());
        let anchor = if !cont.is_null() { cont } else { host };
        if anchor.is_null() {
            return;
        }
        unsafe {
            let root = GetAncestor(anchor, GA_ROOT);
            if root.is_null() || IsWindow(root) == 0 {
                return;
            }
            ReleaseCapture();
            let mut pt = Point::default();
            GetCursorPos(&mut pt);
            let lparam = ((pt.y & 0xFFFF) << 16) | (pt.x & 0xFFFF);
            PostMessageW(root, WM_NCLBUTTONDOWN, HTCAPTION, lparam as isize);
        }
    }

    fn request_focus(&self) {
        let host = self
            .host_hwnd
            .lock()
            .map(|h| h.as_hwnd())
            .unwrap_or(ptr::null_mut());
        if !host.is_null() && unsafe { IsWindow(host) } != 0 {
            unsafe {
                SetFocus(host);
            }
        }
    }

    fn spawn_audio_fade(
        self: &Arc<Self>,
        gen: u64,
        start_vol: f64,
        target_vol: f64,
        duration_ms: u64,
        pause_at_end: bool,
    ) {
        let weak = Arc::downgrade(self);
        let _ = thread::Builder::new()
            .name("nuvio-audio-fade".to_string())
            .spawn(move || {
                let start = Instant::now();
                let dur = Duration::from_millis(duration_ms.max(1));
                loop {
                    let Some(player) = weak.upgrade() else {
                        return;
                    };
                    if player.stopping.load(Ordering::Acquire)
                        || player.shutting_down.load(Ordering::Acquire)
                        || player.audio_fade_gen.load(Ordering::Acquire) != gen
                    {
                        return;
                    }
                    let elapsed = start.elapsed();
                    if elapsed >= dur {
                        if let Ok(st) = player.mpv_state.lock() {
                            if !st.mpv.is_null() {
                                set_property_f64(st.mpv, "volume", target_vol.clamp(0.0, MAX_VOLUME_PERCENT));
                                if pause_at_end {
                                    set_property_flag(st.mpv, "pause", true);
                                }
                            }
                        }
                        if pause_at_end {
                            player.pause_fade_active.store(false, Ordering::Release);
                        }
                        return;
                    }
                    let frac = (elapsed.as_secs_f64() / dur.as_secs_f64()).clamp(0.0, 1.0);
                    let vol = compute_audio_fade_volume(start_vol, target_vol, frac);
                    if let Ok(st) = player.mpv_state.lock() {
                        if !st.mpv.is_null() {
                            set_property_f64(st.mpv, "volume", vol);
                        }
                    }
                    thread::sleep(Duration::from_millis(8));
                }
            });
    }

    fn set_paused(self: &Arc<Self>, paused: bool) {
        if paused {
            self.initial_start_fade_pending.store(false, Ordering::Release);
            self.logical_paused.store(true, Ordering::Release);
            let gen = self.audio_fade_gen.fetch_add(1, Ordering::AcqRel) + 1;
            let fade_from = {
                let Ok(st) = self.mpv_state.lock() else {
                    return;
                };
                let already_paused = get_property_flag(st.mpv, "pause", false);
                let cur_vol = get_property_f64(st.mpv, "volume", 0.0);
                let core_idle = get_property_flag(st.mpv, "core-idle", true);
                if already_paused || core_idle || cur_vol <= 0.5 || self.stopping.load(Ordering::Acquire) {
                    self.pause_fade_active.store(false, Ordering::Release);
                    set_property_flag(st.mpv, "pause", true);
                    None
                } else {
                    self.pause_fade_active.store(true, Ordering::Release);
                    Some(cur_vol)
                }
            };
            if let Some(start_vol) = fade_from {
                self.spawn_audio_fade(gen, start_vol, 0.0, 180, true);
            }
        } else {
            self.logical_paused.store(false, Ordering::Release);
            self.pause_fade_active.store(false, Ordering::Release);
            let gen = self.audio_fade_gen.fetch_add(1, Ordering::AcqRel) + 1;
            let target = self
                .target_volume_percent
                .lock()
                .map(|v| *v)
                .unwrap_or(100.0)
                .clamp(0.0, MAX_VOLUME_PERCENT);
            if self.initial_start_fade_pending.load(Ordering::Acquire) {
                if let Ok(st) = self.mpv_state.lock() {
                    set_property_flag(st.mpv, "pause", false);
                }
                return;
            }
            let fade_start = {
                let Ok(st) = self.mpv_state.lock() else {
                    return;
                };
                let was_paused = get_property_flag(st.mpv, "pause", true);
                let cur_vol = get_property_f64(st.mpv, "volume", 0.0);
                let start_vol = if was_paused { 0.0 } else { cur_vol };
                if was_paused {
                    set_property_f64(st.mpv, "volume", 0.0);
                    set_property_flag(st.mpv, "pause", false);
                }
                if target > 0.5 && (target - start_vol).abs() > 0.5 && !self.stopping.load(Ordering::Acquire) {
                    Some(start_vol)
                } else {
                    set_property_f64(st.mpv, "volume", target);
                    None
                }
            };
            if let Some(start_vol) = fade_start {
                self.spawn_audio_fade(gen, start_vol, target, 260, false);
            }
        }
    }

    fn is_paused(&self) -> bool {
        if self.pause_fade_active.load(Ordering::Acquire) {
            return true;
        }
        self.mpv_state
            .lock()
            .map(|st| get_property_flag(st.mpv, "pause", true))
            .unwrap_or(true)
    }

    fn seek_to_ms(&self, position_ms: i64) {
        if let Ok(st) = self.mpv_state.lock() {
            if let Ok(mut rb) = self.rebuffer_state.lock() {
                rb.note_seek();
                if rb.is_local_p2p && (rb.applied_wait_secs - 1.5).abs() >= 0.05 {
                    rb.applied_wait_secs = 1.5;
                    set_property_string(st.mpv, "cache-pause-wait", "1.5");
                }
            }
            let sec = format!("{:.3}", (position_ms as f64 / 1000.0).max(0.0));
            let _ = run_command(st.mpv, &["seek", &sec, select_absolute_seek_flags()]);
        }
    }

    fn seek_by_ms(&self, offset_ms: i64) {
        if let Ok(st) = self.mpv_state.lock() {
            if let Ok(mut rb) = self.rebuffer_state.lock() {
                rb.note_seek();
                if rb.is_local_p2p && (rb.applied_wait_secs - 1.5).abs() >= 0.05 {
                    rb.applied_wait_secs = 1.5;
                    set_property_string(st.mpv, "cache-pause-wait", "1.5");
                }
            }
            let sec = format!("{:.3}", offset_ms as f64 / 1000.0);
            let _ = run_command(st.mpv, &["seek", &sec, select_relative_seek_flags(offset_ms)]);
        }
    }

    fn set_speed(&self, speed: f64) {
        if let Ok(st) = self.mpv_state.lock() {
            set_property_f64(st.mpv, "speed", speed.clamp(0.25, 4.0));
        }
    }

    fn speed(&self) -> f64 {
        self.mpv_state
            .lock()
            .map(|st| get_property_f64(st.mpv, "speed", 1.0))
            .unwrap_or(1.0)
    }

    fn adjust_volume(&self, delta: f64) {
        let next = if let Ok(mut target) = self.target_volume_percent.lock() {
            *target = (*target + delta).clamp(0.0, MAX_VOLUME_PERCENT);
            *target
        } else {
            return;
        };
        if !self.initial_start_fade_pending.load(Ordering::Acquire)
            && !self.pause_fade_active.load(Ordering::Acquire)
        {
            self.audio_fade_gen.fetch_add(1, Ordering::AcqRel);
            if let Ok(st) = self.mpv_state.lock() {
                set_property_f64(st.mpv, "volume", next);
            }
        }
    }

    fn set_volume(&self, level: f64) {
        let next = (level * 100.0).clamp(0.0, MAX_VOLUME_PERCENT);
        if let Ok(mut target) = self.target_volume_percent.lock() {
            *target = next;
        }
        if !self.initial_start_fade_pending.load(Ordering::Acquire)
            && !self.pause_fade_active.load(Ordering::Acquire)
        {
            self.audio_fade_gen.fetch_add(1, Ordering::AcqRel);
            if let Ok(st) = self.mpv_state.lock() {
                set_property_f64(st.mpv, "volume", next);
            }
        }
    }

    fn volume(&self) -> f64 {
        self.target_volume_percent
            .lock()
            .map(|v| (*v).clamp(0.0, MAX_VOLUME_PERCENT) / 100.0)
            .unwrap_or(1.0)
    }

    fn snapshot_packed(self: &Arc<Self>, include_p2p_bytes: bool) -> [i64; 9] {
        let mut need_fade_fallback = false;
        let out = {
            let Ok(mut st) = self.mpv_state.lock() else {
                return [1, 0, 0, 0, 1000, 0, 0, -1, -1];
            };
            if st.mpv.is_null() {
                return [1, 0, 0, 0, 1000, 0, 0, -1, -1];
            }
            let mpv_paused = get_property_flag(st.mpv, "pause", true);
            let eof = get_property_flag(st.mpv, "eof-reached", false);
            let core_idle = get_property_flag(st.mpv, "core-idle", true);
            let buffering = get_property_flag(st.mpv, "paused-for-cache", false);
            let seeking = get_property_flag(st.mpv, "seeking", false);
            let duration = get_property_f64(st.mpv, "duration", 0.0);
            let tracks = get_property_i64(st.mpv, "track-list/count", 0);
            let file_ready = (duration.is_finite() && duration > 0.0) || tracks > 0;
            if file_ready && !eof {
                let cache_dur = get_property_f64(st.mpv, "demuxer-cache-duration", 0.0);
                let buffered_ahead_secs = if cache_dur.is_finite() && cache_dur > 0.0 {
                    cache_dur
                } else {
                    0.0
                };
                if let Ok(mut rb) = self.rebuffer_state.lock() {
                    if let Some(next_wait) =
                        rb.update_and_next_wait(buffering && !seeking, buffered_ahead_secs)
                    {
                        let wait_str = format!("{next_wait:.1}");
                        set_property_string(st.mpv, "cache-pause-wait", &wait_str);
                    }
                }
            }
            let effective_paused = self.pause_fade_active.load(Ordering::Acquire) || mpv_paused;
            let is_loading =
                compute_is_loading(file_ready, effective_paused, eof, core_idle, buffering, seeking);

            let raw_pos = {
                let p = get_property_f64(st.mpv, "time-pos", 0.0);
                if p.is_finite() {
                    p.max(0.0)
                } else {
                    0.0
                }
            };
            let eff_pos = if self.initial_start_seconds > 0.0 && raw_pos + 5.0 < self.initial_start_seconds
            {
                self.initial_start_seconds
            } else {
                raw_pos
            };
            let cache_time = get_property_f64(st.mpv, "demuxer-cache-time", 0.0);
            let cache_duration = get_property_f64(st.mpv, "demuxer-cache-duration", 0.0);
            let ahead = resolve_buffered_ahead_secs(raw_pos, eff_pos, cache_time, cache_duration);

            let duration_ms = if duration.is_finite() {
                (duration * 1000.0).round() as i64
            } else {
                0
            };
            let position_ms = (raw_pos * 1000.0).round() as i64;
            let buffered_ms = ((raw_pos + ahead).max(0.0) * 1000.0).round() as i64;
            let speed = get_property_f64(st.mpv, "speed", 1.0);
            let speed_milli = if speed.is_finite() {
                (speed * 1000.0).round() as i64
            } else {
                1000
            };

            if st.cached_video_w <= 0 || st.cached_video_h <= 0 {
                let mut w = get_property_i64(st.mpv, "video-out-params/dw", 0) as i32;
                let mut h = get_property_i64(st.mpv, "video-out-params/dh", 0) as i32;
                if w <= 0 || h <= 0 {
                    w = get_property_i64(st.mpv, "video-params/w", 0) as i32;
                    h = get_property_i64(st.mpv, "video-params/h", 0) as i32;
                }
                if w > 0 && h > 0 {
                    st.cached_video_w = w;
                    st.cached_video_h = h;
                }
            }

            let (stream_pos, cache_fw) = if include_p2p_bytes {
                (
                    get_property_i64(st.mpv, "stream-pos", -1),
                    get_property_i64(st.mpv, "demuxer-cache-state/fw-bytes", -1),
                )
            } else {
                (-1, -1)
            };

            if !mpv_paused
                && !core_idle
                && !seeking
                && file_ready
                && raw_pos > 0.05
                && !self.logical_paused.load(Ordering::Acquire)
                && self.initial_start_fade_pending.swap(false, Ordering::AcqRel)
            {
                need_fade_fallback = true;
            }

            let mut flags = 0i64;
            if is_loading {
                flags |= 1;
            }
            if eof {
                flags |= 2;
            }
            if effective_paused {
                flags |= 4;
            }
            if seeking {
                flags |= 8;
            }
            [
                flags,
                duration_ms,
                position_ms,
                buffered_ms,
                speed_milli,
                st.cached_video_w as i64,
                st.cached_video_h as i64,
                stream_pos,
                cache_fw,
            ]
        };

        if need_fade_fallback {
            let target = self
                .target_volume_percent
                .lock()
                .map(|v| *v)
                .unwrap_or(100.0);
            let gen = self.audio_fade_gen.fetch_add(1, Ordering::AcqRel) + 1;
            if target > 0.5 {
                self.spawn_audio_fade(gen, 0.0, target, 420, false);
            }
        }
        out
    }

    fn set_resize_mode(&self, mode: i32) {
        if let Ok(st) = self.mpv_state.lock() {
            match mode {
                1 | 2 => {
                    set_property_string(st.mpv, "keepaspect", "yes");
                    set_property_string(st.mpv, "panscan", "1.0");
                    set_property_string(st.mpv, "video-unscaled", "no");
                }
                3 => {
                    set_property_string(st.mpv, "keepaspect", "no");
                    set_property_string(st.mpv, "panscan", "0.0");
                    set_property_string(st.mpv, "video-unscaled", "no");
                }
                _ => {
                    set_property_string(st.mpv, "keepaspect", "yes");
                    set_property_string(st.mpv, "panscan", "0.0");
                    set_property_string(st.mpv, "video-unscaled", "no");
                }
            }
        }
    }

    fn duration_ms(&self) -> i64 {
        let d = self
            .mpv_state
            .lock()
            .map(|st| get_property_f64(st.mpv, "duration", 0.0))
            .unwrap_or(0.0);
        if d.is_finite() {
            (d * 1000.0).round() as i64
        } else {
            0
        }
    }

    fn position_ms(&self) -> i64 {
        let p = self
            .mpv_state
            .lock()
            .map(|st| get_property_f64(st.mpv, "time-pos", 0.0))
            .unwrap_or(0.0);
        if p.is_finite() {
            (p * 1000.0).round() as i64
        } else {
            0
        }
    }

    fn buffered_position_ms(&self) -> i64 {
        let Ok(st) = self.mpv_state.lock() else {
            return 0;
        };
        let raw_pos = {
            let p = get_property_f64(st.mpv, "time-pos", 0.0);
            if p.is_finite() {
                p.max(0.0)
            } else {
                0.0
            }
        };
        let eff_pos = if self.initial_start_seconds > 0.0 && raw_pos + 5.0 < self.initial_start_seconds
        {
            self.initial_start_seconds
        } else {
            raw_pos
        };
        let cache_time = get_property_f64(st.mpv, "demuxer-cache-time", 0.0);
        let cache_duration = get_property_f64(st.mpv, "demuxer-cache-duration", 0.0);
        let ahead = resolve_buffered_ahead_secs(raw_pos, eff_pos, cache_time, cache_duration);
        ((raw_pos + ahead).max(0.0) * 1000.0).round() as i64
    }

    fn is_ended(&self) -> bool {
        self.mpv_state
            .lock()
            .map(|st| get_property_flag(st.mpv, "eof-reached", false))
            .unwrap_or(false)
    }

    fn is_loading(&self) -> bool {
        let Ok(st) = self.mpv_state.lock() else {
            return true;
        };
        let paused = get_property_flag(st.mpv, "pause", true);
        let eof = get_property_flag(st.mpv, "eof-reached", false);
        let idle = get_property_flag(st.mpv, "core-idle", true);
        let buffering = get_property_flag(st.mpv, "paused-for-cache", false);
        let seeking = get_property_flag(st.mpv, "seeking", false);
        let duration = get_property_f64(st.mpv, "duration", 0.0);
        let tracks = get_property_i64(st.mpv, "track-list/count", 0);
        let file_ready = (duration.is_finite() && duration > 0.0) || tracks > 0;
        if file_ready && !eof {
            let cache_dur = get_property_f64(st.mpv, "demuxer-cache-duration", 0.0);
            let buffered_ahead_secs = if cache_dur.is_finite() && cache_dur > 0.0 {
                cache_dur
            } else {
                0.0
            };
            if let Ok(mut rb) = self.rebuffer_state.lock() {
                if let Some(next_wait) = rb.update_and_next_wait(buffering && !seeking, buffered_ahead_secs) {
                    let wait_str = format!("{next_wait:.1}");
                    set_property_string(st.mpv, "cache-pause-wait", &wait_str);
                }
            }
        }
        compute_is_loading(file_ready, paused, eof, idle, buffering, seeking)
    }

    fn string_property(&self, name: &str) -> String {
        self.mpv_state
            .lock()
            .map(|st| get_property_string(st.mpv, name, ""))
            .unwrap_or_default()
    }

    pub fn set_string_property(&self, name: &str, value: &str) {
        if self.shutting_down.load(Ordering::SeqCst) || name.is_empty() {
            return;
        }
        if let Ok(st) = self.mpv_state.lock() {
            if !st.mpv.is_null() {
                set_property_string(st.mpv, name, value);
            }
        }
    }

    fn set_compose_video_mode(self: &Arc<Self>, enabled: bool) {
        let effective = enabled && self.streaming_friendly;
        self.compose_video_mode.store(effective, Ordering::SeqCst);
        if let Ok(cr) = self.capture_renderer.lock() {
            if let Some(ref worker) = *cr {
                worker.set_compose_mode(effective);
            }
        }
        self.layout_native_subviews_async();
    }

    fn set_capture_target_size(&self, width: i32, height: i32) {
        if width < 16 || height < 16 {
            return;
        }
        if let Ok(cr) = self.capture_renderer.lock() {
            if let Some(ref worker) = *cr {
                worker.notify_resized(width, height);
            }
        }
    }

    fn copy_capture_frame(
        &self,
        last_seq: u64,
        dst_ptr: *mut u8,
        dst_w: i32,
        dst_h: i32,
    ) -> (i64, i32, i32, u64) {
        let shared = {
            let Ok(cr) = self.capture_renderer.lock() else {
                return (0, 0, 0, 0);
            };
            let Some(ref worker) = *cr else {
                return (0, 0, 0, 0);
            };
            worker.copy_front_frame(last_seq, dst_ptr, dst_w, dst_h)
        };
        shared
    }

    fn wait_for_capture_frame(&self, last_seq: u64, timeout_ms: i32) -> i64 {
        let shared = {
            let Ok(cr) = self.capture_renderer.lock() else {
                return 0;
            };
            let Some(ref worker) = *cr else {
                return 0;
            };
            worker.shared_handle()
        };
        shared.wait_for_frame(last_seq, timeout_ms) as i64
    }

    fn enable_zero_copy_capture(&self, dxgi_adapter_ptr: usize) -> bool {
        let Ok(cr) = self.capture_renderer.lock() else {
            return false;
        };
        let Some(ref worker) = *cr else {
            return false;
        };
        worker.enable_zero_copy(dxgi_adapter_ptr)
    }

    fn disable_zero_copy_capture(&self) {
        if let Ok(cr) = self.capture_renderer.lock() {
            if let Some(ref worker) = *cr {
                worker.disable_zero_copy();
            }
        }
    }

    fn is_zero_copy_capture_active(&self) -> bool {
        let Ok(cr) = self.capture_renderer.lock() else {
            return false;
        };
        let Some(ref worker) = *cr else {
            return false;
        };
        worker.is_zero_copy_active()
    }

    fn get_zero_copy_frame_meta(&self, last_seq: u64) -> (i64, capture_render::SharedGpuFrameMeta) {
        let Ok(cr) = self.capture_renderer.lock() else {
            return (-1, capture_render::SharedGpuFrameMeta::default());
        };
        let Some(ref worker) = *cr else {
            return (-1, capture_render::SharedGpuFrameMeta::default());
        };
        worker.get_zero_copy_frame(last_seq)
    }

    fn audio_tracks_json(&self) -> String {
        self.tracks_json_for_type("audio")
    }

    fn subtitle_tracks_json(&self) -> String {
        self.tracks_json_for_type("sub")
    }

    fn tracks_json_for_type(&self, wanted_type: &str) -> String {
        let Ok(st) = self.mpv_state.lock() else {
            return "[]".to_string();
        };
        let count = get_property_i64(st.mpv, "track-list/count", 0);
        let mut json = String::from("[");
        let mut logical_index = 0i32;
        let mut first = true;
        for index in 0..count {
            let prefix = format!("track-list/{index}");
            let ttype = get_property_string(st.mpv, &format!("{prefix}/type"), "");
            if ttype != wanted_type {
                continue;
            }
            let track_id = get_property_i64(
                st.mpv,
                &format!("{prefix}/id"),
                (logical_index + 1) as i64,
            );
            let title = get_property_string(st.mpv, &format!("{prefix}/title"), "").trim().to_string();
            let language = get_property_string(st.mpv, &format!("{prefix}/lang"), "").trim().to_string();
            let codec = get_property_string(st.mpv, &format!("{prefix}/codec"), "").trim().to_string();
            let decoder_desc = get_property_string(st.mpv, &format!("{prefix}/decoder-desc"), "")
                .trim()
                .to_string();
            let channels = get_property_string(st.mpv, &format!("{prefix}/demux-channels"), "")
                .trim()
                .to_string();
            let channel_count = get_property_i64(st.mpv, &format!("{prefix}/demux-channel-count"), 0) as i32;
            let selected = get_property_flag(st.mpv, &format!("{prefix}/selected"), false);
            let forced = get_property_flag(st.mpv, &format!("{prefix}/forced"), false);
            let label = format_track_title(
                &ttype,
                logical_index,
                &title,
                &language,
                &codec,
                &decoder_desc,
                &channels,
                channel_count,
            );

            if !first {
                json.push(',');
            }
            first = false;
            json.push('{');
            json.push_str(&format!("\"index\":{logical_index},"));
            json.push_str(&format!("\"id\":\"{}\",", json_escape(&track_id.to_string())));
            json.push_str(&format!("\"label\":\"{}\",", json_escape(&label)));
            json.push_str(&format!("\"language\":\"{}\",", json_escape(&language)));
            json.push_str(&format!("\"codec\":\"{}\",", json_escape(&codec)));
            json.push_str(&format!(
                "\"selected\":{},",
                if selected { "true" } else { "false" }
            ));
            json.push_str(&format!(
                "\"forced\":{}",
                if forced { "true" } else { "false" }
            ));
            json.push('}');
            logical_index += 1;
        }
        json.push(']');
        json
    }

    fn select_audio_track_id(&self, track_id: i32) {
        if let Ok(st) = self.mpv_state.lock() {
            set_property_i64(st.mpv, "aid", track_id as i64);
        }
    }

    fn set_audio_languages(&self, languages: &str) {
        if let Ok(st) = self.mpv_state.lock() {
            set_property_string(st.mpv, "alang", languages);
            set_property_string(st.mpv, "aid", "auto");
        }
    }

    fn select_subtitle_track_id(&self, track_id: i32) {
        if let Ok(st) = self.mpv_state.lock() {
            if track_id < 0 {
                set_property_string(st.mpv, "sid", "no");
            } else {
                set_property_i64(st.mpv, "sid", track_id as i64);
            }
        }
    }

    fn add_subtitle_url(&self, url: &str) {
        if url.is_empty() {
            return;
        }
        if let Ok(st) = self.mpv_state.lock() {
            let _ = run_command(st.mpv, &["sub-add", url, "select"]);
        }
    }

    fn remove_external_subtitle_tracks(&self) {
        if let Ok(st) = self.mpv_state.lock() {
            let count = get_property_i64(st.mpv, "track-list/count", 0);
            for index in (0..count).rev() {
                let prefix = format!("track-list/{index}");
                let ttype = get_property_string(st.mpv, &format!("{prefix}/type"), "");
                let external = get_property_flag(st.mpv, &format!("{prefix}/external"), false);
                if ttype == "sub" && external {
                    let tid = get_property_i64(st.mpv, &format!("{prefix}/id"), -1);
                    if tid >= 0 {
                        let _ = run_command(st.mpv, &["sub-remove", &tid.to_string()]);
                    }
                }
            }
        }
    }

    fn remove_external_subtitles(&self) {
        self.remove_external_subtitle_tracks();
        if let Ok(st) = self.mpv_state.lock() {
            set_property_string(st.mpv, "sid", "no");
        }
    }

    fn remove_external_subtitles_and_select(&self, track_id: i32) {
        self.remove_external_subtitle_tracks();
        self.select_subtitle_track_id(track_id);
    }

    fn set_subtitle_visible(&self, visible: bool) {
        if let Ok(st) = self.mpv_state.lock() {
            set_property_string(st.mpv, "sub-visibility", if visible { "yes" } else { "no" });
        }
    }

    fn set_subtitle_delay_ms(&self, delay_ms: i32) {
        if let Ok(st) = self.mpv_state.lock() {
            let clamped = delay_ms.clamp(-60000, 60000);
            set_property_f64(st.mpv, "sub-delay", clamped as f64 / 1000.0);
        }
    }

    fn frame_step(&self, forward: bool) -> bool {
        if self.shutting_down.load(Ordering::SeqCst) {
            return false;
        }
        let Ok(st) = self.mpv_state.lock() else {
            return false;
        };
        if st.mpv.is_null() {
            return false;
        }
        let cmd = if forward { "frame-step" } else { "frame-back-step" };
        mpv::run_command(st.mpv, &[cmd]).is_ok()
    }

    fn take_screenshot(&self, output_path: &str, include_subtitles: bool) -> bool {
        if self.shutting_down.load(Ordering::SeqCst) || output_path.is_empty() {
            return false;
        }
        let Ok(st) = self.mpv_state.lock() else {
            return false;
        };
        if st.mpv.is_null() {
            return false;
        }
        set_property_string(st.mpv, "screenshot-format", "png");
        set_property_string(st.mpv, "screenshot-png-compression", "4");
        let mode = if include_subtitles { "subtitles" } else { "video" };
        mpv::run_command(st.mpv, &["screenshot-to-file", output_path, mode]).is_ok()
    }

    fn capture_screenshot_bgra(&self, include_subtitles: bool) -> Option<(i32, i32, Vec<u8>)> {
        if self.shutting_down.load(Ordering::SeqCst) {
            return None;
        }
        let Ok(cr) = self.capture_renderer.lock() else {
            return None;
        };
        let Some(ref worker) = *cr else {
            return None;
        };
        worker.capture_screenshot_bgra(include_subtitles)
    }

    fn apply_subtitle_appearance(
        &self,
        font: &str,
        fonts_dir: &str,
        shadow_color: &str,
        shadow_offset: f64,
        shadow_blur: f64,
    ) {
        if let Ok(st) = self.mpv_state.lock() {
            if !fonts_dir.is_empty() {
                set_property_string(st.mpv, "sub-fonts-dir", fonts_dir);
            }
            set_property_string(st.mpv, "sub-font", font);
            set_property_string(st.mpv, "sub-shadow-color", shadow_color);
            set_property_f64(st.mpv, "sub-shadow-offset", shadow_offset);
            set_property_f64(st.mpv, "sub-blur", shadow_blur);
        }
    }

    fn sync_subtitle_track_override(&self) {
        let Ok(mut style) = self.subtitle_style.lock() else {
            return;
        };
        if !style.has_applied {
            return;
        }
        let _ = self.sync_subtitle_track_override_locked(&mut style, false);
    }

    fn sync_subtitle_track_override_locked(&self, style: &mut SubtitleStyleCache, force: bool) -> bool {
        let Ok(st) = self.mpv_state.lock() else {
            return false;
        };
        let sub_codec = get_property_string(st.mpv, "current-tracks/sub/codec", "")
            .trim()
            .to_ascii_lowercase();
        let is_ass = sub_codec == "ass" || sub_codec == "ssa";
        let ass_scale = style.font_size / 54.0;
        let ass_override = if !is_ass {
            "no".to_string()
        } else if !style.use_libass {
            "force".to_string()
        } else if (ass_scale - 1.0).abs() <= 0.001 {
            "no".to_string()
        } else {
            "scale".to_string()
        };
        let effective_scale = if ass_override == "scale" { ass_scale } else { 1.0 };
        let effective_pos = if ass_override == "scale" {
            100
        } else {
            style.raw_position
        };
        let style_override = if ass_override == "force" {
            if style.bold {
                "Bold=1".to_string()
            } else {
                "Bold=0".to_string()
            }
        } else {
            String::new()
        };

        let override_changed = force || style.ass_override != ass_override;
        let style_override_changed = force || override_changed || style.ass_style_override != style_override;
        let scale_changed = force || (style.scale - effective_scale).abs() > 1e-6;
        let pos_changed = force || style.position != effective_pos;

        if override_changed {
            set_property_string(st.mpv, "sub-ass-override", &ass_override);
        }
        if style_override_changed {
            if style_override.is_empty() {
                let _ = run_command(st.mpv, &["change-list", "sub-ass-style-overrides", "clr", ""]);
            } else {
                let _ = run_command(
                    st.mpv,
                    &["change-list", "sub-ass-style-overrides", "set", &style_override],
                );
            }
        }
        if scale_changed {
            set_property_f64(st.mpv, "sub-scale", effective_scale);
        }
        if pos_changed {
            set_property_i64(st.mpv, "sub-pos", effective_pos);
        }

        style.track_codec = sub_codec;
        style.ass_override = ass_override;
        style.ass_style_override = style_override;
        style.scale = effective_scale;
        style.position = effective_pos;
        override_changed
    }

    #[allow(clippy::too_many_arguments)]
    fn apply_subtitle_style(
        &self,
        text_color: &str,
        background_color: &str,
        outline_color: &str,
        outline_size: f64,
        bold: bool,
        font_size: f64,
        sub_pos: i32,
        use_libass: bool,
        strip_sdh: bool,
    ) {
        let Ok(mut style) = self.subtitle_style.lock() else {
            return;
        };
        let size = font_size.clamp(18.0, 120.0);
        let position = (sub_pos as i64).clamp(0, 150);
        let outline = outline_size.clamp(0.0, 8.0);
        let res_text = if text_color.is_empty() {
            "#FFFFFFFF"
        } else {
            text_color
        };
        let res_bg = if background_color.is_empty() {
            "#00000000"
        } else {
            background_color
        };
        let res_outline = if outline_color.is_empty() {
            "#FF000000"
        } else {
            outline_color
        };

        let first = !style.has_applied;
        let mode_changed = first || style.use_libass != use_libass;
        let size_changed = first || (style.font_size - size).abs() > 1e-6;
        let bold_changed = first || style.bold != bold;
        let text_changed = first || style.text_color != res_text;
        let bg_changed = first || style.background_color != res_bg;
        let outline_col_changed = first || style.outline_color != res_outline;
        let outline_size_changed = first || (style.outline_size - outline).abs() > 1e-6;
        let sdh_changed = first || style.strip_sdh != strip_sdh;

        style.use_libass = use_libass;
        style.bold = bold;
        style.font_size = size;
        style.raw_position = position;
        style.has_applied = true;

        let ass_changed = self.sync_subtitle_track_override_locked(&mut style, first);

        if let Ok(st) = self.mpv_state.lock() {
            if first || size_changed || ass_changed {
                set_property_f64(st.mpv, "sub-font-size", size);
            }
            if mode_changed || ass_changed || text_changed {
                set_property_string(st.mpv, "sub-color", res_text);
            }
            if mode_changed || ass_changed || bg_changed {
                set_property_string(st.mpv, "sub-back-color", res_bg);
                let border_style = if res_bg.starts_with("#00") {
                    "outline-and-shadow"
                } else {
                    "background-box"
                };
                set_property_string(st.mpv, "sub-border-style", border_style);
            }
            if mode_changed || ass_changed || outline_col_changed {
                set_property_string(st.mpv, "sub-outline-color", res_outline);
            }
            if mode_changed || ass_changed || bold_changed {
                set_property_string(st.mpv, "sub-bold", if bold { "yes" } else { "no" });
            }
            if mode_changed || ass_changed || outline_size_changed {
                set_property_f64(st.mpv, "sub-outline-size", outline);
            }
            if sdh_changed {
                let sdh_str = if strip_sdh { "yes" } else { "no" };
                set_property_string(st.mpv, "sub-filter-sdh", sdh_str);
                set_property_string(st.mpv, "sub-filter-sdh-harder", sdh_str);
            }
        }

        style.text_color = res_text.to_string();
        style.background_color = res_bg.to_string();
        style.outline_color = res_outline.to_string();
        style.outline_size = outline;
        style.strip_sdh = strip_sdh;
    }

    fn update_rtx_video_filter(&self) {
        if self.streaming_friendly || !self.rtx_hdr.load(Ordering::SeqCst) {
            return;
        }
        let Ok(mut st) = self.mpv_state.lock() else {
            return;
        };
        if st.mpv.is_null() {
            return;
        }
        let gamma = get_property_string(st.mpv, "video-params/gamma", "");
        if gamma.is_empty() {
            return;
        }
        let sdr = gamma != "pq" && gamma != "hlg";
        let wanted = rtx_video_filter(
            self.rtx_super_resolution.load(Ordering::SeqCst),
            true,
            sdr,
        );
        if wanted != st.applied_video_filter {
            set_property_string(st.mpv, "vf", &wanted);
            st.applied_video_filter = wanted;
        }
    }

    fn send_player_event(&self, event_type: &str, value: f64) {
        let Ok(guard) = self.sink.lock() else {
            return;
        };
        let Some(ref sink) = *guard else {
            return;
        };
        if sink.event_sink.is_null() || sink.event_method.is_null() {
            return;
        }
        unsafe {
            let (env, attached) = get_env_did_attach(sink.vm, true);
            if !env.is_null() {
                let vt = &*(*env).functions;
                let jtype = string_to_jstring(env, event_type);
                let args = [JValue { l: jtype }, JValue { d: value }];
                (vt.CallVoidMethodA)(env, sink.event_sink, sink.event_method, args.as_ptr());
                if (vt.ExceptionCheck)(env) != 0 {
                    (vt.ExceptionClear)(env);
                }
                if !jtype.is_null() {
                    (vt.DeleteLocalRef)(env, jtype);
                }
            }
            if attached {
                detach_current_thread(sink.vm);
            }
        }
    }

    fn send_player_log(&self, prefix: &str, level: i32, text: &str) {
        let Ok(guard) = self.sink.lock() else {
            return;
        };
        let Some(ref sink) = *guard else {
            return;
        };
        if sink.event_sink.is_null() || sink.log_method.is_null() {
            return;
        }
        unsafe {
            let (env, attached) = get_env_did_attach(sink.vm, true);
            if !env.is_null() {
                let vt = &*(*env).functions;
                let jprefix = string_to_jstring(env, prefix);
                let jtext = string_to_jstring(env, text);
                let args = [
                    JValue { l: jprefix },
                    JValue { i: level },
                    JValue { l: jtext },
                ];
                (vt.CallVoidMethodA)(env, sink.event_sink, sink.log_method, args.as_ptr());
                if (vt.ExceptionCheck)(env) != 0 {
                    (vt.ExceptionClear)(env);
                }
                if !jprefix.is_null() {
                    (vt.DeleteLocalRef)(env, jprefix);
                }
                if !jtext.is_null() {
                    (vt.DeleteLocalRef)(env, jtext);
                }
            }
            if attached {
                detach_current_thread(sink.vm);
            }
        }
    }
}

fn rtx_video_filter(super_resolution: bool, hdr: bool, source_is_sdr: bool) -> String {
    let apply_hdr = hdr && source_is_sdr;
    if super_resolution && apply_hdr {
        "d3d11vpp=scale=2:scaling-mode=nvidia:format=x2bgr10:nvidia-true-hdr,format=x2bgr10:transfer=pq:primaries=bt.2020".to_string()
    } else if super_resolution {
        "d3d11vpp=scale=2:scaling-mode=nvidia".to_string()
    } else if apply_hdr {
        "d3d11vpp=format=x2bgr10:nvidia-true-hdr,format=x2bgr10:transfer=pq:primaries=bt.2020".to_string()
    } else {
        String::new()
    }
}

fn format_http_header_fields(lines: &[String]) -> String {
    let mut out = String::new();
    for (idx, line) in lines.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        for ch in line.chars() {
            if ch == '\\' || ch == ',' {
                out.push('\\');
            }
            out.push(ch);
        }
    }
    out
}

fn json_escape(value: &str) -> String {
    let mut out = String::with_capacity(value.len() + 8);
    for ch in value.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\u{0008}' => out.push_str("\\b"),
            '\u{000C}' => out.push_str("\\f"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                out.push_str(&format!("\\u{:04x}", c as u32));
            }
            c => out.push(c),
        }
    }
    out
}

fn channel_layout_name(channels: &str, channel_count: i32) -> String {
    let trimmed = channels.trim();
    if !trimmed.is_empty() && !trimmed.to_ascii_lowercase().starts_with("unknown") {
        let lower = trimmed.to_ascii_lowercase();
        if lower == "mono" {
            return "Mono".to_string();
        }
        if lower == "stereo" {
            return "Stereo".to_string();
        }
        return trimmed.to_string();
    }
    match channel_count {
        1 => "Mono".to_string(),
        2 => "Stereo".to_string(),
        6 => "5.1".to_string(),
        8 => "7.1".to_string(),
        n if n > 0 => format!("{n}ch"),
        _ => String::new(),
    }
}

fn codec_display_name(value: &str) -> String {
    let raw = value.trim();
    if raw.is_empty() {
        return String::new();
    }
    let codec = raw.to_ascii_lowercase();
    if codec.contains("eac3") || codec.contains("e-ac-3") || codec.contains("e ac-3") {
        return if codec.contains("joc") || codec.contains("atmos") {
            "E-AC-3-JOC".to_string()
        } else {
            "E-AC-3".to_string()
        };
    }
    if codec.contains("truehd") || codec.contains("true hd") {
        return "TrueHD".to_string();
    }
    if codec.contains("ac3") || codec.contains("ac-3") {
        return "AC-3".to_string();
    }
    if codec.contains("dts-hd") || codec.contains("dtshd") || codec.contains("dts hd") {
        return "DTS-HD".to_string();
    }
    if codec.contains("dts") || codec == "dca" {
        return "DTS".to_string();
    }
    if codec.contains("aac") {
        return "AAC".to_string();
    }
    if codec.contains("mp3") || codec.contains("mpeg audio") {
        return "MP3".to_string();
    }
    if codec.contains("mp2") {
        return "MP2".to_string();
    }
    if codec.contains("opus") {
        return "Opus".to_string();
    }
    if codec.contains("vorbis") {
        return "Vorbis".to_string();
    }
    if codec.contains("flac") {
        return "FLAC".to_string();
    }
    if codec.contains("alac") {
        return "ALAC".to_string();
    }
    if codec.contains("pcm") || codec.contains("wav") {
        return "WAV".to_string();
    }
    if codec.contains("pgs") || codec.contains("hdmv") {
        return "PGS".to_string();
    }
    if codec.contains("subrip") || codec == "srt" {
        return "SRT".to_string();
    }
    if codec.contains("ass") || codec.contains("ssa") {
        return "SSA".to_string();
    }
    if codec.contains("webvtt") || codec == "vtt" {
        return "VTT".to_string();
    }
    if codec.contains("ttml") {
        return "TTML".to_string();
    }
    if codec.contains("mov_text") || codec.contains("tx3g") {
        return "TX3G".to_string();
    }
    if codec.contains("dvb") {
        return "DVB".to_string();
    }
    raw.to_string()
}

#[allow(clippy::too_many_arguments)]
fn format_track_title(
    track_type: &str,
    index: i32,
    title: &str,
    language: &str,
    codec: &str,
    decoder_desc: &str,
    channels: &str,
    channel_count: i32,
) -> String {
    let base = if !title.trim().is_empty() {
        title.trim().to_string()
    } else if !language.trim().is_empty() {
        language.trim().to_string()
    } else if track_type == "sub" {
        format!("Subtitle {}", index + 1)
    } else {
        format!("Track {}", index + 1)
    };
    let mut codec_name = if track_type == "sub" {
        String::new()
    } else {
        codec_display_name(codec)
    };
    if track_type != "sub" && codec_name.is_empty() {
        codec_name = codec_display_name(decoder_desc);
    }
    let channel_name = if track_type == "audio" {
        channel_layout_name(channels, channel_count)
    } else {
        String::new()
    };
    let mut details = Vec::new();
    let base_lower = base.to_ascii_lowercase();
    for detail in [channel_name, codec_name] {
        if !detail.is_empty() && !base_lower.contains(&detail.to_ascii_lowercase()) {
            details.push(detail);
        }
    }
    if details.is_empty() {
        base
    } else {
        format!("{base} ({})", details.join(", "))
    }
}

unsafe fn borrow_player<'a>(handle: JLong) -> Option<&'a Arc<WindowsMpvPlayer>> {
    if handle == 0 {
        return None;
    }
    let ptr = handle as usize as *const Arc<WindowsMpvPlayer>;
    ptr.as_ref()
}

pub fn sync_pip_bounds_from_handle(handle_val: isize, width: i32, height: i32) {
    if handle_val == 0 || width <= 0 || height <= 0 {
        return;
    }
    if let Some(player) = unsafe { borrow_player(handle_val as JLong) } {
        if player.shutting_down.load(Ordering::SeqCst) {
            return;
        }
        let host = player
            .host_hwnd
            .lock()
            .map(|h| h.as_hwnd())
            .unwrap_or(ptr::null_mut());
        let cont = player
            .container_hwnd
            .lock()
            .map(|c| c.as_hwnd())
            .unwrap_or(ptr::null_mut());
        unsafe {
            if !host.is_null() && IsWindow(host) != 0 {
                SetWindowPos(
                    host,
                    ptr::null_mut(),
                    0,
                    0,
                    width,
                    height,
                    SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOCOPYBITS,
                );
            }
            if !cont.is_null() && IsWindow(cont) != 0 {
                SetWindowPos(
                    cont,
                    ptr::null_mut(),
                    0,
                    0,
                    width,
                    height,
                    SWP_NOZORDER | SWP_NOACTIVATE | SWP_NOCOPYBITS,
                );
            }
        }
        player.layout_native_subviews_async();
    }
}

#[no_mangle]
pub extern "system" fn DllMain(
    hinst_dll: *mut c_void,
    fdw_reason: u32,
    _lpv_reserved: *mut c_void,
) -> i32 {
    if fdw_reason == 1 {
        set_module(hinst_dll);
    }
    1
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_initGtkEarly(
    _env: *mut JNIEnv,
    _obj: JObject,
) -> JBoolean {
    JNI_FALSE
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_create(
    env: *mut JNIEnv,
    _obj: JObject,
    hostViewPtr: JLong,
    sourceUrl: JString,
    headerLines: JObjectArray,
    lavfOptions: JString,
    playWhenReady: JBoolean,
    initialPositionMs: JLong,
    _controlsPageUrl: JString,
    decoderPriority: JInt,
    nvidiaRtxSuperResolutionEnabled: JBoolean,
    nvidiaRtxHdrEnabled: JBoolean,
    eventSink: JObject,
) -> JLong {
    let source_url = jstring_to_string(env, sourceUrl);
    let header_lines = jstring_array_to_vec(env, headerLines);
    let lavf_options = jstring_to_string(env, lavfOptions);

    let vt = &*(*env).functions;
    let mut vm: *mut JavaVM = ptr::null_mut();
    (vt.GetJavaVM)(env, &mut vm);

    let mut sink_ref: JObject = ptr::null_mut();
    let mut event_method: JMethodID = ptr::null_mut();
    let mut log_method: JMethodID = ptr::null_mut();

    if !eventSink.is_null() {
        sink_ref = (vt.NewGlobalRef)(env, eventSink);
        let cls = (vt.GetObjectClass)(env, eventSink);
        let ev_name = b"onPlayerEvent\0";
        let ev_sig = b"(Ljava/lang/String;D)V\0";
        event_method = (vt.GetMethodID)(
            env,
            cls,
            ev_name.as_ptr() as *const c_char,
            ev_sig.as_ptr() as *const c_char,
        );
        if (vt.ExceptionCheck)(env) != 0 {
            (vt.ExceptionClear)(env);
        }
        let log_name = b"onPlayerLog\0";
        let log_sig = b"(Ljava/lang/String;ILjava/lang/String;)V\0";
        log_method = (vt.GetMethodID)(
            env,
            cls,
            log_name.as_ptr() as *const c_char,
            log_sig.as_ptr() as *const c_char,
        );
        if (vt.ExceptionCheck)(env) != 0 {
            (vt.ExceptionClear)(env);
            log_method = ptr::null_mut();
        }
        (vt.DeleteLocalRef)(env, cls);

        if event_method.is_null() {
            if !sink_ref.is_null() {
                (vt.DeleteGlobalRef)(env, sink_ref);
            }
            throw_illegal_state(
                env,
                "Native player event sink is missing onPlayerEvent(String, Double).",
            );
            return 0;
        }
    }

    let cfg = InitConfig {
        host_hwnd: SendHwnd(hostViewPtr as usize),
        source_url,
        header_lines,
        lavf_options,
        play_when_ready: playWhenReady == JNI_TRUE,
        initial_position_ms: initialPositionMs,
        decoder_priority: decoderPriority,
        streaming_friendly: STREAMING_FRIENDLY_MODE.load(Ordering::SeqCst),
        rtx_super_resolution: nvidiaRtxSuperResolutionEnabled == JNI_TRUE,
        rtx_hdr: nvidiaRtxHdrEnabled == JNI_TRUE,
    };

    let sink = SafeJavaSink {
        vm,
        event_sink: sink_ref,
        event_method,
        log_method,
    };

    match WindowsMpvPlayer::create_and_start(cfg, sink) {
        Ok(player) => {
            player.start_event_thread();
            let boxed = Box::new(player);
            Box::into_raw(boxed) as usize as JLong
        }
        Err(msg) => {
            throw_illegal_state(env, &msg);
            0
        }
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_dispose(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if handle == 0 {
        return;
    }
    let boxed = Box::from_raw(handle as usize as *mut Arc<WindowsMpvPlayer>);
    boxed.shutdown();
    drop(boxed);
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_updateControls(
    _env: *mut JNIEnv,
    _obj: JObject,
    _handle: JLong,
    _controlsJson: JString,
) {
    // Controls are rendered natively in Compose on Windows (no WebView2).
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setNowPlayingMetadata(
    _env: *mut JNIEnv,
    _obj: JObject,
    _handle: JLong,
    _title: JString,
    _subtitle: JString,
    _artworkUrl: JString,
) {
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_requestFocus(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.request_focus();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_beginWindowDrag(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.begin_window_drag();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setWindowResizable(
    _env: *mut JNIEnv,
    _obj: JObject,
    windowHwnd: JLong,
    enabled: JBoolean,
) {
    set_window_resizable(windowHwnd as usize as Hwnd, enabled == JNI_TRUE);
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setWindowAspectRatio(
    _env: *mut JNIEnv,
    _obj: JObject,
    windowHwnd: JLong,
    ratio: JFloat,
) {
    set_window_aspect_ratio(windowHwnd as usize as Hwnd, ratio);
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_layoutNativeSubviews(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.layout_native_subviews_async();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_reparentSurfaceNative(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    hostViewPtr: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        let host = hostViewPtr as usize as Hwnd;
        mark_pip_player_prop(host, handle as isize);
        p.reparent_surface(host);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setPaused(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    paused: JBoolean,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_paused(paused == JNI_TRUE);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_seekTo(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    positionMs: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.seek_to_ms(positionMs);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_seekBy(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    offsetMs: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.seek_by_ms(offsetMs);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setSpeed(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    speed: JFloat,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_speed(speed as f64);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_adjustVolume(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    delta: JFloat,
) {
    if let Some(p) = borrow_player(handle) {
        p.adjust_volume(delta as f64);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setVolume(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    level: JFloat,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_volume(level as f64);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_volume(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JFloat {
    borrow_player(handle).map(|p| p.volume() as JFloat).unwrap_or(1.0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setResizeMode(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    mode: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_resize_mode(mode);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_durationMs(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JLong {
    borrow_player(handle).map(|p| p.duration_ms()).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_positionMs(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JLong {
    borrow_player(handle).map(|p| p.position_ms()).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_bufferedPositionMs(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JLong {
    borrow_player(handle).map(|p| p.buffered_position_ms()).unwrap_or(0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_isLoading(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JBoolean {
    if borrow_player(handle).map(|p| p.is_loading()).unwrap_or(false) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_isEnded(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JBoolean {
    if borrow_player(handle).map(|p| p.is_ended()).unwrap_or(false) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_isPaused(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JBoolean {
    if borrow_player(handle).map(|p| p.is_paused()).unwrap_or(true) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_snapshotPackedNative(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    includeP2pBytes: JBoolean,
    outValues: JLongArray,
) -> JBoolean {
    let Some(p) = borrow_player(handle) else {
        return JNI_FALSE;
    };
    if outValues.is_null() {
        return JNI_FALSE;
    }
    let packed = p.snapshot_packed(includeP2pBytes == JNI_TRUE);
    set_long_array_region(env, outValues, &packed);
    JNI_TRUE
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_speed(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JFloat {
    borrow_player(handle).map(|p| p.speed() as JFloat).unwrap_or(1.0)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_audioTracksJson(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JString {
    let json = borrow_player(handle)
        .map(|p| p.audio_tracks_json())
        .unwrap_or_else(|| "[]".to_string());
    string_to_jstring(env, &json)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_subtitleTracksJson(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JString {
    let json = borrow_player(handle)
        .map(|p| p.subtitle_tracks_json())
        .unwrap_or_else(|| "[]".to_string());
    string_to_jstring(env, &json)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_stringProperty(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    name: JString,
) -> JString {
    let prop_name = jstring_to_string(env, name);
    let val = borrow_player(handle)
        .map(|p| p.string_property(&prop_name))
        .unwrap_or_default();
    string_to_jstring(env, &val)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setStringProperty(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    name: JString,
    value: JString,
) {
    let prop_name = jstring_to_string(env, name);
    let prop_value = jstring_to_string(env, value);
    if let Some(p) = borrow_player(handle) {
        p.set_string_property(&prop_name, &prop_value);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setDemuxerMaxMib(
    _env: *mut JNIEnv,
    _obj: JObject,
    mib: JInt,
) {
    DEMUXER_MAX_MIB.store(clamped_demuxer_max_mib(mib), Ordering::Relaxed);
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setStreamingFriendlyMode(
    _env: *mut JNIEnv,
    _obj: JObject,
    enabled: JBoolean,
) {
    STREAMING_FRIENDLY_MODE.store(enabled == JNI_TRUE, Ordering::SeqCst);
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setComposeVideoMode(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    enabled: JBoolean,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_compose_video_mode(enabled == JNI_TRUE);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setCaptureTargetSize(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    width: JInt,
    height: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_capture_target_size(width, height);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_copyCaptureFrame(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    lastSeq: JLong,
    dstAddress: JLong,
    dstWidth: JInt,
    dstHeight: JInt,
    outMeta: JLongArray,
) -> JLong {
    let Some(p) = borrow_player(handle) else {
        return 0;
    };
    let (res, w, h, seq) = p.copy_capture_frame(
        lastSeq.max(0) as u64,
        dstAddress as usize as *mut u8,
        dstWidth,
        dstHeight,
    );
    if res != 0 && !outMeta.is_null() {
        set_long_array_region(env, outMeta, &[w as JLong, h as JLong, seq as JLong]);
    }
    res
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_nativeWaitForCaptureFrame(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    lastSeq: JLong,
    timeoutMs: JInt,
) -> JLong {
    let Some(p) = borrow_player(handle) else {
        return 0;
    };
    p.wait_for_capture_frame(lastSeq.max(0) as u64, timeoutMs)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_enableZeroCopyCapture(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    dxgiAdapterPtr: JLong,
) -> JBoolean {
    let Some(p) = borrow_player(handle) else {
        return JNI_FALSE;
    };
    if p.enable_zero_copy_capture(dxgiAdapterPtr.max(0) as usize) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_disableZeroCopyCapture(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.disable_zero_copy_capture();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_isZeroCopyCaptureActive(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) -> JBoolean {
    let Some(p) = borrow_player(handle) else {
        return JNI_FALSE;
    };
    if p.is_zero_copy_capture_active() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_getZeroCopyFrameMeta(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    lastSeq: JLong,
    outMeta: JLongArray,
) -> JLong {
    let Some(p) = borrow_player(handle) else {
        return -1;
    };
    let (res, meta) = p.get_zero_copy_frame_meta(lastSeq.max(0) as u64);
    if !outMeta.is_null() && res > 0 {
        set_long_array_region(
            env,
            outMeta,
            &[
                meta.nt_handle as JLong,
                meta.width as JLong,
                meta.height as JLong,
                meta.slot_idx as JLong,
                meta.generation as JLong,
            ],
        );
    }
    res
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_openSharedD3d12Resource(
    _env: *mut JNIEnv,
    _obj: JObject,
    d3d12DevicePtr: JLong,
    ntHandle: JLong,
) -> JLong {
    d3d_interop::open_shared_d3d12_resource(
        d3d12DevicePtr.max(0) as usize,
        ntHandle.max(0) as usize,
    ) as JLong
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_releaseNativeComObject(
    _env: *mut JNIEnv,
    _obj: JObject,
    comPtr: JLong,
) {
    if comPtr > 0 {
        d3d_interop::com_release(comPtr as usize as *mut c_void);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_renderSeekThumbnail(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    positionMs: JLong,
    width: JInt,
    height: JInt,
    dstAddress: JLong,
) -> JBoolean {
    let Some(p) = borrow_player(handle) else {
        return JNI_FALSE;
    };
    if dstAddress <= 0 {
        return JNI_FALSE;
    }
    if p.thumb_preview
        .request_thumbnail(positionMs, width, height, dstAddress as usize as *mut u8)
    {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_selectAudioTrack(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    trackId: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.select_audio_track_id(trackId);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setAudioLanguages(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    languages: JString,
) {
    let langs = jstring_to_string(env, languages);
    if let Some(p) = borrow_player(handle) {
        p.set_audio_languages(&langs);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_selectSubtitleTrack(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    trackId: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.select_subtitle_track_id(trackId);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_addSubtitleUrl(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    url: JString,
) {
    let url_str = jstring_to_string(env, url);
    if let Some(p) = borrow_player(handle) {
        p.add_subtitle_url(&url_str);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_clearExternalSubtitles(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
) {
    if let Some(p) = borrow_player(handle) {
        p.remove_external_subtitles();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_clearExternalSubtitlesAndSelect(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    trackId: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.remove_external_subtitles_and_select(trackId);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_frameStep(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    forward: JBoolean,
) -> JBoolean {
    if borrow_player(handle).is_some_and(|p| p.frame_step(forward == JNI_TRUE)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_takeScreenshot(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    outputPath: JString,
    includeSubtitles: JBoolean,
) -> JBoolean {
    let path_str = jstring_to_string(env, outputPath);
    if borrow_player(handle).is_some_and(|p| p.take_screenshot(&path_str, includeSubtitles == JNI_TRUE)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_captureScreenshotBgra(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    includeSubtitles: JBoolean,
) -> JByteArray {
    let Some((w, h, pixels)) = borrow_player(handle)
        .and_then(|p| p.capture_screenshot_bgra(includeSubtitles == JNI_TRUE))
    else {
        return ptr::null_mut();
    };
    let mut packed = Vec::with_capacity(8 + pixels.len());
    packed.extend_from_slice(&w.to_le_bytes());
    packed.extend_from_slice(&h.to_le_bytes());
    packed.extend_from_slice(&pixels);
    bytes_to_jbytearray(env, &packed)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_applyWindowChrome(
    _env: *mut JNIEnv,
    _obj: JObject,
    windowHwnd: JLong,
    darkMode: JBoolean,
    captionColorRgb: JInt,
    borderColorRgb: JInt,
    textColorRgb: JInt,
) {
    apply_dwm_window_chrome(
        windowHwnd as usize as Hwnd,
        darkMode == JNI_TRUE,
        rgb_to_colorref(captionColorRgb),
        rgb_to_colorref(borderColorRgb),
        rgb_to_colorref(textColorRgb),
    );
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setWindowBorderlessFullscreen(
    _env: *mut JNIEnv,
    _obj: JObject,
    windowHwnd: JLong,
    fullscreen: JBoolean,
    x: JInt,
    y: JInt,
    width: JInt,
    height: JInt,
) {
    set_borderless_fullscreen(
        windowHwnd as usize as Hwnd,
        fullscreen == JNI_TRUE,
        x,
        y,
        width,
        height,
    );
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setMacosWindowFullscreen(
    _env: *mut JNIEnv,
    _obj: JObject,
    _windowViewPtr: JLong,
    _fullscreen: JBoolean,
) {
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setSubtitleVisible(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    visible: JBoolean,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_subtitle_visible(visible == JNI_TRUE);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setSubtitleDelayMs(
    _env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    delayMs: JInt,
) {
    if let Some(p) = borrow_player(handle) {
        p.set_subtitle_delay_ms(delayMs);
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_applySubtitleStyle(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    textColor: JString,
    backgroundColor: JString,
    outlineColor: JString,
    outlineSize: JFloat,
    bold: JBoolean,
    fontSize: JFloat,
    subPos: JInt,
    useLibass: JBoolean,
    stripSdh: JBoolean,
) {
    if let Some(p) = borrow_player(handle) {
        let tc = jstring_to_string(env, textColor);
        let bg = jstring_to_string(env, backgroundColor);
        let oc = jstring_to_string(env, outlineColor);
        p.apply_subtitle_style(
            &tc,
            &bg,
            &oc,
            outlineSize as f64,
            bold == JNI_TRUE,
            fontSize as f64,
            subPos,
            useLibass == JNI_TRUE,
            stripSdh == JNI_TRUE,
        );
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setSubtitleAppearance(
    env: *mut JNIEnv,
    _obj: JObject,
    handle: JLong,
    font: JString,
    fontsDir: JString,
    shadowColor: JString,
    shadowOffset: JFloat,
    shadowBlur: JFloat,
) {
    if let Some(p) = borrow_player(handle) {
        let f = jstring_to_string(env, font);
        let fd = jstring_to_string(env, fontsDir);
        let sc = jstring_to_string(env, shadowColor);
        p.apply_subtitle_appearance(&f, &fd, &sc, shadowOffset as f64, shadowBlur as f64);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_warmupWebView2(
    _env: *mut JNIEnv,
    _obj: JObject,
    _controlsPageUrl: JString,
) -> JBoolean {
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_shutdownWebView2Warmup(
    _env: *mut JNIEnv,
    _obj: JObject,
) {
}

#[no_mangle]
pub extern "system" fn Java_com_nuvio_app_features_player_desktop_NativePlayerBridge_setWindowsDisplaySleepInhibited(
    _env: *mut JNIEnv,
    _obj: JObject,
    inhibited: JBoolean,
) -> JBoolean {
    if set_display_sleep_inhibited(inhibited == JNI_TRUE) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

fn select_vo_backend(rtx_enabled: bool) -> &'static str {
    if rtx_enabled {
        "gpu-next,gpu,"
    } else {
        "gpu,gpu-next,"
    }
}

fn select_lavc_threads(decoder_priority: i32) -> &'static str {
    if decoder_priority == 2 {
        "4"
    } else {
        "2"
    }
}

fn select_absolute_seek_flags() -> &'static str {
    "absolute+keyframes"
}

fn select_relative_seek_flags(offset_ms: i64) -> &'static str {
    if offset_ms.abs() < 10_000 {
        "relative+exact"
    } else {
        "relative+keyframes"
    }
}

fn compute_adaptive_cache_pause_wait_secs(
    is_local_p2p: bool,
    is_buffering: bool,
    since_seek_secs: f64,
    recent_mid_playback_stalls: u32,
    buffered_ahead_secs: f64,
    current_wait_secs: f64,
) -> f64 {
    if !is_local_p2p {
        return current_wait_secs;
    }
    if since_seek_secs < 8.0 {
        return 1.5;
    }
    if is_buffering {
        return if recent_mid_playback_stalls <= 1 {
            5.0
        } else {
            8.0
        };
    }
    if buffered_ahead_secs >= 20.0 {
        return 1.5;
    }
    current_wait_secs
}

fn compute_audio_fade_volume(start_vol: f64, target_vol: f64, progress: f64) -> f64 {
    let t = progress.clamp(0.0, 1.0);
    let eased = t * t * (3.0 - 2.0 * t);
    (start_vol + (target_vol - start_vol) * eased).clamp(0.0, MAX_VOLUME_PERCENT)
}

fn compute_is_loading(
    file_ready: bool,
    paused: bool,
    eof: bool,
    core_idle: bool,
    paused_for_cache: bool,
    seeking: bool,
) -> bool {
    if !file_ready {
        return true;
    }
    if seeking {
        return true;
    }
    if paused {
        return false;
    }
    (core_idle && !eof) || paused_for_cache
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn formats_track_titles_accurately() {
        assert_eq!(
            format_track_title("audio", 0, "English", "eng", "eac3", "", "", 6),
            "English (5.1, E-AC-3)"
        );
        assert_eq!(
            format_track_title("audio", 1, "Surround 5.1 E-AC-3", "eng", "eac3", "", "", 6),
            "Surround 5.1 E-AC-3"
        );
        assert_eq!(
            format_track_title("sub", 2, "", "", "subrip", "", "", 0),
            "Subtitle 3"
        );
    }

    #[test]
    fn escapes_headers_and_json() {
        let fields = format_http_header_fields(&[
            "User-Agent: Mozilla/5.0, Test".to_string(),
            r"X-Path: C:\foo".to_string(),
        ]);
        assert_eq!(fields, r"User-Agent: Mozilla/5.0\, Test,X-Path: C:\\foo");
        assert_eq!(json_escape("a\"b\nc\\d"), "a\\\"b\\nc\\\\d");
    }

    #[test]
    fn computes_rtx_filters() {
        assert_eq!(rtx_video_filter(false, false, true), "");
        assert_eq!(
            rtx_video_filter(true, false, true),
            "d3d11vpp=scale=2:scaling-mode=nvidia"
        );
        assert_eq!(
            rtx_video_filter(true, true, false),
            "d3d11vpp=scale=2:scaling-mode=nvidia"
        );
    }

    #[test]
    fn selects_memory_efficient_vo_and_threads() {
        assert_eq!(select_vo_backend(false), "gpu,gpu-next,");
        assert_eq!(select_vo_backend(true), "gpu-next,gpu,");
        assert_eq!(select_lavc_threads(1), "2");
        assert_eq!(select_lavc_threads(0), "2");
        assert_eq!(select_lavc_threads(2), "4");
    }

    #[test]
    fn trims_working_set_without_panicking() {
        assert!(trim_process_working_set());
    }

    #[test]
    fn clamps_demuxer_max_mib_bounds() {
        assert_eq!(clamped_demuxer_max_mib(0), 256);
        assert_eq!(clamped_demuxer_max_mib(512), 512);
        assert_eq!(clamped_demuxer_max_mib(1536), 1536);
        assert_eq!(clamped_demuxer_max_mib(8192), 4096);
    }

    #[test]
    fn classifies_loopback_remote_and_local_sources() {
        assert_eq!(
            classify_source_kind("http://127.0.0.1:41234/stream/abc"),
            SourceKind::LocalLoopbackHttp
        );
        assert_eq!(
            classify_source_kind("HTTP://localhost:8080/video.mkv"),
            SourceKind::LocalLoopbackHttp
        );
        assert_eq!(
            classify_source_kind("http://[::1]:1234/stream/1"),
            SourceKind::LocalLoopbackHttp
        );
        assert_eq!(
            classify_source_kind("https://localhost.example.com/movie.mkv"),
            SourceKind::RemoteNetwork
        );
        assert_eq!(
            classify_source_kind("https://cdn.debrid.example/file.mkv"),
            SourceKind::RemoteNetwork
        );
        assert_eq!(
            classify_source_kind(r"C:\Users\Test\Videos\episode.mkv"),
            SourceKind::LocalFile
        );
        assert_eq!(
            classify_source_kind("file:///C:/Videos/movie.mp4"),
            SourceKind::LocalFile
        );
    }

    #[test]
    fn tailors_demuxer_cache_plan_by_source_kind() {
        let p2p = build_demuxer_cache_plan(SourceKind::LocalLoopbackHttp, 1536, true);
        assert!(!p2p.cache_on_disk);
        assert_eq!(p2p.demuxer_max_mib, LOCAL_P2P_DEMUXER_MAX_MIB);
        assert_eq!(p2p.demuxer_max_back_mib, LOCAL_P2P_DEMUXER_BACK_MIB);
        assert_eq!(p2p.stream_buffer_size, "512KiB");
        assert_eq!(p2p.cache_pause_wait, "1.5");
        assert_eq!(p2p.lavf_analyzeduration, "1.5");
        assert_eq!(p2p.network_timeout, "90");
        assert_eq!(
            p2p.stream_lavf_o,
            "reconnect=1,reconnect_on_network_error=1,reconnect_delay_max=2"
        );
        assert!(!p2p.stream_lavf_o.contains("reconnect_streamed=1"));

        let remote_disk = build_demuxer_cache_plan(SourceKind::RemoteNetwork, 1536, true);
        assert!(remote_disk.cache_on_disk);
        assert_eq!(remote_disk.demuxer_max_mib, 1536);
        assert_eq!(remote_disk.demuxer_max_back_mib, REMOTE_DISK_DEMUXER_BACK_MIB);
        assert_eq!(remote_disk.stream_buffer_size, "512KiB");
        assert_eq!(remote_disk.network_timeout, "30");

        let remote_ram = build_demuxer_cache_plan(SourceKind::RemoteNetwork, 1536, false);
        assert!(!remote_ram.cache_on_disk);
        assert_eq!(remote_ram.demuxer_max_mib, REMOTE_RAM_FALLBACK_MAX_MIB);
        assert_eq!(remote_ram.network_timeout, "30");

        let local = build_demuxer_cache_plan(SourceKind::LocalFile, 1536, true);
        assert!(!local.cache_on_disk);
        assert_eq!(local.demuxer_max_mib, LOCAL_FILE_DEMUXER_MAX_MIB);
        assert_eq!(local.cache_pause_initial, "no");
        assert_eq!(local.network_timeout, "30");
    }

    #[test]
    fn uses_keyframe_seeks_for_fast_scrubbing_and_exact_for_tiny_steps() {
        assert_eq!(select_absolute_seek_flags(), "absolute+keyframes");
        assert_eq!(select_relative_seek_flags(5_000), "relative+exact");
        assert_eq!(select_relative_seek_flags(-5_000), "relative+exact");
        assert_eq!(select_relative_seek_flags(10_000), "relative+keyframes");
        assert_eq!(select_relative_seek_flags(-15_000), "relative+keyframes");
    }

    #[test]
    fn computes_loading_state_without_spinning_when_paused_and_ready() {
        assert!(compute_is_loading(false, true, false, true, false, false));
        assert!(!compute_is_loading(true, true, false, true, true, false));
        assert!(compute_is_loading(true, true, false, true, true, true));
        assert!(compute_is_loading(true, false, false, false, true, false));
        assert!(compute_is_loading(true, false, false, true, false, false));
        assert!(!compute_is_loading(true, false, true, true, false, false));
        assert!(!compute_is_loading(true, false, false, false, false, false));
    }

    #[test]
    fn schedules_bounded_working_set_trim_cadence() {
        assert_eq!(next_working_set_trim_delay_ms(0), 3_500);
        assert_eq!(next_working_set_trim_delay_ms(1), 25_000);
        assert_eq!(next_working_set_trim_delay_ms(2), 45_000);
        assert_eq!(next_working_set_trim_delay_ms(99), 45_000);
    }

    #[test]
    fn resolves_buffered_ahead_with_duration_fallback() {
        assert!((resolve_buffered_ahead_secs(10.0, 10.0, 42.5, 12.0) - 32.5).abs() < 1e-6);
        assert!((resolve_buffered_ahead_secs(120.0, 120.0, 5.0, 28.0) - 28.0).abs() < 1e-6);
        assert!((resolve_buffered_ahead_secs(0.0, 600.0, 625.0, 10.0) - 25.0).abs() < 1e-6);
    }

    #[test]
    fn adapts_local_p2p_cache_pause_wait_to_prevent_rebuffer_ping_pong() {
        // Non-P2P stays untouched.
        assert_eq!(compute_adaptive_cache_pause_wait_secs(false, true, 30.0, 3, 0.0, 2.0), 2.0);
        // Right after seek stays snappy at 1.5s.
        assert_eq!(compute_adaptive_cache_pause_wait_secs(true, true, 2.0, 2, 0.0, 8.0), 1.5);
        // 1st mid-playback stall steps up to 5.0s cushion.
        assert_eq!(compute_adaptive_cache_pause_wait_secs(true, true, 30.0, 1, 0.5, 1.5), 5.0);
        // 2nd+ mid-playback stall steps up to 8.0s cushion to build real headroom.
        assert_eq!(compute_adaptive_cache_pause_wait_secs(true, true, 30.0, 2, 0.5, 5.0), 8.0);
        // Playing normally with <20s buffer keeps the stepped cushion (hysteresis).
        assert_eq!(compute_adaptive_cache_pause_wait_secs(true, false, 30.0, 2, 10.0, 8.0), 8.0);
        // Once buffer reaches 20s+, decays back down to 1.5s for fast future seeks.
        assert_eq!(compute_adaptive_cache_pause_wait_secs(true, false, 30.0, 0, 22.0, 8.0), 1.5);
    }

    #[test]
    fn builds_capture_safe_render_profile_by_default() {
        let profile = build_windows_render_profile(true, true, true, 1);
        assert_eq!(profile.use_capture_render, true);
        assert_eq!(profile.vo, "libmpv");
        assert_eq!(profile.hwdec, "d3d11va-copy,auto-copy");
        assert_eq!(profile.hwdec_extra_frames, "2");
        assert_eq!(profile.video_sync, "audio");
        assert_eq!(profile.gpu_api, None);
        assert_eq!(profile.d3d11_flip, None);
        assert_eq!(profile.d3d11_exclusive_fs, "no");
        assert_eq!(profile.target_colorspace_hint, "no");
        assert_eq!(profile.target_prim, Some("bt.709"));
        assert_eq!(profile.target_trc, Some("srgb"));
        assert_eq!(profile.tone_mapping, "bt.2390");
        assert_eq!(profile.hdr_compute_peak, "no");
        assert_eq!(profile.dither_depth, "8");
        assert_eq!(profile.ao, "wasapi");
        assert_eq!(profile.audio_exclusive, "no");
        assert_eq!(profile.audio_channels, Some("stereo"));
        assert_eq!(profile.audio_normalize_downmix, Some("yes"));
        assert!(!profile.rtx_enabled);

        let sw_profile = build_windows_render_profile(true, false, false, 2);
        assert!(sw_profile.use_capture_render);
        assert_eq!(sw_profile.hwdec, "no");
        assert_eq!(sw_profile.vd_lavc_threads, "4");
    }

    #[test]
    fn preserves_native_hdr_rtx_profile_when_streaming_friendly_disabled() {
        let native_hdr = build_windows_render_profile(false, false, false, 1);
        assert!(!native_hdr.use_capture_render);
        assert_eq!(native_hdr.vo, "gpu,gpu-next,");
        assert_eq!(native_hdr.hwdec_extra_frames, "0");
        assert_eq!(native_hdr.video_sync, "display-resample");
        assert_eq!(native_hdr.gpu_api, Some("d3d11"));
        assert_eq!(native_hdr.d3d11_flip, Some("yes"));
        assert_eq!(native_hdr.d3d11_exclusive_fs, "no");
        assert_eq!(native_hdr.target_colorspace_hint, "yes");
        assert_eq!(native_hdr.dither_depth, "auto");
        assert_eq!(native_hdr.ao, "wasapi");
        assert_eq!(native_hdr.audio_exclusive, "no");
        assert!(!native_hdr.rtx_enabled);

        let rtx = build_windows_render_profile(false, true, true, 1);
        assert!(!rtx.use_capture_render);
        assert_eq!(rtx.vo, "gpu-next,gpu,");
        assert_eq!(rtx.hwdec, "d3d11va");
        assert!(rtx.rtx_enabled);
        assert_eq!(rtx.audio_exclusive, "no");
    }

    #[test]
    fn bounds_capture_render_size_with_even_aspect_preservation() {
        assert_eq!(capture_render::compute_capture_render_size(1280, 720, 1920, 1080), (1280, 720));
        assert_eq!(capture_render::compute_capture_render_size(3840, 2160, 1920, 1080), (1920, 1080));
        assert_eq!(capture_render::compute_capture_render_size(2560, 1440, 1920, 1080), (1920, 1080));
        let (odd_w, odd_h) = capture_render::compute_capture_render_size(2561, 1441, 1920, 1080);
        assert!(odd_w <= 1920 && odd_h <= 1080 && odd_w % 2 == 0 && odd_h % 2 == 0);
        let (w, h) = capture_render::compute_capture_render_size(3, 5, 1920, 1080);
        assert!(w >= 16 && h >= 16 && w % 2 == 0 && h % 2 == 0);
    }

    #[test]
    fn pack_size_roundtrip_handles_small_and_large_viewports() {
        let (rw, rh) = capture_render::compute_capture_render_size(1280, 720, 1920, 1080);
        assert_eq!((rw, rh), (1280, 720));
        let (mw, mh) = capture_render::compute_capture_render_size(1536, 864, 1920, 1080);
        assert_eq!((mw, mh), (1536, 864));
    }

    #[test]
    fn computes_smooth_audio_fade_curve() {
        assert!((compute_audio_fade_volume(0.0, 100.0, 0.0) - 0.0).abs() < 1e-6);
        assert!((compute_audio_fade_volume(0.0, 100.0, 0.5) - 50.0).abs() < 1e-6);
        assert!((compute_audio_fade_volume(0.0, 100.0, 1.0) - 100.0).abs() < 1e-6);
        // Smoothstep easing rises slower near endpoints than linear
        assert!(compute_audio_fade_volume(0.0, 100.0, 0.1) < 10.0);
        assert!(compute_audio_fade_volume(0.0, 100.0, 0.9) > 90.0);
        // Fade out clamps cleanly
        assert!((compute_audio_fade_volume(80.0, 0.0, 1.5) - 0.0).abs() < 1e-6);
        assert!((compute_audio_fade_volume(0.0, 250.0, 1.0) - MAX_VOLUME_PERCENT).abs() < 1e-6);
    }
}
