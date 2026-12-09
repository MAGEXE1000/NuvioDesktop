use std::collections::VecDeque;
use std::ffi::{c_void, CString};
use std::ptr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use crate::mpv::{
    ensure_c_numeric_locale, mpv_api, run_command, set_option_string, MpvEventEndFile, MpvHandle,
    MpvRenderContext, MpvRenderParam, MPV_END_FILE_REASON_ERROR, MPV_EVENT_END_FILE,
    MPV_EVENT_NONE, MPV_EVENT_PLAYBACK_RESTART, MPV_EVENT_SHUTDOWN, MPV_EVENT_VIDEO_RECONFIG,
    MPV_RENDER_PARAM_API_TYPE, MPV_RENDER_PARAM_INVALID, MPV_RENDER_PARAM_SW_FORMAT,
    MPV_RENDER_PARAM_SW_POINTER, MPV_RENDER_PARAM_SW_SIZE, MPV_RENDER_PARAM_SW_STRIDE,
    MPV_RENDER_UPDATE_FRAME,
};
use crate::win32::lower_current_thread_priority;

const MIN_THUMB_SIDE: i32 = 32;
const MAX_THUMB_W: i32 = 480;
const MAX_THUMB_H: i32 = 360;
const IDLE_TEARDOWN_MS: u64 = 90_000;
const REQUEST_TIMEOUT_MS: u64 = 4_000;
const THUMB_BUCKET_MS: i64 = 2_000;
const MAX_THUMB_CACHE_ENTRIES: usize = 48;

fn quantize_thumb_bucket_ms(position_ms: i64) -> i64 {
    if position_ms <= 0 {
        return 0;
    }
    ((position_ms + THUMB_BUCKET_MS / 2) / THUMB_BUCKET_MS) * THUMB_BUCKET_MS
}

struct CachedThumb {
    bucket_ms: i64,
    width: i32,
    height: i32,
    pixels: Vec<u8>,
}

#[derive(Copy, Clone, Debug)]
struct ThumbRequest {
    id: u64,
    position_ms: i64,
    width: i32,
    height: i32,
}

#[derive(Default)]
struct ThumbState {
    next_id: u64,
    latest_req: Option<ThumbRequest>,
    worker_active: bool,
    completed_id: u64,
    completed_ok: bool,
    completed_w: i32,
    completed_h: i32,
    completed_pixels: Vec<u8>,
    cache: VecDeque<CachedThumb>,
}

pub struct ThumbPreviewManager {
    source_url: String,
    header_fields: String,
    lavf_options: String,
    stopping: AtomicBool,
    shared: (Mutex<ThumbState>, Condvar),
    worker_handle: Mutex<Option<JoinHandle<()>>>,
}

impl ThumbPreviewManager {
    pub fn new(source_url: String, header_fields: String, lavf_options: String) -> Arc<Self> {
        Arc::new(Self {
            source_url,
            header_fields,
            lavf_options,
            stopping: AtomicBool::new(false),
            shared: (Mutex::new(ThumbState::default()), Condvar::new()),
            worker_handle: Mutex::new(None),
        })
    }

    pub fn shutdown(&self) {
        self.stopping.store(true, Ordering::SeqCst);
        {
            let (m, cv) = &self.shared;
            if let Ok(mut st) = m.lock() {
                st.latest_req = None;
                cv.notify_all();
            }
        }
        let handle = self.worker_handle.lock().ok().and_then(|mut g| g.take());
        if let Some(h) = handle {
            let _ = h.join();
        }
    }

