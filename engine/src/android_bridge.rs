//! Module `android_bridge` : fonctions JNI de `com.nothing.files.engine.NativeEngine`.
//! Toutes les fonctions sont bloquantes ; Kotlin les appelle depuis Dispatchers.IO.

use crate::{api, logging, task_engine as te};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring};
use jni::JNIEnv;

fn s(env: &mut JNIEnv, v: &JString) -> String {
    if v.is_null() {
        return String::new();
    }
    env.get_string(v).map(|x| x.into()).unwrap_or_default()
}
fn opt(env: &mut JNIEnv, v: &JString) -> Option<String> {
    if v.is_null() {
        None
    } else {
        Some(s(env, v))
    }
}
fn out(env: &mut JNIEnv, v: String) -> jstring {
    env.new_string(v).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

macro_rules! jfn {
    ($name:ident ( $env:ident ; $($arg:ident : $t:ty),* ) -> $ret:ty $body:block) => {
        #[no_mangle]
        #[allow(unused_variables, unused_mut)]
        pub extern "system" fn $name(mut jenv: JNIEnv, _c: JClass, $($arg: $t),*) -> $ret {
            let $env = &mut jenv;
            $body
        }
    };
}

jfn!(Java_com_nothing_files_engine_NativeEngine_capabilities(env; ) -> jstring { out(env, api::capabilities()) });

jfn!(Java_com_nothing_files_engine_NativeEngine_taskCreate(env; ) -> jlong { te::task_create() as jlong });
jfn!(Java_com_nothing_files_engine_NativeEngine_taskCancel(env; id: jlong) -> () { if let Some(t) = te::task_get(id as u64) { t.cancel() } });
jfn!(Java_com_nothing_files_engine_NativeEngine_taskPause(env; id: jlong, p: jboolean) -> () { if let Some(t) = te::task_get(id as u64) { t.set_paused(p != 0) } });
jfn!(Java_com_nothing_files_engine_NativeEngine_taskSetWriteLimit(env; id: jlong, b: jlong) -> () { if let Some(t) = te::task_get(id as u64) { t.write_limit.store(b.max(0) as u64, std::sync::atomic::Ordering::Relaxed) } });
jfn!(Java_com_nothing_files_engine_NativeEngine_taskRelease(env; id: jlong) -> () { te::task_release(id as u64) });
jfn!(Java_com_nothing_files_engine_NativeEngine_taskSnapshot(env; id: jlong) -> jstring { out(env, api::task_snapshot(id as u64)) });

jfn!(Java_com_nothing_files_engine_NativeEngine_detectFormat(env; path: JString) -> jstring {
    let p = s(env, &path); out(env, api::detect_format(&p))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_listArchive(env; path: JString, pw: JString) -> jstring {
    let p = s(env, &path); let w = opt(env, &pw); out(env, api::list_archive(&p, w))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_extract(env; id: jlong, path: JString, opts: JString, pw: JString) -> jstring {
    let p = s(env, &path); let o = s(env, &opts); let w = opt(env, &pw);
    out(env, api::extract(id as u64, &p, &o, w))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_create(env; id: jlong, opts: JString, pw: JString) -> jstring {
    let o = s(env, &opts); let w = opt(env, &pw); out(env, api::create(id as u64, &o, w))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_zipAdd(env; id: jlong, archive: JString, sources: JString, level: jint, pw: JString) -> jstring {
    let a = s(env, &archive); let so = s(env, &sources); let w = opt(env, &pw);
    out(env, api::zip_add(id as u64, &a, &so, level.max(0) as u32, w))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_testArchive(env; id: jlong, path: JString, pw: JString) -> jstring {
    let p = s(env, &path); let w = opt(env, &pw); out(env, api::test_archive(id as u64, &p, w))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_readEntry(env; path: JString, entry: JString, pw: JString, max: jlong) -> jbyteArray {
    let p = s(env, &path); let e = s(env, &entry); let w = opt(env, &pw);
    match api::read_entry(&p, &e, w, max.max(0) as u64) {
        Ok(bytes) => env.byte_array_from_slice(&bytes).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut()),
        Err(_) => std::ptr::null_mut(),
    }
});
jfn!(Java_com_nothing_files_engine_NativeEngine_hash(env; id: jlong, path: JString) -> jstring {
    let p = s(env, &path); out(env, api::hash(id as u64, &p))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_copy(env; id: jlong, src: JString, dest: JString, pol: JString) -> jstring {
    let a = s(env, &src); let d = s(env, &dest); let p = s(env, &pol); out(env, api::copy(id as u64, &a, &d, &p))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_move(env; id: jlong, src: JString, dest: JString, pol: JString) -> jstring {
    let a = s(env, &src); let d = s(env, &dest); let p = s(env, &pol); out(env, api::move_items(id as u64, &a, &d, &p))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_delete(env; id: jlong, src: JString) -> jstring {
    let a = s(env, &src); out(env, api::delete(id as u64, &a))
});
jfn!(Java_com_nothing_files_engine_NativeEngine_cleanupPartials(env; dir: JString) -> jint {
    let d = s(env, &dir); crate::filesystem::cleanup_partials(std::path::Path::new(&d)) as jint
});
jfn!(Java_com_nothing_files_engine_NativeEngine_exportLogs(env; ) -> jstring { out(env, logging::export()) });
