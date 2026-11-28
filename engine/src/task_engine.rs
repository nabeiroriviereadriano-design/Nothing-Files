//! Module `task_engine` : progression, pause, annulation, rapport d'échecs.
//!
//! Chaque opération lourde reçoit un `TaskCtl`. Kotlin lance la fonction
//! bloquante sur un thread d'arrière-plan et interroge `snapshot()` à
//! intervalle régulier (≈ 4 fois/s) : aucun rappel JNI depuis les threads natifs.

use crate::error::{cancel_io_error, NfError, NfResult};
use serde::Serialize;
use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize)]
pub struct ItemFailure {
    pub path: String,
    pub code: String,
    pub message: String,
}

#[derive(Debug)]
pub struct TaskCtl {
    cancel: AtomicBool,
    paused: AtomicBool,
    pub bytes_done: AtomicU64,
    pub bytes_total: AtomicU64,
    pub items_done: AtomicU64,
    pub items_total: AtomicU64,
    pub items_skipped: AtomicU64,
    pub items_failed: AtomicU64,
    current: Mutex<String>,
    failures: Mutex<Vec<ItemFailure>>,
    skipped: Mutex<Vec<String>>,
    started: Instant,
    /// Limite d'octets écrits (espace libre connu) ; 0 = illimité.
    pub write_limit: AtomicU64,
    written: AtomicU64,
}

#[derive(Debug, Serialize)]
pub struct Snapshot {
    pub bytes_done: u64,
    pub bytes_total: u64,
    pub items_done: u64,
    pub items_total: u64,
    pub items_skipped: u64,
    pub items_failed: u64,
    pub current: String,
    pub elapsed_ms: u64,
    pub bytes_per_sec: u64,
    pub eta_ms: Option<u64>,
    pub paused: bool,
    pub cancelled: bool,
}

impl Default for TaskCtl {
    fn default() -> Self {
        Self::new()
    }
}

impl TaskCtl {
    pub fn new() -> Self {
        TaskCtl {
            cancel: AtomicBool::new(false),
            paused: AtomicBool::new(false),
            bytes_done: AtomicU64::new(0),
            bytes_total: AtomicU64::new(0),
            items_done: AtomicU64::new(0),
            items_total: AtomicU64::new(0),
            items_skipped: AtomicU64::new(0),
            items_failed: AtomicU64::new(0),
            current: Mutex::new(String::new()),
            failures: Mutex::new(Vec::new()),
            skipped: Mutex::new(Vec::new()),
            started: Instant::now(),
            write_limit: AtomicU64::new(0),
            written: AtomicU64::new(0),
        }
    }

    pub fn cancel(&self) {
        self.cancel.store(true, Relaxed);
        self.paused.store(false, Relaxed);
    }
    pub fn set_paused(&self, p: bool) {
        self.paused.store(p, Relaxed);
    }
    pub fn is_cancelled(&self) -> bool {
        self.cancel.load(Relaxed)
    }

    /// Point de contrôle : bloque si en pause, échoue si annulé.
    pub fn check(&self) -> NfResult<()> {
        while self.paused.load(Relaxed) && !self.is_cancelled() {
            std::thread::sleep(Duration::from_millis(80));
        }
        if self.is_cancelled() {
            Err(NfError::Cancelled)
        } else {
            Ok(())
        }
    }

    pub fn set_current(&self, s: &str) {
        if let Ok(mut c) = self.current.lock() {
            c.clear();
            c.push_str(s);
        }
    }
    pub fn add_total(&self, bytes: u64, items: u64) {
        self.bytes_total.fetch_add(bytes, Relaxed);
        self.items_total.fetch_add(items, Relaxed);
    }
    pub fn item_done(&self) {
        self.items_done.fetch_add(1, Relaxed);
    }
    pub fn skip(&self, path: &str) {
        self.items_skipped.fetch_add(1, Relaxed);
        if let Ok(mut s) = self.skipped.lock() {
            if s.len() < 500 {
                s.push(path.to_string());
            }
        }
    }
    pub fn fail(&self, path: &str, err: &NfError) {
        self.items_failed.fetch_add(1, Relaxed);
        if let Ok(mut f) = self.failures.lock() {
            if f.len() < 500 {
                f.push(ItemFailure {
                    path: path.to_string(),
                    code: err.code().to_string(),
                    message: err.to_string(),
                });
            }
        }
    }
    pub fn failures(&self) -> Vec<ItemFailure> {
        self.failures.lock().map(|f| f.clone()).unwrap_or_default()
    }
    pub fn skipped(&self) -> Vec<String> {
        self.skipped.lock().map(|f| f.clone()).unwrap_or_default()
    }

