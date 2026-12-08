#![allow(non_snake_case, non_camel_case_types, dead_code)]

use std::ffi::{c_char, c_void, CString};
use std::ptr;

pub type JInt = i32;
pub type JLong = i64;
pub type JFloat = f32;
pub type JDouble = f64;
pub type JBoolean = u8;
pub type JByte = i8;
pub type JChar = u16;
pub type JShort = i16;
pub type JSize = i32;

pub const JNI_FALSE: JBoolean = 0;
pub const JNI_TRUE: JBoolean = 1;
pub const JNI_OK: JInt = 0;
pub const JNI_EDETACHED: JInt = -2;
pub const JNI_VERSION_1_6: JInt = 0x00010006;

pub type JObject = *mut c_void;
pub type JClass = *mut c_void;
pub type JString = *mut c_void;
pub type JArray = *mut c_void;
pub type JObjectArray = *mut c_void;
pub type JByteArray = *mut c_void;
pub type JLongArray = *mut c_void;
pub type JThrowable = *mut c_void;
pub type JMethodID = *mut c_void;
pub type JFieldID = *mut c_void;
pub type JWeak = *mut c_void;

#[repr(C)]
#[derive(Copy, Clone)]
pub union JValue {
    pub z: JBoolean,
    pub b: JByte,
    pub c: JChar,
    pub s: JShort,
    pub i: JInt,
    pub j: JLong,
    pub f: JFloat,
    pub d: JDouble,
    pub l: JObject,
}

#[repr(C)]
pub struct JavaVM {
    pub functions: *const JNIInvokeInterface,
}

#[repr(C)]
pub struct JNIInvokeInterface {
    pub reserved0: *const c_void,
    pub reserved1: *const c_void,
    pub reserved2: *const c_void,
    pub DestroyJavaVM: unsafe extern "system" fn(*mut JavaVM) -> JInt,
    pub AttachCurrentThread: unsafe extern "system" fn(*mut JavaVM, *mut *mut c_void, *mut c_void) -> JInt,
    pub DetachCurrentThread: unsafe extern "system" fn(*mut JavaVM) -> JInt,
    pub GetEnv: unsafe extern "system" fn(*mut JavaVM, *mut *mut c_void, JInt) -> JInt,
    pub AttachCurrentThreadAsDaemon:
        unsafe extern "system" fn(*mut JavaVM, *mut *mut c_void, *mut c_void) -> JInt,
}

#[repr(C)]
pub struct JNIEnv {
    pub functions: *const JNINativeInterface,
}

type FnPtr = *const c_void;

#[repr(C)]
pub struct JNINativeInterface {
    pub reserved0: FnPtr,
    pub reserved1: FnPtr,
    pub reserved2: FnPtr,
    pub reserved3: FnPtr,

    pub GetVersion: unsafe extern "system" fn(*mut JNIEnv) -> JInt,
    pub DefineClass: FnPtr,
    pub FindClass: unsafe extern "system" fn(*mut JNIEnv, *const c_char) -> JClass,
    pub FromReflectedMethod: FnPtr,
    pub FromReflectedField: FnPtr,
    pub ToReflectedMethod: FnPtr,
    pub GetSuperclass: FnPtr,
    pub IsAssignableFrom: FnPtr,
    pub ToReflectedField: FnPtr,

    pub Throw: FnPtr,
    pub ThrowNew: unsafe extern "system" fn(*mut JNIEnv, JClass, *const c_char) -> JInt,
    pub ExceptionOccurred: FnPtr,
    pub ExceptionDescribe: FnPtr,
    pub ExceptionClear: unsafe extern "system" fn(*mut JNIEnv),
    pub FatalError: FnPtr,

    pub PushLocalFrame: FnPtr,
    pub PopLocalFrame: FnPtr,

    pub NewGlobalRef: unsafe extern "system" fn(*mut JNIEnv, JObject) -> JObject,
    pub DeleteGlobalRef: unsafe extern "system" fn(*mut JNIEnv, JObject),
    pub DeleteLocalRef: unsafe extern "system" fn(*mut JNIEnv, JObject),
    pub IsSameObject: FnPtr,
    pub NewLocalRef: FnPtr,
    pub EnsureLocalCapacity: FnPtr,

