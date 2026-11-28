//! Façade JSON indépendante de JNI : chaque appel renvoie
//! `{"ok":true,"data":…}` ou `{"ok":false,"code":"…","message":"…"}`.
//! Testable sur PC ; `android_bridge` ne fait que relayer.

use crate::archive::{self, CreateOpts, ExtractOpts};
use crate::compression::{detect, Format};
use crate::crypto::Secret;
use crate::error::{NfError, NfResult};
use crate::filesystem::{self, ConflictPolicy};
use crate::task_engine::{task_get, TaskCtl};
use crate::{checksum, logging};
use serde::Serialize;
use serde_json::{json, Value};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::Arc;

fn ok<T: Serialize>(v: T) -> String {
    json!({"ok": true, "data": v}).to_string()
}
fn err(e: &NfError) -> String {
    json!({"ok": false, "code": e.code(), "message": e.to_string()}).to_string()
}

/// Exécute `f`, capture les erreurs et les paniques (jamais de crash JNI).
pub fn guard<T: Serialize>(op: &str, f: impl FnOnce() -> NfResult<T>) -> String {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(Ok(v)) => ok(v),
        Ok(Err(e)) => {
            logging::log(&format!("{op}: {}", e.code()));
            err(&e)
        }
        Err(_) => {
            logging::log(&format!("{op}: PANIC"));
            err(&NfError::Io("erreur interne du moteur".into()))
        }
    }
}

fn ctl(id: u64) -> NfResult<Arc<TaskCtl>> {
    task_get(id).ok_or_else(|| NfError::Invalid("tâche inconnue".into()))
}

fn paths(json_list: &str) -> NfResult<Vec<PathBuf>> {
    serde_json::from_str::<Vec<String>>(json_list)
        .map(|v| v.into_iter().map(PathBuf::from).collect())
        .map_err(|e| NfError::Invalid(e.to_string()))
}

fn policy(s: &str) -> ConflictPolicy {
    match s {
        "overwrite" => ConflictPolicy::Overwrite,
        "skip" => ConflictPolicy::Skip,
        _ => ConflictPolicy::Rename,
    }
}

pub fn detect_format(path: &str) -> String {
    guard("detect", || Ok(detect(Path::new(path))))
}

pub fn list_archive(path: &str, password: Option<String>) -> String {
    let pw = Secret::from_opt(password);
    guard("list", || archive::list(Path::new(path), pw.as_ref()))
}

pub fn extract(task: u64, path: &str, opts_json: &str, password: Option<String>) -> String {
    let pw = Secret::from_opt(password);
    guard("extract", || {
        let c = ctl(task)?;
        let mut o: ExtractOpts = serde_json::from_str(opts_json).map_err(|e| NfError::Invalid(e.to_string()))?;
        o.password = pw;
        archive::extract(Path::new(path), &o, &c)
    })
}

pub fn create(task: u64, opts_json: &str, password: Option<String>) -> String {
    let pw = Secret::from_opt(password);
    guard("create", || {
        let c = ctl(task)?;
        let mut o: CreateOpts = serde_json::from_str(opts_json).map_err(|e| NfError::Invalid(e.to_string()))?;
        o.password = pw;
        archive::create(&o, &c)
    })
}

pub fn zip_add(task: u64, archive_path: &str, sources_json: &str, level: u32, password: Option<String>) -> String {
    let pw = Secret::from_opt(password);
    guard("zip_add", || archive::zip_add(Path::new(archive_path), &paths(sources_json)?, level, pw.as_ref(), &*ctl(task)?))
}

pub fn test_archive(task: u64, path: &str, password: Option<String>) -> String {
    let pw = Secret::from_opt(password);
    guard("test", || archive::test(Path::new(path), pw.as_ref(), &*ctl(task)?).map(|_| true))
}

pub fn read_entry(path: &str, entry: &str, password: Option<String>, max: u64) -> NfResult<Vec<u8>> {
    let pw = Secret::from_opt(password);
    archive::read_entry(Path::new(path), entry, pw.as_ref(), max)
}

pub fn hash(task: u64, path: &str) -> String {
    guard("hash", || checksum::hash_file(Path::new(path), &*ctl(task)?))
}

pub fn copy(task: u64, sources_json: &str, dest: &str, pol: &str) -> String {
    guard("copy", || {
        let c = ctl(task)?;
        filesystem::copy_items(&paths(sources_json)?, Path::new(dest), policy(pol), &c)?;
        Ok(report(&c))
    })
}

pub fn move_items(task: u64, sources_json: &str, dest: &str, pol: &str) -> String {
    guard("move", || {
        let c = ctl(task)?;
        filesystem::move_items(&paths(sources_json)?, Path::new(dest), policy(pol), &c)?;
        Ok(report(&c))
    })
}

pub fn delete(task: u64, sources_json: &str) -> String {
    guard("delete", || {
        let c = ctl(task)?;
        filesystem::delete_items(&paths(sources_json)?, &c)?;
        Ok(report(&c))
    })
}

fn report(c: &TaskCtl) -> Value {
    json!({"done": c.items_done.load(std::sync::atomic::Ordering::Relaxed), "skipped": c.skipped(), "failures": c.failures()})
}

pub fn task_snapshot(task: u64) -> String {
    guard("snapshot", || Ok(ctl(task)?.snapshot()))
}
pub fn task_failures(task: u64) -> String {
    guard("failures", || Ok(ctl(task)?.failures()))
}

/// Formats réellement compilés dans ce moteur (aucune promesse non tenue).
pub fn capabilities() -> String {
    let read: Vec<Format> = {
        let mut v = vec![Format::Zip, Format::SevenZ, Format::Tar, Format::TarGz, Format::TarBz2, Format::TarXz, Format::Gz, Format::Bz2, Format::Xz];
        if cfg!(feature = "rar") {
            v.insert(2, Format::Rar);
        }
        v
    };
    let create: Vec<Format> = read.iter().copied().filter(|f| f.can_create()).collect();
    ok(json!({
        "version": crate::VERSION,
        "read": read,
        "create": create,
        "password_create": [Format::Zip, Format::SevenZ],
        "split_create": true,
        "split_read": ["zip.001", "7z.001", "rar multipart"],
        "encryption": crate::crypto::supported_encryption(),
        "limits": {
            "iso": "non pris en charge",
            "rar_create": "non pris en charge (licence RAR)",
            "zip_append": "ZIP uniquement",
        }
    }))
}
