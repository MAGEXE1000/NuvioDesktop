use std::ffi::{c_int, c_void, CString};
use std::ptr;

use crate::win32::{GetProcAddress, LoadLibraryA};

const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_FRAMEBUFFER: u32 = 0x8D40;
const GL_COLOR_ATTACHMENT0: u32 = 0x8CE0;
const GL_FRAMEBUFFER_COMPLETE: u32 = 0x8CD5;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_LINEAR: c_int = 0x2601;

pub const DXGI_FORMAT_R8G8B8A8_UNORM: i32 = 28;
const D3D_DRIVER_TYPE_UNKNOWN: u32 = 0;
const D3D_DRIVER_TYPE_HARDWARE: u32 = 1;
const D3D11_SDK_VERSION: u32 = 7;
const D3D11_CREATE_DEVICE_BGRA_SUPPORT: u32 = 0x20;
const D3D_FEATURE_LEVEL_11_1: u32 = 0xB100;
const D3D_FEATURE_LEVEL_11_0: u32 = 0xB000;

const D3D11_USAGE_DEFAULT: u32 = 0;
const D3D11_BIND_SHADER_RESOURCE: u32 = 0x8;
const D3D11_BIND_RENDER_TARGET: u32 = 0x20;
const D3D11_RESOURCE_MISC_SHARED: u32 = 0x2;
const D3D11_RESOURCE_MISC_SHARED_NTHANDLE: u32 = 0x800;
const D3D11_QUERY_EVENT: u32 = 0;

const DXGI_SHARED_RESOURCE_READ: u32 = 0x8000_0000;
const DXGI_SHARED_RESOURCE_WRITE: u32 = 1;

const WGL_ACCESS_READ_WRITE_NV: u32 = 0x0001;
const WGL_ACCESS_WRITE_DISCARD_NV: u32 = 0x0002;

#[repr(C)]
#[derive(Copy, Clone)]
pub struct Guid {
    pub data1: u32,
    pub data2: u16,
    pub data3: u16,
    pub data4: [u8; 8],
}

// 035f3ab4-482e-4e50-b41f-8a7f8bd8960b
const IID_IDXGI_RESOURCE: Guid = Guid {
    data1: 0x035f_3ab4,
    data2: 0x482e,
    data3: 0x4e50,
    data4: [0xb4, 0x1f, 0x8a, 0x7f, 0x8b, 0xd8, 0x96, 0x0b],
};

// 30961379-4609-4a41-998e-54fe567ee0c1
const IID_IDXGI_RESOURCE1: Guid = Guid {
    data1: 0x3096_1379,
    data2: 0x4609,
    data3: 0x4a41,
    data4: [0x99, 0x8e, 0x54, 0xfe, 0x56, 0x7e, 0xe0, 0xc1],
};

// 696442be-a72e-4059-bc79-5b5c98040fad
const IID_ID3D12_RESOURCE: Guid = Guid {
    data1: 0x6964_42be,
    data2: 0xa72e,
    data3: 0x4059,
    data4: [0xbc, 0x79, 0x5b, 0x5c, 0x98, 0x04, 0x0f, 0xad],
};

#[repr(C)]
#[derive(Copy, Clone)]
struct DxgiSampleDesc {
    count: u32,
    quality: u32,
}

#[repr(C)]
#[derive(Copy, Clone)]
struct D3d11Texture2dDesc {
    width: u32,
    height: u32,
    mip_levels: u32,
    array_size: u32,
    format: i32,
    sample_desc: DxgiSampleDesc,
    usage: u32,
    bind_flags: u32,
    cpu_access_flags: u32,
    misc_flags: u32,
}

#[repr(C)]
struct D3d11QueryDesc {
    query: u32,
    misc_flags: u32,
}

#[repr(C)]
struct ComObject {
    vtable: *const *const c_void,
}

type Handle = *mut c_void;
type Hresult = i32;

type D3d11CreateDeviceFn = unsafe extern "system" fn(
    p_adapter: *mut c_void,
    driver_type: u32,
    software: *mut c_void,
    flags: u32,
    p_feature_levels: *const u32,
    feature_levels: u32,
    sdk_version: u32,
    pp_device: *mut *mut c_void,
    p_feature_level: *mut u32,
    pp_immediate_context: *mut *mut c_void,
) -> Hresult;

type CloseHandleFn = unsafe extern "system" fn(Handle) -> i32;