    fn account_write(&self, n: u64) -> io::Result<()> {
        let total = self.written.fetch_add(n, Relaxed) + n;
        let lim = self.write_limit.load(Relaxed);
        if lim > 0 && total > lim {
            return Err(io::Error::from_raw_os_error(28)); // ENOSPC
        }
        Ok(())
    }

    pub fn snapshot(&self) -> Snapshot {
        let elapsed = self.started.elapsed();
        let done = self.bytes_done.load(Relaxed);
        let total = self.bytes_total.load(Relaxed);
        let ms = elapsed.as_millis().max(1) as u64;
        let bps = done.saturating_mul(1000) / ms;
        // ETA seulement quand elle est fiable : au moins 1,5 s et 2 % de progression.
        let eta = if total > 0 && done > total / 50 && ms > 1500 && bps > 0 && done <= total {
            Some((total - done).saturating_mul(1000) / bps)
        } else {
            None
        };
        Snapshot {
            bytes_done: done,
            bytes_total: total,
            items_done: self.items_done.load(Relaxed),
            items_total: self.items_total.load(Relaxed),
            items_skipped: self.items_skipped.load(Relaxed),
            items_failed: self.items_failed.load(Relaxed),
            current: self.current.lock().map(|c| c.clone()).unwrap_or_default(),
            elapsed_ms: ms,
            bytes_per_sec: bps,
            eta_ms: eta,
            paused: self.paused.load(Relaxed),
            cancelled: self.is_cancelled(),
        }
    }
}

// ---------- Registre global des tâches (handles 64 bits pour Kotlin) ----------

fn registry() -> &'static Mutex<HashMap<u64, Arc<TaskCtl>>> {
    static R: OnceLock<Mutex<HashMap<u64, Arc<TaskCtl>>>> = OnceLock::new();
    R.get_or_init(|| Mutex::new(HashMap::new()))
}
static NEXT_ID: AtomicU64 = AtomicU64::new(1);

pub fn task_create() -> u64 {
    let id = NEXT_ID.fetch_add(1, Relaxed);
    registry().lock().unwrap().insert(id, Arc::new(TaskCtl::new()));
    id
}
pub fn task_get(id: u64) -> Option<Arc<TaskCtl>> {
    registry().lock().unwrap().get(&id).cloned()
}
pub fn task_release(id: u64) {
    registry().lock().unwrap().remove(&id);
}

// ---------- Flux instrumentés ----------

pub const BUF_SIZE: usize = 256 * 1024;

/// Copie par blocs avec progression et points d'annulation.
pub fn copy_stream<R: Read + ?Sized, W: Write + ?Sized>(r: &mut R, w: &mut W, ctl: &TaskCtl) -> NfResult<u64> {
    copy_stream_opts(r, w, ctl, true)
}

/// `count = false` : la progression est déjà suivie ailleurs (lecture source).
pub fn copy_stream_opts<R: Read + ?Sized, W: Write + ?Sized>(
    r: &mut R,
    w: &mut W,
    ctl: &TaskCtl,
    count: bool,
) -> NfResult<u64> {
    let mut buf = vec![0u8; BUF_SIZE];
    let mut total = 0u64;
    loop {
        ctl.check()?;
        let n = match r.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => n,
            Err(e) if e.kind() == io::ErrorKind::Interrupted && !ctl.is_cancelled() => continue,
            Err(e) => return Err(e.into()),
        };
        ctl.account_write(n as u64)?;
        w.write_all(&buf[..n])?;
        total += n as u64;
        if count {
            ctl.bytes_done.fetch_add(n as u64, Relaxed);
        }
    }
    Ok(total)
}

/// Lecteur qui compte les octets lus (côté source) et vérifie l'annulation.
/// Utilisé quand une bibliothèque tierce consomme elle-même le flux (compression).
pub struct ProgressReader<'a, R> {
    pub inner: R,
    pub ctl: &'a TaskCtl,
}
impl<R: Read> Read for ProgressReader<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        if self.ctl.check().is_err() {
            return Err(cancel_io_error());
        }
        let n = self.inner.read(buf)?;
        self.ctl.bytes_done.fetch_add(n as u64, Relaxed);
        Ok(n)
    }
}