    pub AllocObject: FnPtr,
    pub NewObject: FnPtr,
    pub NewObjectV: FnPtr,
    pub NewObjectA: FnPtr,

    pub GetObjectClass: unsafe extern "system" fn(*mut JNIEnv, JObject) -> JClass,
    pub IsInstanceOf: FnPtr,

    pub GetMethodID:
        unsafe extern "system" fn(*mut JNIEnv, JClass, *const c_char, *const c_char) -> JMethodID,

    pub CallObjectMethod: FnPtr,
    pub CallObjectMethodV: FnPtr,
    pub CallObjectMethodA: FnPtr,
    pub CallBooleanMethod: FnPtr,
    pub CallBooleanMethodV: FnPtr,
    pub CallBooleanMethodA: FnPtr,
    pub CallByteMethod: FnPtr,
    pub CallByteMethodV: FnPtr,
    pub CallByteMethodA: FnPtr,
    pub CallCharMethod: FnPtr,
    pub CallCharMethodV: FnPtr,
    pub CallCharMethodA: FnPtr,
    pub CallShortMethod: FnPtr,
    pub CallShortMethodV: FnPtr,
    pub CallShortMethodA: FnPtr,
    pub CallIntMethod: FnPtr,
    pub CallIntMethodV: FnPtr,
    pub CallIntMethodA: FnPtr,
    pub CallLongMethod: FnPtr,
    pub CallLongMethodV: FnPtr,
    pub CallLongMethodA: FnPtr,
    pub CallFloatMethod: FnPtr,
    pub CallFloatMethodV: FnPtr,
    pub CallFloatMethodA: FnPtr,
    pub CallDoubleMethod: FnPtr,
    pub CallDoubleMethodV: FnPtr,
    pub CallDoubleMethodA: FnPtr,

    pub CallVoidMethod: FnPtr,
    pub CallVoidMethodV: FnPtr,
    pub CallVoidMethodA:
        unsafe extern "system" fn(*mut JNIEnv, JObject, JMethodID, *const JValue),

    // CallNonvirtual*Method{,V,A}: 10 types * 3 = 30 pointers
    pub CallNonvirtualObjectMethod: FnPtr,
    pub CallNonvirtualObjectMethodV: FnPtr,
    pub CallNonvirtualObjectMethodA: FnPtr,
    pub CallNonvirtualBooleanMethod: FnPtr,
    pub CallNonvirtualBooleanMethodV: FnPtr,
    pub CallNonvirtualBooleanMethodA: FnPtr,
    pub CallNonvirtualByteMethod: FnPtr,
    pub CallNonvirtualByteMethodV: FnPtr,
    pub CallNonvirtualByteMethodA: FnPtr,
    pub CallNonvirtualCharMethod: FnPtr,
    pub CallNonvirtualCharMethodV: FnPtr,
    pub CallNonvirtualCharMethodA: FnPtr,
    pub CallNonvirtualShortMethod: FnPtr,
    pub CallNonvirtualShortMethodV: FnPtr,
    pub CallNonvirtualShortMethodA: FnPtr,
    pub CallNonvirtualIntMethod: FnPtr,
    pub CallNonvirtualIntMethodV: FnPtr,
    pub CallNonvirtualIntMethodA: FnPtr,
    pub CallNonvirtualLongMethod: FnPtr,
    pub CallNonvirtualLongMethodV: FnPtr,
    pub CallNonvirtualLongMethodA: FnPtr,
    pub CallNonvirtualFloatMethod: FnPtr,
    pub CallNonvirtualFloatMethodV: FnPtr,
    pub CallNonvirtualFloatMethodA: FnPtr,
    pub CallNonvirtualDoubleMethod: FnPtr,
    pub CallNonvirtualDoubleMethodV: FnPtr,
    pub CallNonvirtualDoubleMethodA: FnPtr,
    pub CallNonvirtualVoidMethod: FnPtr,
    pub CallNonvirtualVoidMethodV: FnPtr,
    pub CallNonvirtualVoidMethodA: FnPtr,