type WglDxOpenDeviceNvFn = unsafe extern "system" fn(*mut c_void) -> Handle;
type WglDxCloseDeviceNvFn = unsafe extern "system" fn(Handle) -> i32;
type WglDxRegisterObjectNvFn =
    unsafe extern "system" fn(Handle, *mut c_void, u32, u32, u32) -> Handle;
type WglDxUnregisterObjectNvFn = unsafe extern "system" fn(Handle, Handle) -> i32;
type WglDxLockObjectsNvFn = unsafe extern "system" fn(Handle, c_int, *const Handle) -> i32;
type WglDxUnlockObjectsNvFn = unsafe extern "system" fn(Handle, c_int, *const Handle) -> i32;

pub type GlGenTexturesFn = unsafe extern "system" fn(c_int, *mut u32);
pub type GlBindTextureFn = unsafe extern "system" fn(u32, u32);
pub type GlTexParameteriFn = unsafe extern "system" fn(u32, u32, c_int);
pub type GlDeleteTexturesFn = unsafe extern "system" fn(c_int, *const u32);
pub type GlGenFramebuffersFn = unsafe extern "system" fn(c_int, *mut u32);
pub type GlBindFramebufferFn = unsafe extern "system" fn(u32, u32);
pub type GlFramebufferTexture2DFn = unsafe extern "system" fn(u32, u32, u32, u32, c_int);
pub type GlCheckFramebufferStatusFn = unsafe extern "system" fn(u32) -> u32;
pub type GlDeleteFramebuffersFn = unsafe extern "system" fn(c_int, *const u32);
pub type GlFlushFn = unsafe extern "system" fn();

#[inline]
unsafe fn vtable_fn(obj: *mut c_void, slot: usize) -> *const c_void {
    let com = &*(obj as *const ComObject);
    *com.vtable.add(slot)
}

pub unsafe fn com_release(obj: *mut c_void) {
    if obj.is_null() {
        return;
    }
    let release_fn: unsafe extern "system" fn(*mut c_void) -> u32 =
        std::mem::transmute(vtable_fn(obj, 2));
    let _ = release_fn(obj);
}

unsafe fn com_query_interface(
    obj: *mut c_void,
    iid: &Guid,
    out: *mut *mut c_void,
) -> Hresult {
    let qi_fn: unsafe extern "system" fn(*mut c_void, *const Guid, *mut *mut c_void) -> Hresult =
        std::mem::transmute(vtable_fn(obj, 0));
    qi_fn(obj, iid as *const Guid, out)
}

unsafe fn d3d11_create_texture2d(
    device: *mut c_void,
    desc: &D3d11Texture2dDesc,
    out_tex: *mut *mut c_void,
) -> Hresult {
    // ID3D11Device::CreateTexture2D = IUnknown(3) + 2 = slot 5
    let f: unsafe extern "system" fn(
        *mut c_void,
        *const D3d11Texture2dDesc,
        *const c_void,
        *mut *mut c_void,
    ) -> Hresult = std::mem::transmute(vtable_fn(device, 5));
    f(device, desc as *const D3d11Texture2dDesc, ptr::null(), out_tex)
}

unsafe fn d3d11_create_query(
    device: *mut c_void,
    desc: &D3d11QueryDesc,
    out_query: *mut *mut c_void,
) -> Hresult {
    // ID3D11Device::CreateQuery = IUnknown(3) + 21 = slot 24
    let f: unsafe extern "system" fn(
        *mut c_void,
        *const D3d11QueryDesc,
        *mut *mut c_void,
    ) -> Hresult = std::mem::transmute(vtable_fn(device, 24));
    f(device, desc as *const D3d11QueryDesc, out_query)
}

unsafe fn d3d11_ctx_end(ctx: *mut c_void, async_obj: *mut c_void) {
    // ID3D11DeviceContext::End = IUnknown(3) + ID3D11DeviceChild(4) + 21 = slot 28
    let f: unsafe extern "system" fn(*mut c_void, *mut c_void) =
        std::mem::transmute(vtable_fn(ctx, 28));
    f(ctx, async_obj);
}

unsafe fn d3d11_ctx_get_data(
    ctx: *mut c_void,
    async_obj: *mut c_void,
    out_data: *mut c_void,
    data_size: u32,
    get_data_flags: u32,
) -> Hresult {
    // ID3D11DeviceContext::GetData = slot 29
    let f: unsafe extern "system" fn(*mut c_void, *mut c_void, *mut c_void, u32, u32) -> Hresult =
        std::mem::transmute(vtable_fn(ctx, 29));
    f(ctx, async_obj, out_data, data_size, get_data_flags)
}

