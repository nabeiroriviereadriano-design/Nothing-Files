//! Module `compression` : détection de format et niveaux.

use serde::{Deserialize, Serialize};
use std::fs::File;
use std::io::Read;
use std::path::Path;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Format {
    Zip,
    SevenZ,
    Rar,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    Gz,
    Bz2,
    Xz,
}

impl Format {
    pub fn extension(self) -> &'static str {
        match self {
            Format::Zip => "zip",
            Format::SevenZ => "7z",
            Format::Rar => "rar",
            Format::Tar => "tar",
            Format::TarGz => "tar.gz",
            Format::TarBz2 => "tar.bz2",
            Format::TarXz => "tar.xz",
            Format::Gz => "gz",
            Format::Bz2 => "bz2",
            Format::Xz => "xz",
        }
    }
    pub fn can_create(self) -> bool {
        !matches!(self, Format::Rar)
    }
    pub fn supports_password(self) -> bool {
        matches!(self, Format::Zip | Format::SevenZ)
    }
}

/// Détection par signature (prioritaire) puis par extension.
pub fn detect(path: &Path) -> Option<Format> {
    let name = path.file_name()?.to_string_lossy().to_lowercase();
    let name = strip_volume_suffix(&name);
    let mut head = [0u8; 264];
    let n = File::open(path).and_then(|mut f| f.read(&mut head)).unwrap_or(0);
    let h = &head[..n];
    let by_ext = || -> Option<Format> {
        Some(if name.ends_with(".tar.gz") || name.ends_with(".tgz") {
            Format::TarGz
        } else if name.ends_with(".tar.bz2") || name.ends_with(".tbz2") || name.ends_with(".tbz") {
            Format::TarBz2
        } else if name.ends_with(".tar.xz") || name.ends_with(".txz") {
            Format::TarXz
        } else if name.ends_with(".tar") {
            Format::Tar
        } else if name.ends_with(".zip") || name.ends_with(".apk") || name.ends_with(".jar") {
            Format::Zip
        } else if name.ends_with(".7z") {
            Format::SevenZ
        } else if name.ends_with(".rar") {
            Format::Rar
        } else if name.ends_with(".gz") {
            Format::Gz
        } else if name.ends_with(".bz2") {
            Format::Bz2
        } else if name.ends_with(".xz") {
            Format::Xz
        } else {
            return None;
        })
    };
    if h.starts_with(b"PK\x03\x04") || h.starts_with(b"PK\x05\x06") || h.starts_with(b"PK\x07\x08") {
        return Some(Format::Zip);
    }
    if h.starts_with(&[0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C]) {
        return Some(Format::SevenZ);
    }
    if h.starts_with(b"Rar!\x1a\x07") {
        return Some(Format::Rar);
    }
    let tar_name = |f_tar: Format, f_single: Format| {
        if name.contains(".tar") || name.ends_with(".tgz") || name.ends_with(".tbz2") || name.ends_with(".txz") {
            f_tar
        } else {
            f_single
        }
    };
    if h.starts_with(&[0x1F, 0x8B]) {
        return Some(tar_name(Format::TarGz, Format::Gz));
    }
    if h.starts_with(b"BZh") {
        return Some(tar_name(Format::TarBz2, Format::Bz2));
    }
    if h.starts_with(&[0xFD, b'7', b'z', b'X', b'Z', 0x00]) {
        return Some(tar_name(Format::TarXz, Format::Xz));
    }
    if n >= 262 && &h[257..262] == b"ustar" {
        return Some(Format::Tar);
    }
    by_ext()
}

/// « archive.7z.001 » → « archive.7z »
pub fn strip_volume_suffix(name: &str) -> String {
    if let Some((base, num)) = name.rsplit_once('.') {
        if num.len() == 3 && num.chars().all(|c| c.is_ascii_digit()) {
            return base.to_string();
        }
    }
    name.to_string()
}

/// Niveau utilisateur 0..=9 (0 = stockage sans compression).
pub fn clamp_level(level: u32) -> u32 {
    level.min(9)
}