    pub GetFieldID: FnPtr,
    // Get*Field: 9 pointers
    pub GetObjectField: FnPtr,
    pub GetBooleanField: FnPtr,
    pub GetByteField: FnPtr,
    pub GetCharField: FnPtr,
    pub GetShortField: FnPtr,
    pub GetIntField: FnPtr,
    pub GetLongField: FnPtr,
    pub GetFloatField: FnPtr,
    pub GetDoubleField: FnPtr,
    // Set*Field: 9 pointers
    pub SetObjectField: FnPtr,
    pub SetBooleanField: FnPtr,
    pub SetByteField: FnPtr,
    pub SetCharField: FnPtr,
    pub SetShortField: FnPtr,
    pub SetIntField: FnPtr,
    pub SetLongField: FnPtr,
    pub SetFloatField: FnPtr,
    pub SetDoubleField: FnPtr,

    pub GetStaticMethodID: FnPtr,
    // CallStatic*Method{,V,A}: 10 types * 3 = 30 pointers
    pub CallStaticObjectMethod: FnPtr,
    pub CallStaticObjectMethodV: FnPtr,
    pub CallStaticObjectMethodA: FnPtr,
    pub CallStaticBooleanMethod: FnPtr,
    pub CallStaticBooleanMethodV: FnPtr,
    pub CallStaticBooleanMethodA: FnPtr,
    pub CallStaticByteMethod: FnPtr,
    pub CallStaticByteMethodV: FnPtr,
    pub CallStaticByteMethodA: FnPtr,
    pub CallStaticCharMethod: FnPtr,
    pub CallStaticCharMethodV: FnPtr,
    pub CallStaticCharMethodA: FnPtr,
    pub CallStaticShortMethod: FnPtr,
    pub CallStaticShortMethodV: FnPtr,
    pub CallStaticShortMethodA: FnPtr,
    pub CallStaticIntMethod: FnPtr,
    pub CallStaticIntMethodV: FnPtr,
    pub CallStaticIntMethodA: FnPtr,
    pub CallStaticLongMethod: FnPtr,
    pub CallStaticLongMethodV: FnPtr,
    pub CallStaticLongMethodA: FnPtr,
    pub CallStaticFloatMethod: FnPtr,
    pub CallStaticFloatMethodV: FnPtr,
    pub CallStaticFloatMethodA: FnPtr,
    pub CallStaticDoubleMethod: FnPtr,
    pub CallStaticDoubleMethodV: FnPtr,
    pub CallStaticDoubleMethodA: FnPtr,
    pub CallStaticVoidMethod: FnPtr,
    pub CallStaticVoidMethodV: FnPtr,
    pub CallStaticVoidMethodA: FnPtr,

    pub GetStaticFieldID: FnPtr,
    // GetStatic*Field: 9 pointers
    pub GetStaticObjectField: FnPtr,
    pub GetStaticBooleanField: FnPtr,
    pub GetStaticByteField: FnPtr,
    pub GetStaticCharField: FnPtr,
    pub GetStaticShortField: FnPtr,
    pub GetStaticIntField: FnPtr,
    pub GetStaticLongField: FnPtr,
    pub GetStaticFloatField: FnPtr,
    pub GetStaticDoubleField: FnPtr,
    // SetStatic*Field: 9 pointers
    pub SetStaticObjectField: FnPtr,
    pub SetStaticBooleanField: FnPtr,
    pub SetStaticByteField: FnPtr,
    pub SetStaticCharField: FnPtr,
    pub SetStaticShortField: FnPtr,
    pub SetStaticIntField: FnPtr,
    pub SetStaticLongField: FnPtr,
    pub SetStaticFloatField: FnPtr,
    pub SetStaticDoubleField: FnPtr,

    pub NewString: unsafe extern "system" fn(*mut JNIEnv, *const JChar, JSize) -> JString,
    pub GetStringLength: unsafe extern "system" fn(*mut JNIEnv, JString) -> JSize,
    pub GetStringChars:
        unsafe extern "system" fn(*mut JNIEnv, JString, *mut JBoolean) -> *const JChar,
    pub ReleaseStringChars: unsafe extern "system" fn(*mut JNIEnv, JString, *const JChar),

    pub NewStringUTF: FnPtr,
    pub GetStringUTFLength: FnPtr,
    pub GetStringUTFChars: FnPtr,
    pub ReleaseStringUTFChars: FnPtr,