unsafe fn d3d11_ctx_flush(ctx: *mut c_void) {
    // ID3D11DeviceContext::Flush = IUnknown(3) + ID3D11DeviceChild(4) + 104 = slot 111
    let f: unsafe extern "system" fn(*mut c_void) = std::mem::transmute(vtable_fn(ctx, 111));
    f(ctx);
}

unsafe fn dxgi_resource_get_shared_handle(res: *mut c_void, out_handle: *mut Handle) -> Hresult {
    // IDXGIResource::GetSharedHandle = IUnknown(3) + IDXGIObject(4) + IDXGIDeviceSubObject(1) + 0 = slot 8
    let f: unsafe extern "system" fn(*mut c_void, *mut Handle) -> Hresult =
        std::mem::transmute(vtable_fn(res, 8));
    f(res, out_handle)
}

unsafe fn dxgi_resource1_create_shared_handle(
    res1: *mut c_void,
    access: u32,
    out_handle: *mut Handle,
) -> Hresult {
    // IDXGIResource1::CreateSharedHandle = 3 + 4 + 1 + 4 + 1 = slot 13
    let f: unsafe extern "system" fn(
        *mut c_void,
        *const c_void,
        u32,
        *const u16,
        *mut Handle,
    ) -> Hresult = std::mem::transmute(vtable_fn(res1, 13));
    f(res1, ptr::null(), access, ptr::null(), out_handle)
}

/// Opens a shared NT handle created by D3D11 on Skia's D3D12 device (`ID3D12Device::OpenSharedHandle`).
/// Returns an owned `ID3D12Resource*` pointer (must be released via `com_release`).
pub unsafe fn open_shared_d3d12_resource(d3d12_device: usize, nt_handle: usize) -> usize {
    if d3d12_device == 0 || nt_handle == 0 {
        return 0;
    }
    let dev = d3d12_device as *mut c_void;
    let mut resource: *mut c_void = ptr::null_mut();
    // ID3D12Device::OpenSharedHandle = IUnknown(3) + ID3D12Object(4) + 25 = slot 32
    let f: unsafe extern "system" fn(
        *mut c_void,
        Handle,
        *const Guid,
        *mut *mut c_void,
    ) -> Hresult = std::mem::transmute(vtable_fn(dev, 32));
    let hr = f(
        dev,
        nt_handle as Handle,
        &IID_ID3D12_RESOURCE as *const Guid,
        &mut resource,
    );
    if hr >= 0 && !resource.is_null() {
        resource as usize
    } else {
        0
    }
}

unsafe fn close_win32_handle(handle: Handle) {
    if handle.is_null() {
        return;
    }
    let k32 = LoadLibraryA(b"kernel32.dll\0".as_ptr());
    if !k32.is_null() {
        let p = GetProcAddress(k32, b"CloseHandle\0".as_ptr());
        if !p.is_null() {
            let f: CloseHandleFn = std::mem::transmute(p);
            let _ = f(handle);
        }
    }
}

#[derive(Default)]
pub struct InteropSlot {
    pub d3d11_tex: *mut c_void,
    pub nt_handle: Handle,
    pub is_nt_handle: bool,
    pub gl_dx_obj: Handle,
    pub gl_tex: u32,
    pub gl_fbo: u32,
}

impl InteropSlot {
    unsafe fn destroy(&mut self, gl_dx_dev: Handle, procs: &InteropGlProcs) {
        if !gl_dx_dev.is_null() && !self.gl_dx_obj.is_null() {
            let _ = (procs.wgl_dx_unregister)(gl_dx_dev, self.gl_dx_obj);
            self.gl_dx_obj = ptr::null_mut();
        }
        if self.gl_fbo != 0 {
            (procs.gl_del_fb)(1, &self.gl_fbo);
            self.gl_fbo = 0;
        }
        if self.gl_tex != 0 {
            (procs.gl_del_tex)(1, &self.gl_tex);
            self.gl_tex = 0;
        }
        if self.is_nt_handle && !self.nt_handle.is_null() {
            close_win32_handle(self.nt_handle);
        }
        self.nt_handle = ptr::null_mut();
        self.is_nt_handle = false;
        if !self.d3d11_tex.is_null() {
            com_release(self.d3d11_tex);
            self.d3d11_tex = ptr::null_mut();
        }
    }
}