    /// Requests a lightweight keyframe-only thumbnail at `position_ms` into `dst_ptr` (BGRA top-down).
    /// Returns `true` if `width * height * 4` bytes were copied; `false` on timeout, cancellation,
    /// invalid arguments, or supersession by a newer hover request.
    pub fn request_thumbnail(
        self: &Arc<Self>,
        position_ms: i64,
        width: i32,
        height: i32,
        dst_ptr: *mut u8,
    ) -> bool {
        if self.stopping.load(Ordering::Acquire)
            || dst_ptr.is_null()
            || position_ms < 0
            || width < MIN_THUMB_SIDE
            || width > MAX_THUMB_W
            || height < MIN_THUMB_SIDE
            || height > MAX_THUMB_H
            || self.source_url.trim().is_empty()
        {
            return false;
        }
        let bucket_ms = quantize_thumb_bucket_ms(position_ms);
        let needed = (width as usize).saturating_mul(height as usize).saturating_mul(4);

        let mut old_join: Option<JoinHandle<()>> = None;
        let (m, cv) = &self.shared;
        let req_id: u64;
        let need_spawn: bool;
        {
            let Ok(mut st) = m.lock() else {
                return false;
            };
            if self.stopping.load(Ordering::Acquire) {
                return false;
            }
            if let Some(hit_idx) = st.cache.iter().position(|entry| {
                entry.bucket_ms == bucket_ms && entry.width == width && entry.height == height
            }) {
                if let Some(entry) = st.cache.remove(hit_idx) {
                    if entry.pixels.len() == needed {
                        unsafe {
                            ptr::copy_nonoverlapping(entry.pixels.as_ptr(), dst_ptr, needed);
                        }
                        st.cache.push_back(entry);
                        return true;
                    }
                }
            }
            st.next_id = st.next_id.wrapping_add(1).max(1);
            req_id = st.next_id;
            st.latest_req = Some(ThumbRequest {
                id: req_id,
                position_ms: bucket_ms,
                width,
                height,
            });
            need_spawn = !st.worker_active;
            if need_spawn {
                st.worker_active = true;
            }
            cv.notify_all();
        }

        if need_spawn {
            let mgr = Arc::clone(self);
            if let Ok(mut guard) = self.worker_handle.lock() {
                old_join = guard.take();
                match thread::Builder::new()
                    .name("nuvio-thumb-preview".to_string())
                    .spawn(move || mgr.worker_main())
                {
                    Ok(h) => *guard = Some(h),
                    Err(_) => {
                        if let Ok(mut st) = m.lock() {
                            st.worker_active = false;
                            cv.notify_all();
                        }
                        return false;
                    }
                }
            }
        }
        if let Some(prev) = old_join {
            let _ = prev.join();
        }

        let deadline = Instant::now() + Duration::from_millis(REQUEST_TIMEOUT_MS);
        let Ok(mut st) = m.lock() else {
            return false;
        };
        loop {
            if self.stopping.load(Ordering::Acquire) {
                return false;
            }
            if st.next_id != req_id {
                return false;
            }
            if st.completed_id == req_id {
                if st.completed_ok
                    && st.completed_w == width
                    && st.completed_h == height
                    && st.completed_pixels.len() == needed
                {
                    unsafe {
                        ptr::copy_nonoverlapping(st.completed_pixels.as_ptr(), dst_ptr, needed);
                    }
                    return true;
                }
                return false;
            }
            let now = Instant::now();
            if now >= deadline {
                return false;
            }
            match cv.wait_timeout(st, deadline - now) {
                Ok((next_st, res)) => {
                    st = next_st;
                    if res.timed_out() && st.completed_id != req_id {
                        return false;
                    }
                }
                Err(_) => return false,
            }
        }
    }