    pub GetArrayLength: unsafe extern "system" fn(*mut JNIEnv, JArray) -> JSize,
    pub NewObjectArray: FnPtr,
    pub GetObjectArrayElement: unsafe extern "system" fn(*mut JNIEnv, JObjectArray, JSize) -> JObject,
    pub SetObjectArrayElement: FnPtr,

    // New*Array: 8 pointers
    pub NewBooleanArray: FnPtr,
    pub NewByteArray: unsafe extern "system" fn(*mut JNIEnv, JSize) -> JByteArray,
    pub NewCharArray: FnPtr,
    pub NewShortArray: FnPtr,
    pub NewIntArray: FnPtr,
    pub NewLongArray: FnPtr,
    pub NewFloatArray: FnPtr,
    pub NewDoubleArray: FnPtr,

    // Get*ArrayElements: 8 pointers
    pub GetBooleanArrayElements: FnPtr,
    pub GetByteArrayElements: FnPtr,
    pub GetCharArrayElements: FnPtr,
    pub GetShortArrayElements: FnPtr,
    pub GetIntArrayElements: FnPtr,
    pub GetLongArrayElements: FnPtr,
    pub GetFloatArrayElements: FnPtr,
    pub GetDoubleArrayElements: FnPtr,

    // Release*ArrayElements: 8 pointers
    pub ReleaseBooleanArrayElements: FnPtr,
    pub ReleaseByteArrayElements: FnPtr,
    pub ReleaseCharArrayElements: FnPtr,
    pub ReleaseShortArrayElements: FnPtr,
    pub ReleaseIntArrayElements: FnPtr,
    pub ReleaseLongArrayElements: FnPtr,
    pub ReleaseFloatArrayElements: FnPtr,
    pub ReleaseDoubleArrayElements: FnPtr,

    // Get*ArrayRegion: 8 pointers
    pub GetBooleanArrayRegion: FnPtr,
    pub GetByteArrayRegion: FnPtr,
    pub GetCharArrayRegion: FnPtr,
    pub GetShortArrayRegion: FnPtr,
    pub GetIntArrayRegion: FnPtr,
    pub GetLongArrayRegion: FnPtr,
    pub GetFloatArrayRegion: FnPtr,
    pub GetDoubleArrayRegion: FnPtr,

    // Set*ArrayRegion: 8 pointers
    pub SetBooleanArrayRegion: FnPtr,
    pub SetByteArrayRegion:
        unsafe extern "system" fn(*mut JNIEnv, JByteArray, JSize, JSize, *const JByte),
    pub SetCharArrayRegion: FnPtr,
    pub SetShortArrayRegion: FnPtr,
    pub SetIntArrayRegion: FnPtr,
    pub SetLongArrayRegion:
        unsafe extern "system" fn(*mut JNIEnv, JLongArray, JSize, JSize, *const JLong),
    pub SetFloatArrayRegion: FnPtr,
    pub SetDoubleArrayRegion: FnPtr,

    pub RegisterNatives: FnPtr,
    pub UnregisterNatives: FnPtr,
    pub MonitorEnter: FnPtr,
    pub MonitorExit: FnPtr,
    pub GetJavaVM: unsafe extern "system" fn(*mut JNIEnv, *mut *mut JavaVM) -> JInt,
    pub GetStringRegion: FnPtr,
    pub GetStringUTFRegion: FnPtr,
    pub GetPrimitiveArrayCritical: FnPtr,
    pub ReleasePrimitiveArrayCritical: FnPtr,
    pub GetStringCritical: FnPtr,
    pub ReleaseStringCritical: FnPtr,
    pub NewWeakGlobalRef: FnPtr,
    pub DeleteWeakGlobalRef: FnPtr,
    pub ExceptionCheck: unsafe extern "system" fn(*mut JNIEnv) -> JBoolean,
}

pub unsafe fn jstring_to_string(env: *mut JNIEnv, value: JString) -> String {
    if env.is_null() || value.is_null() {
        return String::new();
    }
    let vtable = &*(*env).functions;
    let len = (vtable.GetStringLength)(env, value);
    if len <= 0 {
        return String::new();
    }
    let chars = (vtable.GetStringChars)(env, value, ptr::null_mut());
    if chars.is_null() {
        return String::new();
    }
    let slice = std::slice::from_raw_parts(chars, len as usize);
    let text = String::from_utf16_lossy(slice);
    (vtable.ReleaseStringChars)(env, value, chars);
    text
}

