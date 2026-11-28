//! Module `logging` : journal technique en mémoire, sans contenu de fichier,
//! sans mot de passe ; les chemins sont réduits à leur extension.

use std::collections::VecDeque;
use std::sync::{Mutex, OnceLock};

fn buf() -> &'static Mutex<VecDeque<String>> {
    static B: OnceLock<Mutex<VecDeque<String>>> = OnceLock::new();
    B.get_or_init(|| Mutex::new(VecDeque::with_capacity(256)))
}

/// Anonymise un chemin : « /storage/…/photo.jpg » → « *.jpg ».
pub fn anon(path: &str) -> String {
    match path.rsplit_once('.') {
        Some((_, ext)) if ext.len() <= 8 && !ext.contains('/') => format!("*.{ext}"),
        _ => "*".into(),
    }
}

pub fn log(event: &str) {
    if let Ok(mut b) = buf().lock() {
        if b.len() >= 256 {
            b.pop_front();
        }
        b.push_back(event.to_string());
    }
}

pub fn export() -> String {
    buf().lock().map(|b| b.iter().cloned().collect::<Vec<_>>().join("\n")).unwrap_or_default()
}