    fn worker_main(self: Arc<Self>) {
        unsafe {
            let _ = lower_current_thread_priority();
        }
        let Ok(api) = mpv_api() else {
            self.mark_worker_stopped();
            return;
        };
        let (Some(rc_create), Some(rc_update), Some(rc_render), Some(rc_free)) = (
            api.render_context_create,
            api.render_context_update,
            api.render_context_render,
            api.render_context_free,
        ) else {
            self.mark_worker_stopped();
            return;
        };
        let rc_swap = api.render_context_report_swap;

        let mut instance: Option<(MpvHandle, MpvRenderContext)> = None;
        let mut loaded_ok = false;
        let mut render_buf: Vec<u8> = Vec::new();
        let sw_fmt = CString::new("bgr0").expect("static");

        'outer: loop {
            let req = {
                let (m, cv) = &self.shared;
                let mut st_opt = m.lock().ok();
                let idle_deadline = Instant::now() + Duration::from_millis(IDLE_TEARDOWN_MS);
                let picked = loop {
                    let Some(mut st) = st_opt.take() else {
                        break None;
                    };
                    if self.stopping.load(Ordering::Acquire) {
                        st.worker_active = false;
                        cv.notify_all();
                        break None;
                    }
                    if let Some(r) = st.latest_req.take() {
                        break Some(r);
                    }
                    let now = Instant::now();
                    if now >= idle_deadline {
                        st.worker_active = false;
                        cv.notify_all();
                        break None;
                    }
                    match cv.wait_timeout(st, idle_deadline - now) {
                        Ok((next_st, _)) => st_opt = Some(next_st),
                        Err(poisoned) => {
                            let (mut recovered, _) = poisoned.into_inner();
                            recovered.worker_active = false;
                            cv.notify_all();
                            break None;
                        }
                    }
                };
                match picked {
                    Some(r) => r,
                    None => break 'outer,
                }
            };

            if instance.is_none() {
                match self.create_and_load_preview_mpv(api, rc_create, rc_free) {
                    Some(pair) => {
                        instance = Some(pair);
                        loaded_ok = self.wait_for_initial_load(api, pair.0);
                    }
                    None => {
                        loaded_ok = false;
                    }
                }
            }

            // Pick the freshest hover position if the mouse moved while loading.
            let active_req = {
                let (m, _) = &self.shared;
                m.lock()
                    .ok()
                    .and_then(|mut st| st.latest_req.take())
                    .unwrap_or(req)
            };

            let mut ok = false;
            if loaded_ok {
                if let Some((mpv, rctx)) = instance {
                    ok = self.render_at_position(
                        api,
                        mpv,
                        rctx,
                        rc_update,
                        rc_render,
                        rc_swap,
                        &sw_fmt,
                        active_req,
                        &mut render_buf,
                    );
                }
            }

            if !loaded_ok {
                Self::destroy_mpv_pair(api, &mut instance, rc_free);
            }

            let (m, cv) = &self.shared;
            if let Ok(mut st) = m.lock() {
                let needed = (active_req.width as usize)
                    .saturating_mul(active_req.height as usize)
                    .saturating_mul(4);
                st.completed_id = active_req.id;
                st.completed_w = active_req.width;
                st.completed_h = active_req.height;
                if ok && render_buf.len() == needed {
                    if let Some(existing_idx) = st.cache.iter().position(|entry| {
                        entry.bucket_ms == active_req.position_ms
                            && entry.width == active_req.width
                            && entry.height == active_req.height
                    }) {
                        st.cache.remove(existing_idx);
                    }
                    st.cache.push_back(CachedThumb {
                        bucket_ms: active_req.position_ms,
                        width: active_req.width,
                        height: active_req.height,
                        pixels: render_buf.clone(),
                    });
                    while st.cache.len() > MAX_THUMB_CACHE_ENTRIES {
                        st.cache.pop_front();
                    }
                    std::mem::swap(&mut st.completed_pixels, &mut render_buf);
                    st.completed_ok = true;
                } else {
                    st.completed_ok = false;
                }
                cv.notify_all();
            }
        }