#[derive(Copy, Clone)]
pub struct InteropGlProcs {
    pub wgl_dx_open: WglDxOpenDeviceNvFn,
    pub wgl_dx_close: WglDxCloseDeviceNvFn,
    pub wgl_dx_register: WglDxRegisterObjectNvFn,
    pub wgl_dx_unregister: WglDxUnregisterObjectNvFn,
    pub wgl_dx_lock: WglDxLockObjectsNvFn,
    pub wgl_dx_unlock: WglDxUnlockObjectsNvFn,
    pub gl_gen_tex: GlGenTexturesFn,
    pub gl_bind_tex: GlBindTextureFn,
    pub gl_tex_param: GlTexParameteriFn,
    pub gl_del_tex: GlDeleteTexturesFn,
    pub gl_gen_fb: GlGenFramebuffersFn,
    pub gl_bind_fb: GlBindFramebufferFn,
    pub gl_fb_tex: GlFramebufferTexture2DFn,
    pub gl_check_fb: GlCheckFramebufferStatusFn,
    pub gl_del_fb: GlDeleteFramebuffersFn,
    pub gl_flush: Option<GlFlushFn>,
}

pub struct D3d11WglInterop {
    d3d11_device: *mut c_void,
    d3d11_context: *mut c_void,
    event_query: *mut c_void,
    gl_dx_device: Handle,
    procs: InteropGlProcs,
    slots: [InteropSlot; 2],
    width: i32,
    height: i32,
    generation: u64,
    write_idx: usize,
}

impl D3d11WglInterop {
    pub unsafe fn create(
        dxgi_adapter_ptr: usize,
        get_proc_ctx: *mut c_void,
        get_gl_proc: unsafe extern "C" fn(*mut c_void, *const i8) -> *mut c_void,
        gl_gen_tex: GlGenTexturesFn,
        gl_bind_tex: GlBindTextureFn,
        gl_tex_param: GlTexParameteriFn,
        gl_del_tex: GlDeleteTexturesFn,
        gl_gen_fb: GlGenFramebuffersFn,
        gl_bind_fb: GlBindFramebufferFn,
        gl_fb_tex: GlFramebufferTexture2DFn,
        gl_check_fb: GlCheckFramebufferStatusFn,
        gl_del_fb: GlDeleteFramebuffersFn,
        gl_flush: Option<GlFlushFn>,
    ) -> Result<Self, String> {
        macro_rules! load_wgl {
            ($name:literal, $ty:ty) => {{
                let cname = CString::new($name).map_err(|_| "bad proc name")?;
                let p = get_gl_proc(get_proc_ctx, cname.as_ptr());
                if p.is_null() {
                    return Err(format!("WGL_NV_DX_interop2 proc missing: {}", $name));
                }
                std::mem::transmute::<*mut c_void, $ty>(p)
            }};
        }

        let procs = InteropGlProcs {
            wgl_dx_open: load_wgl!("wglDXOpenDeviceNV", WglDxOpenDeviceNvFn),
            wgl_dx_close: load_wgl!("wglDXCloseDeviceNV", WglDxCloseDeviceNvFn),
            wgl_dx_register: load_wgl!("wglDXRegisterObjectNV", WglDxRegisterObjectNvFn),
            wgl_dx_unregister: load_wgl!("wglDXUnregisterObjectNV", WglDxUnregisterObjectNvFn),
            wgl_dx_lock: load_wgl!("wglDXLockObjectsNV", WglDxLockObjectsNvFn),
            wgl_dx_unlock: load_wgl!("wglDXUnlockObjectsNV", WglDxUnlockObjectsNvFn),
            gl_gen_tex,
            gl_bind_tex,
            gl_tex_param,
            gl_del_tex,
            gl_gen_fb,
            gl_bind_fb,
            gl_fb_tex,
            gl_check_fb,
            gl_del_fb,
            gl_flush,
        };

        let d3d11_mod = LoadLibraryA(b"d3d11.dll\0".as_ptr());
        if d3d11_mod.is_null() {
            return Err("LoadLibraryA(d3d11.dll) failed".to_string());
        }
        let create_ptr = GetProcAddress(d3d11_mod, b"D3D11CreateDevice\0".as_ptr());
        if create_ptr.is_null() {
            return Err("D3D11CreateDevice export missing".to_string());
        }
        let d3d11_create_device: D3d11CreateDeviceFn = std::mem::transmute(create_ptr);

        let levels = [D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0];
        let mut device: *mut c_void = ptr::null_mut();
        let mut context: *mut c_void = ptr::null_mut();
        let mut chosen_level: u32 = 0;

        let adapter = dxgi_adapter_ptr as *mut c_void;
        let hr = if !adapter.is_null() {
            let hr_adapter = d3d11_create_device(
                adapter,
                D3D_DRIVER_TYPE_UNKNOWN,
                ptr::null_mut(),
                D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                levels.as_ptr(),
                levels.len() as u32,
                D3D11_SDK_VERSION,
                &mut device,
                &mut chosen_level,
                &mut context,
            );
            if hr_adapter < 0 || device.is_null() {
                d3d11_create_device(
                    ptr::null_mut(),
                    D3D_DRIVER_TYPE_HARDWARE,
                    ptr::null_mut(),
                    D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                    levels.as_ptr(),
                    levels.len() as u32,
                    D3D11_SDK_VERSION,
                    &mut device,
                    &mut chosen_level,
                    &mut context,
                )
            } else {
                hr_adapter
            }
        } else {
            d3d11_create_device(
                ptr::null_mut(),
                D3D_DRIVER_TYPE_HARDWARE,
                ptr::null_mut(),
                D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                levels.as_ptr(),
                levels.len() as u32,
                D3D11_SDK_VERSION,
                &mut device,
                &mut chosen_level,
                &mut context,
            )
        };

        if hr < 0 || device.is_null() || context.is_null() {
            if !context.is_null() {
                com_release(context);
            }
            if !device.is_null() {
                com_release(device);
            }
            return Err(format!("D3D11CreateDevice failed: 0x{hr:08x}"));
        }

        let mut query: *mut c_void = ptr::null_mut();
        let qdesc = D3d11QueryDesc {
            query: D3D11_QUERY_EVENT,
            misc_flags: 0,
        };
        let qhr = d3d11_create_query(device, &qdesc, &mut query);
        if qhr < 0 || query.is_null() {
            com_release(context);
            com_release(device);
            return Err(format!("ID3D11Device::CreateQuery failed: 0x{qhr:08x}"));
        }

        let gl_dx_device = (procs.wgl_dx_open)(device);
        if gl_dx_device.is_null() {
            com_release(query);
            com_release(context);
            com_release(device);
            return Err("wglDXOpenDeviceNV returned null".to_string());
        }

        Ok(Self {
            d3d11_device: device,
            d3d11_context: context,
            event_query: query,
            gl_dx_device,
            procs,
            slots: [InteropSlot::default(), InteropSlot::default()],
            width: 0,
            height: 0,
            generation: 0,
            write_idx: 0,
        })
    }