pub unsafe fn string_to_jstring(env: *mut JNIEnv, value: &str) -> JString {
    if env.is_null() {
        return ptr::null_mut();
    }
    let utf16: Vec<u16> = value.encode_utf16().collect();
    let vtable = &*(*env).functions;
    let ptr_chars = if utf16.is_empty() {
        [0u16; 1].as_ptr()
    } else {
        utf16.as_ptr()
    };
    (vtable.NewString)(env, ptr_chars, utf16.len() as JSize)
}

pub unsafe fn jstring_array_to_vec(env: *mut JNIEnv, array: JObjectArray) -> Vec<String> {
    if env.is_null() || array.is_null() {
        return Vec::new();
    }
    let vtable = &*(*env).functions;
    let count = (vtable.GetArrayLength)(env, array);
    if count <= 0 {
        return Vec::new();
    }
    let mut out = Vec::with_capacity(count as usize);
    for idx in 0..count {
        let item = (vtable.GetObjectArrayElement)(env, array, idx);
        if !item.is_null() {
            let text = jstring_to_string(env, item);
            if !text.is_empty() {
                out.push(text);
            }
            (vtable.DeleteLocalRef)(env, item);
        }
    }
    out
}

pub unsafe fn set_long_array_region(env: *mut JNIEnv, array: JLongArray, values: &[JLong]) {
    if env.is_null() || array.is_null() || values.is_empty() {
        return;
    }
    let vtable = &*(*env).functions;
    let len = (vtable.GetArrayLength)(env, array);
    let count = (len as usize).min(values.len()) as JSize;
    if count > 0 {
        (vtable.SetLongArrayRegion)(env, array, 0, count, values.as_ptr());
    }
}

pub unsafe fn bytes_to_jbytearray(env: *mut JNIEnv, values: &[u8]) -> JByteArray {
    if env.is_null() {
        return ptr::null_mut();
    }
    let Ok(count) = JSize::try_from(values.len()) else {
        return ptr::null_mut();
    };
    let vtable = &*(*env).functions;
    let array = (vtable.NewByteArray)(env, count);
    if array.is_null() {
        return ptr::null_mut();
    }
    if count > 0 {
        (vtable.SetByteArrayRegion)(env, array, 0, count, values.as_ptr().cast::<JByte>());
    }
    array
}

pub unsafe fn throw_illegal_state(env: *mut JNIEnv, message: &str) {
    if env.is_null() {
        return;
    }
    let vtable = &*(*env).functions;
    let class_name = b"java/lang/IllegalStateException\0";
    let cls = (vtable.FindClass)(env, class_name.as_ptr() as *const c_char);
    if !cls.is_null() {
        let msg = CString::new(message.replace('\0', " ")).unwrap_or_else(|_| {
            CString::new("Native player error").expect("static string")
        });
        (vtable.ThrowNew)(env, cls, msg.as_ptr());
        (vtable.DeleteLocalRef)(env, cls);
    }
}

pub unsafe fn get_env_did_attach(vm: *mut JavaVM, daemon: bool) -> (*mut JNIEnv, bool) {
    if vm.is_null() {
        return (ptr::null_mut(), false);
    }
    let invoke = &*(*vm).functions;
    let mut raw_env: *mut c_void = ptr::null_mut();
    let status = (invoke.GetEnv)(vm, &mut raw_env, JNI_VERSION_1_6);
    if status == JNI_OK {
        return (raw_env as *mut JNIEnv, false);
    }
    if status != JNI_EDETACHED {
        return (ptr::null_mut(), false);
    }
    let attach_res = if daemon {
        (invoke.AttachCurrentThreadAsDaemon)(vm, &mut raw_env, ptr::null_mut())
    } else {
        (invoke.AttachCurrentThread)(vm, &mut raw_env, ptr::null_mut())
    };
    if attach_res == JNI_OK {
        (raw_env as *mut JNIEnv, true)
    } else {
        (ptr::null_mut(), false)
    }
}

pub unsafe fn detach_current_thread(vm: *mut JavaVM) {
    if !vm.is_null() {
        let invoke = &*(*vm).functions;
        (invoke.DetachCurrentThread)(vm);
    }
}