        Self::destroy_mpv_pair(api, &mut instance, rc_free);
        if self.stopping.load(Ordering::Acquire) {
            // Player exit already trims working set; avoid mid-playback page-fault storms when
            // idle seek preview workers tear down during playback.
        }
        self.mark_worker_stopped();
    }

    fn mark_worker_stopped(&self) {
        let (m, cv) = &self.shared;
        if let Ok(mut st) = m.lock() {
            st.worker_active = false;
            cv.notify_all();
        }
    }

    fn is_superseded(&self, req_id: u64) -> bool {
        if self.stopping.load(Ordering::Acquire) {
            return true;
        }
        let (m, _) = &self.shared;
        m.lock().map(|st| st.next_id != req_id).unwrap_or(true)
    }

    fn destroy_mpv_pair(
        api: &crate::mpv::MpvApi,
        instance: &mut Option<(MpvHandle, MpvRenderContext)>,
        rc_free: crate::mpv::MpvRenderContextFreeFn,
    ) {
        if let Some((mpv, rctx)) = instance.take() {
            unsafe {
                if !rctx.is_null() {
                    rc_free(rctx);
                }
                if !mpv.is_null() {
                    (api.terminate_destroy)(mpv);
                }
            }
        }
    }

    fn create_and_load_preview_mpv(
        &self,
        api: &crate::mpv::MpvApi,
        rc_create: crate::mpv::MpvRenderContextCreateFn,
        rc_free: crate::mpv::MpvRenderContextFreeFn,
    ) -> Option<(MpvHandle, MpvRenderContext)> {
        if !ensure_c_numeric_locale() {
            return None;
        }
        let mpv = unsafe { (api.create)() };
        if mpv.is_null() {
            return None;
        }

        set_option_string(mpv, "config", "no");
        set_option_string(mpv, "vo", "libmpv");
        set_option_string(mpv, "ao", "null");
        set_option_string(mpv, "aid", "no");
        set_option_string(mpv, "sid", "no");
        set_option_string(mpv, "sub-auto", "no");
        set_option_string(mpv, "audio", "no");
        set_option_string(mpv, "osc", "no");
        set_option_string(mpv, "osd-level", "0");
        set_option_string(mpv, "input-default-bindings", "no");
        set_option_string(mpv, "input-vo-keyboard", "no");
        set_option_string(mpv, "pause", "yes");
        set_option_string(mpv, "keep-open", "yes");
        set_option_string(mpv, "hr-seek", "no");
        set_option_string(mpv, "hwdec", "no");
        set_option_string(mpv, "vd-lavc-fast", "yes");
        set_option_string(mpv, "vd-lavc-skiploopfilter", "all");
                set_option_string(mpv, "vd-lavc-skipframe", "nonkey");
        set_option_string(mpv, "vd-lavc-threads", "2");
        set_option_string(mpv, "cache", "no");
        set_option_string(mpv, "demuxer-max-bytes", "4194304");
        set_option_string(mpv, "demuxer-max-back-bytes", "1048576");
        set_option_string(mpv, "demuxer-readahead-secs", "0");
        set_option_string(mpv, "network-timeout", "4");
        set_option_string(mpv, "icc-cache", "no");
        if !self.header_fields.is_empty() {
            set_option_string(mpv, "http-header-fields", &self.header_fields);
        }
        if !self.lavf_options.is_empty() {
            set_option_string(mpv, "demuxer-lavf-o", &self.lavf_options);
        }

        let init_rc = unsafe { (api.initialize)(mpv) };
        if init_rc < 0 {
            unsafe { (api.terminate_destroy)(mpv) };
            return None;
        }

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
        let rc = unsafe { rc_create(&mut rctx, mpv, params.as_mut_ptr()) };
        if rc < 0 || rctx.is_null() {
            unsafe { (api.terminate_destroy)(mpv) };
            return None;
        }

        if run_command(mpv, &["loadfile", &self.source_url, "replace"]).is_err() {
            unsafe {
                rc_free(rctx);
                (api.terminate_destroy)(mpv);
            }
            return None;
        }

        Some((mpv, rctx))
    }

    fn wait_for_initial_load(&self, api: &crate::mpv::MpvApi, mpv: MpvHandle) -> bool {
        let deadline = Instant::now() + Duration::from_millis(2_500);
        while Instant::now() < deadline {
            if self.stopping.load(Ordering::Acquire) {
                return false;
            }
            let ev = unsafe { (api.wait_event)(mpv, 0.04) };
            if ev.is_null() {
                continue;
            }
            let id = unsafe { (*ev).event_id };
            match id {
                MPV_EVENT_VIDEO_RECONFIG | MPV_EVENT_PLAYBACK_RESTART => return true,
                MPV_EVENT_SHUTDOWN => return false,
                MPV_EVENT_END_FILE => {
                    let data = unsafe { (*ev).data };
                    if !data.is_null() {
                        let end = unsafe { &*(data as *const MpvEventEndFile) };
                        if end.reason == MPV_END_FILE_REASON_ERROR {
                            return false;
                        }
                    }
                    return false;
                }
                MPV_EVENT_NONE => continue,
                _ => continue,
            }
        }
        false
    }

    #[allow(clippy::too_many_arguments)]
    fn render_at_position(
        &self,
        api: &crate::mpv::MpvApi,
        mpv: MpvHandle,
        rctx: MpvRenderContext,
        rc_update: crate::mpv::MpvRenderContextUpdateFn,
        rc_render: crate::mpv::MpvRenderContextRenderFn,
        rc_swap: Option<crate::mpv::MpvRenderContextReportSwapFn>,
        sw_fmt: &CString,
        req: ThumbRequest,
        render_buf: &mut Vec<u8>,
    ) -> bool {
        if self.is_superseded(req.id) {
            return false;
        }
        let secs = format!("{:.3}", (req.position_ms.max(0) as f64) / 1000.0);
        if run_command(mpv, &["seek", &secs, "absolute+keyframes"]).is_err() {
            return false;
        }

        let deadline = Instant::now() + Duration::from_millis(2_500);
        let mut ready = false;
        while Instant::now() < deadline {
            if self.is_superseded(req.id) {
                return false;
            }
            let ev = unsafe { (api.wait_event)(mpv, 0.03) };
            if !ev.is_null() {
                let id = unsafe { (*ev).event_id };
                if id == MPV_EVENT_SHUTDOWN || id == MPV_EVENT_END_FILE {
                    return false;
                }
            }
            let flags = unsafe { rc_update(rctx) };
            if (flags & MPV_RENDER_UPDATE_FRAME) != 0 {
                ready = true;
                break;
            }
        }
        if !ready || self.is_superseded(req.id) {
            return false;
        }

        let needed = (req.width as usize)
            .saturating_mul(req.height as usize)
            .saturating_mul(4);
        if render_buf.len() != needed {
            render_buf.resize(needed, 0);
        }
        let mut sz = [req.width, req.height];
        let mut stride: usize = (req.width as usize) * 4;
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
                data: render_buf.as_mut_ptr().cast(),
            },
            MpvRenderParam {
                param_type: MPV_RENDER_PARAM_INVALID,
                data: ptr::null_mut(),
            },
        ];
        let rc = unsafe { rc_render(rctx, params.as_mut_ptr()) };
        if rc < 0 {
            return false;
        }
        if let Some(swap_fn) = rc_swap {
            unsafe { swap_fn(rctx) };
        }
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn thumb_preview_rejects_invalid_inputs_without_spawning() {
        let mgr = ThumbPreviewManager::new(String::new(), String::new(), String::new());
        let mut buf = [0u8; 240 * 135 * 4];
        assert!(!mgr.request_thumbnail(1000, 240, 135, buf.as_mut_ptr()));
        assert!(!mgr.request_thumbnail(-1, 240, 135, buf.as_mut_ptr()));
        assert!(!mgr.request_thumbnail(1000, 16, 135, buf.as_mut_ptr()));
        assert!(!mgr.request_thumbnail(1000, 240, 135, ptr::null_mut()));
        let guard = mgr.worker_handle.lock().unwrap();
        assert!(guard.is_none());
    }

    #[test]
    fn quantizes_thumbnail_timestamps_into_2s_buckets() {
        assert_eq!(quantize_thumb_bucket_ms(0), 0);
        assert_eq!(quantize_thumb_bucket_ms(999), 0);
        assert_eq!(quantize_thumb_bucket_ms(1_000), 2_000);
        assert_eq!(quantize_thumb_bucket_ms(2_999), 2_000);
        assert_eq!(quantize_thumb_bucket_ms(3_000), 4_000);
    }

    #[test]
    fn lru_cache_hits_return_immediately_without_spawning_worker() {
        let mgr = ThumbPreviewManager::new(
            "https://example.invalid/video.mkv".to_string(),
            String::new(),
            String::new(),
        );
        let w = 64;
        let h = 36;
        let needed = (w * h * 4) as usize;
        {
            let mut st = mgr.shared.0.lock().unwrap();
            st.cache.push_back(CachedThumb {
                bucket_ms: 4_000,
                width: w,
                height: h,
                pixels: vec![0x7A; needed],
            });
        }
        let mut out = vec![0u8; needed];
        assert!(mgr.request_thumbnail(3_450, w, h, out.as_mut_ptr()));
        assert!(out.iter().all(|&b| b == 0x7A));
        let guard = mgr.worker_handle.lock().unwrap();
        assert!(guard.is_none());
    }
}