    pub unsafe fn ensure_slots(&mut self, w: i32, h: i32) -> Result<u64, String> {
        if self.width == w
            && self.height == h
            && !self.slots[0].gl_dx_obj.is_null()
            && !self.slots[1].gl_dx_obj.is_null()
        {
            return Ok(self.generation);
        }

        for slot in &mut self.slots {
            slot.destroy(self.gl_dx_device, &self.procs);
        }
        self.width = 0;
        self.height = 0;

        let tex_desc = D3d11Texture2dDesc {
            width: w as u32,
            height: h as u32,
            mip_levels: 1,
            array_size: 1,
            format: DXGI_FORMAT_R8G8B8A8_UNORM,
            sample_desc: DxgiSampleDesc {
                count: 1,
                quality: 0,
            },
            usage: D3D11_USAGE_DEFAULT,
            bind_flags: D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_RENDER_TARGET,
            cpu_access_flags: 0,
            misc_flags: D3D11_RESOURCE_MISC_SHARED | D3D11_RESOURCE_MISC_SHARED_NTHANDLE,
        };

        for idx in 0..2 {
            // Prefer legacy KMT shared resource first (Intel WGL_NV_DX_interop2 rejects SHARED_NTHANDLE).
            let mut tex: *mut c_void = ptr::null_mut();
            let mut nt_handle: Handle = ptr::null_mut();
            let mut is_nt_handle = false;
            let mut gl_tex: u32 = 0;
            let mut gl_dx_obj: Handle = ptr::null_mut();

            let attempts = [
                (D3D11_RESOURCE_MISC_SHARED, false),
                (
                    D3D11_RESOURCE_MISC_SHARED | D3D11_RESOURCE_MISC_SHARED_NTHANDLE,
                    true,
                ),
            ];
            let mut last_err = String::from("shared D3D11 interop slot creation failed");

            for (misc_flags, use_nt) in attempts {
                let mut attempt_desc = tex_desc;
                attempt_desc.misc_flags = misc_flags;
                let mut cur_tex: *mut c_void = ptr::null_mut();
                let hr = d3d11_create_texture2d(self.d3d11_device, &attempt_desc, &mut cur_tex);
                if hr < 0 || cur_tex.is_null() {
                    last_err = format!("CreateTexture2D failed: 0x{hr:08x}");
                    continue;
                }

                let mut cur_handle: Handle = ptr::null_mut();
                if use_nt {
                    let mut res1: *mut c_void = ptr::null_mut();
                    let qi_hr = com_query_interface(cur_tex, &IID_IDXGI_RESOURCE1, &mut res1);
                    if qi_hr < 0 || res1.is_null() {
                        com_release(cur_tex);
                        last_err = format!("QI IDXGIResource1 failed: 0x{qi_hr:08x}");
                        continue;
                    }
                    let sh_hr = dxgi_resource1_create_shared_handle(
                        res1,
                        DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE,
                        &mut cur_handle,
                    );
                    com_release(res1);
                    if sh_hr < 0 || cur_handle.is_null() {
                        com_release(cur_tex);
                        last_err = format!("CreateSharedHandle failed: 0x{sh_hr:08x}");
                        continue;
                    }
                } else {
                    let mut res: *mut c_void = ptr::null_mut();
                    let qi_hr = com_query_interface(cur_tex, &IID_IDXGI_RESOURCE, &mut res);
                    if qi_hr < 0 || res.is_null() {
                        com_release(cur_tex);
                        last_err = format!("QI IDXGIResource failed: 0x{qi_hr:08x}");
                        continue;
                    }
                    let sh_hr = dxgi_resource_get_shared_handle(res, &mut cur_handle);
                    com_release(res);
                    if sh_hr < 0 || cur_handle.is_null() {
                        com_release(cur_tex);
                        last_err = format!("GetSharedHandle failed: 0x{sh_hr:08x}");
                        continue;
                    }
                }

                let mut cur_gl_tex: u32 = 0;
                (self.procs.gl_gen_tex)(1, &mut cur_gl_tex);
                (self.procs.gl_bind_tex)(GL_TEXTURE_2D, cur_gl_tex);
                (self.procs.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                (self.procs.gl_tex_param)(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                (self.procs.gl_bind_tex)(GL_TEXTURE_2D, 0);

                let mut cur_dx_obj = (self.procs.wgl_dx_register)(
                    self.gl_dx_device,
                    cur_tex,
                    cur_gl_tex,
                    GL_TEXTURE_2D,
                    WGL_ACCESS_READ_WRITE_NV,
                );
                if cur_dx_obj.is_null() {
                    cur_dx_obj = (self.procs.wgl_dx_register)(
                        self.gl_dx_device,
                        cur_tex,
                        cur_gl_tex,
                        GL_TEXTURE_2D,
                        WGL_ACCESS_WRITE_DISCARD_NV,
                    );
                }
                if cur_dx_obj.is_null() {
                    (self.procs.gl_del_tex)(1, &cur_gl_tex);
                    if use_nt {
                        close_win32_handle(cur_handle);
                    }
                    com_release(cur_tex);
                    last_err = "wglDXRegisterObjectNV returned null".to_string();
                    continue;
                }

                tex = cur_tex;
                nt_handle = cur_handle;
                is_nt_handle = use_nt;
                gl_tex = cur_gl_tex;
                gl_dx_obj = cur_dx_obj;
                break;
            }

            if tex.is_null() || gl_dx_obj.is_null() {
                for s in &mut self.slots {
                    s.destroy(self.gl_dx_device, &self.procs);
                }
                return Err(last_err);
            }

            let mut gl_fbo: u32 = 0;
            (self.procs.gl_gen_fb)(1, &mut gl_fbo);
            if (self.procs.wgl_dx_lock)(self.gl_dx_device, 1, &gl_dx_obj) == 0 {
                (self.procs.gl_del_fb)(1, &gl_fbo);
                let _ = (self.procs.wgl_dx_unregister)(self.gl_dx_device, gl_dx_obj);
                (self.procs.gl_del_tex)(1, &gl_tex);
                if is_nt_handle {
                    close_win32_handle(nt_handle);
                }
                com_release(tex);
                for s in &mut self.slots {
                    s.destroy(self.gl_dx_device, &self.procs);
                }
                return Err("wglDXLockObjectsNV failed during FBO setup".to_string());
            }
            (self.procs.gl_bind_fb)(GL_FRAMEBUFFER, gl_fbo);
            (self.procs.gl_fb_tex)(
                GL_FRAMEBUFFER,
                GL_COLOR_ATTACHMENT0,
                GL_TEXTURE_2D,
                gl_tex,
                0,
            );
            let complete = (self.procs.gl_check_fb)(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
            (self.procs.gl_bind_fb)(GL_FRAMEBUFFER, 0);
            let _ = (self.procs.wgl_dx_unlock)(self.gl_dx_device, 1, &gl_dx_obj);

            if !complete {
                (self.procs.gl_del_fb)(1, &gl_fbo);
                let _ = (self.procs.wgl_dx_unregister)(self.gl_dx_device, gl_dx_obj);
                (self.procs.gl_del_tex)(1, &gl_tex);
                if is_nt_handle {
                    close_win32_handle(nt_handle);
                }
                com_release(tex);
                for s in &mut self.slots {
                    s.destroy(self.gl_dx_device, &self.procs);
                }
                return Err("Interop FBO incomplete".to_string());
            }

            self.slots[idx] = InteropSlot {
                d3d11_tex: tex,
                nt_handle,
                is_nt_handle,
                gl_dx_obj,
                gl_tex,
                gl_fbo,
            };
        }

        self.width = w;
        self.height = h;
        self.generation = self.generation.wrapping_add(1).max(1);
        self.write_idx = 0;
        Ok(self.generation)
    }

    /// Locks the next ping-pong shared D3D11 texture into OpenGL, invokes `render_into_fbo(gl_fbo)`,
    /// unlocks, flushes D3D11 GPU work, and returns `(slot_idx, nt_handle, generation)`.
    pub unsafe fn render_into_next_slot<F>(
        &mut self,
        w: i32,
        h: i32,
        render_into_fbo: F,
    ) -> Result<(i32, usize, u64), String>
    where
        F: FnOnce(u32) -> bool,
    {
        let generation = self.ensure_slots(w, h)?;
        let slot_idx = self.write_idx;
        let gl_dx_obj = self.slots[slot_idx].gl_dx_obj;
        let gl_fbo = self.slots[slot_idx].gl_fbo;
        let nt_handle = self.slots[slot_idx].nt_handle as usize;

        if (self.procs.wgl_dx_lock)(self.gl_dx_device, 1, &gl_dx_obj) == 0 {
            return Err("wglDXLockObjectsNV failed".to_string());
        }

        (self.procs.gl_bind_fb)(GL_FRAMEBUFFER, gl_fbo);
        let ok = render_into_fbo(gl_fbo);
        if ok {
            if let Some(flush_fn) = self.procs.gl_flush {
                flush_fn();
            }
        }
        (self.procs.gl_bind_fb)(GL_FRAMEBUFFER, 0);

        if (self.procs.wgl_dx_unlock)(self.gl_dx_device, 1, &gl_dx_obj) == 0 {
            return Err("wglDXUnlockObjectsNV failed".to_string());
        }
        if !ok {
            return Err("mpv OpenGL render into shared FBO failed".to_string());
        }

        d3d11_ctx_end(self.d3d11_context, self.event_query);
        d3d11_ctx_flush(self.d3d11_context);
        let mut done: u32 = 0;
        for spin in 0..72 {
            let hr = d3d11_ctx_get_data(
                self.d3d11_context,
                self.event_query,
                (&mut done as *mut u32).cast(),
                std::mem::size_of::<u32>() as u32,
                0,
            );
            if hr == 0 && done != 0 {
                break;
            }
            if spin < 8 {
                std::thread::yield_now();
            } else {
                std::thread::sleep(std::time::Duration::from_micros(250));
            }
        }

        self.write_idx = 1 - slot_idx;
        Ok((slot_idx as i32, nt_handle, generation))
    }

    pub unsafe fn destroy(&mut self) {
        for slot in &mut self.slots {
            slot.destroy(self.gl_dx_device, &self.procs);
        }
        if !self.gl_dx_device.is_null() {
            let _ = (self.procs.wgl_dx_close)(self.gl_dx_device);
            self.gl_dx_device = ptr::null_mut();
        }
        if !self.event_query.is_null() {
            com_release(self.event_query);
            self.event_query = ptr::null_mut();
        }
        if !self.d3d11_context.is_null() {
            com_release(self.d3d11_context);
            self.d3d11_context = ptr::null_mut();
        }
        if !self.d3d11_device.is_null() {
            com_release(self.d3d11_device);
            self.d3d11_device = ptr::null_mut();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // 189819f1-1db6-4b57-be54-1821339b85f7
    const IID_ID3D12_DEVICE: Guid = Guid {
        data1: 0x1898_19f1,
        data2: 0x1db6,
        data3: 0x4b57,
        data4: [0xbe, 0x54, 0x18, 0x21, 0x33, 0x9b, 0x85, 0xf7],
    };

    type D3d12CreateDeviceFn = unsafe extern "system" fn(
        p_adapter: *mut c_void,
        minimum_feature_level: u32,
        riid: *const Guid,
        pp_device: *mut *mut c_void,
    ) -> Hresult;

    #[test]
    fn d3d11_shared_nt_handle_opens_on_d3d12_device() {
        unsafe {
            let d3d11_mod = LoadLibraryA(b"d3d11.dll\0".as_ptr());
            let d3d12_mod = LoadLibraryA(b"d3d12.dll\0".as_ptr());
            if d3d11_mod.is_null() || d3d12_mod.is_null() {
                return;
            }
            let d3d11_create_p = GetProcAddress(d3d11_mod, b"D3D11CreateDevice\0".as_ptr());
            let d3d12_create_p = GetProcAddress(d3d12_mod, b"D3D12CreateDevice\0".as_ptr());
            if d3d11_create_p.is_null() || d3d12_create_p.is_null() {
                return;
            }
            let d3d11_create: D3d11CreateDeviceFn = std::mem::transmute(d3d11_create_p);
            let d3d12_create: D3d12CreateDeviceFn = std::mem::transmute(d3d12_create_p);

            let levels = [D3D_FEATURE_LEVEL_11_0];
            let mut d11_dev: *mut c_void = ptr::null_mut();
            let mut d11_ctx: *mut c_void = ptr::null_mut();
            let mut lvl: u32 = 0;
            let hr11 = d3d11_create(
                ptr::null_mut(),
                D3D_DRIVER_TYPE_HARDWARE,
                ptr::null_mut(),
                D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                levels.as_ptr(),
                1,
                D3D11_SDK_VERSION,
                &mut d11_dev,
                &mut lvl,
                &mut d11_ctx,
            );
            if hr11 < 0 || d11_dev.is_null() {
                return;
            }

            let mut d12_dev: *mut c_void = ptr::null_mut();
            let hr12 = d3d12_create(
                ptr::null_mut(),
                D3D_FEATURE_LEVEL_11_0,
                &IID_ID3D12_DEVICE as *const Guid,
                &mut d12_dev,
            );
            if hr12 < 0 || d12_dev.is_null() {
                com_release(d11_ctx);
                com_release(d11_dev);
                return;
            }

            let desc = D3d11Texture2dDesc {
                width: 64,
                height: 64,
                mip_levels: 1,
                array_size: 1,
                format: DXGI_FORMAT_R8G8B8A8_UNORM,
                sample_desc: DxgiSampleDesc {
                    count: 1,
                    quality: 0,
                },
                usage: D3D11_USAGE_DEFAULT,
                bind_flags: D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_RENDER_TARGET,
                cpu_access_flags: 0,
                misc_flags: D3D11_RESOURCE_MISC_SHARED | D3D11_RESOURCE_MISC_SHARED_NTHANDLE,
            };
            let mut tex: *mut c_void = ptr::null_mut();
            let thr = d3d11_create_texture2d(d11_dev, &desc, &mut tex);
            assert!(thr >= 0 && !tex.is_null(), "CreateTexture2D hr=0x{thr:08x}");

            let mut res1: *mut c_void = ptr::null_mut();
            let qhr = com_query_interface(tex, &IID_IDXGI_RESOURCE1, &mut res1);
            assert!(qhr >= 0 && !res1.is_null(), "QI IDXGIResource1 hr=0x{qhr:08x}");

            let mut nt_handle: Handle = ptr::null_mut();
            let sh_hr = dxgi_resource1_create_shared_handle(
                res1,
                DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE,
                &mut nt_handle,
            );
            assert!(
                sh_hr >= 0 && !nt_handle.is_null(),
                "CreateSharedHandle hr=0x{sh_hr:08x}"
            );

            let d12_res = open_shared_d3d12_resource(d12_dev as usize, nt_handle as usize);
            assert_ne!(d12_res, 0, "ID3D12Device::OpenSharedHandle returned null");

            com_release(d12_res as *mut c_void);
            close_win32_handle(nt_handle);
            com_release(res1);
            com_release(tex);
            com_release(d12_dev);
            com_release(d11_ctx);
            com_release(d11_dev);
        }
    }
}
