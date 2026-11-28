//! Module `archive` : lister, extraire, tester et créer des archives.
//!
//! Tout est traité en flux : une archive n'est jamais chargée entièrement
//! en mémoire. Chaque entrée extraite passe par `sanitize_entry_name` +
//! `safe_join` (anti path-traversal) puis par un `AtomicFile`.

use crate::compression::{clamp_level, detect, strip_volume_suffix, Format};
use crate::crypto::Secret;
use crate::error::{NfError, NfResult};
use crate::filesystem::{resolve_conflict, safe_join, sanitize_entry_name, AtomicFile, ConflictPolicy};
use crate::task_engine::{copy_stream, copy_stream_opts, ProgressReader, TaskCtl, BUF_SIZE};
use serde::{Deserialize, Serialize};
use std::fs::{self, File};
use std::io::{self, BufReader, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering::Relaxed;

// ============================== Types ==============================

#[derive(Debug, Clone, Serialize)]
pub struct Entry {
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub packed_size: Option<u64>,
    /// Secondes Unix.
    pub mtime: Option<i64>,
    pub encrypted: bool,
    pub crc32: Option<u32>,
    pub is_link: bool,
}

#[derive(Debug, Serialize)]
pub struct Listing {
    pub format: Format,
    pub entries: Vec<Entry>,
    pub total_size: u64,
    pub total_packed: Option<u64>,
    pub encrypted: bool,
    pub volumes: Vec<String>,
}

#[derive(Debug, Deserialize)]
pub struct ExtractOpts {
    pub dest: PathBuf,
    /// Chemins (fichiers ou dossiers) à extraire ; vide = tout.
    #[serde(default)]
    pub selection: Vec<String>,
    #[serde(default)]
    pub policy: ConflictPolicy,
    #[serde(default)]
    pub create_folder: bool,
    #[serde(skip)]
    pub password: Option<Secret>,
}

#[derive(Debug, Serialize)]
pub struct ExtractReport {
    pub dest: String,
    pub extracted: u64,
    pub skipped: Vec<String>,
}

#[derive(Debug, Deserialize)]
pub struct CreateOpts {
    pub sources: Vec<PathBuf>,
    pub output: PathBuf,
    pub format: Format,
    #[serde(default = "default_level")]
    pub level: u32,
    /// Taille des volumes en octets (archives fractionnées) ; absent = un seul fichier.
    #[serde(default)]
    pub volume_size: Option<u64>,
    #[serde(default)]
    pub verify: bool,
    #[serde(default)]
    pub policy: ConflictPolicy,
    #[serde(skip)]
    pub password: Option<Secret>,
}
fn default_level() -> u32 {
    5
}

#[derive(Debug, Serialize)]
pub struct CreateReport {
    pub files: Vec<String>,
    pub size: u64,
    pub verified: Option<bool>,
}

// ======================= Volumes (.001, .002…) =======================

/// Lecteur continu au-dessus de plusieurs volumes, avec `Seek`.
pub struct MultiReader {
    files: Vec<File>,
    starts: Vec<u64>,
    total: u64,
    pos: u64,
    cur: usize,
}

impl MultiReader {
    pub fn open(paths: &[PathBuf]) -> NfResult<Self> {
        let mut files = Vec::new();
        let mut starts = Vec::new();
        let mut total = 0;
        for p in paths {
            let f = File::open(p)?;
            starts.push(total);
            total += f.metadata()?.len();
            files.push(f);
        }
        Ok(MultiReader { files, starts, total, pos: 0, cur: 0 })
    }
    fn locate(&mut self) {
        let mut i = match self.starts.binary_search(&self.pos) {
            Ok(i) => i,
            Err(i) => i.saturating_sub(1),
        };
        // Saute les volumes vides.
        while i + 1 < self.starts.len() && self.starts[i + 1] <= self.pos {
            i += 1;
        }
        self.cur = i;
    }
}
impl Read for MultiReader {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        loop {
            if self.pos >= self.total || self.files.is_empty() {
                return Ok(0);
            }
            self.locate();
            let off = self.pos - self.starts[self.cur];
            let f = &mut self.files[self.cur];
            f.seek(SeekFrom::Start(off))?;
            let n = f.read(buf)?;
            if n == 0 {
                // Fin de ce volume : passer au suivant.
                if self.cur + 1 >= self.files.len() {
                    return Ok(0);
                }
                self.pos = self.starts[self.cur + 1];
                continue;
            }
            self.pos += n as u64;
            return Ok(n);
        }
    }
}
impl Seek for MultiReader {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let new = match to {
            SeekFrom::Start(p) => p as i128,
            SeekFrom::End(d) => self.total as i128 + d as i128,
            SeekFrom::Current(d) => self.pos as i128 + d as i128,
        };
        if new < 0 {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "seek négatif"));
        }
        self.pos = new as u64;
        Ok(self.pos)
    }
}

/// Liste les volumes d'une archive « nom.ext.001 » et détecte les trous.
pub fn collect_volumes(path: &Path) -> NfResult<Vec<PathBuf>> {
    let name = path.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
    let Some((base, num)) = name.rsplit_once('.') else {
        return Ok(vec![path.to_path_buf()]);
    };
    if num.len() != 3 || !num.chars().all(|c| c.is_ascii_digit()) {
        return Ok(vec![path.to_path_buf()]);
    }
    let dir = path.parent().unwrap_or(Path::new("."));
    let mut present: Vec<u32> = Vec::new();
    if let Ok(rd) = fs::read_dir(dir) {
        for e in rd.flatten() {
            let n = e.file_name().to_string_lossy().to_string();
            if let Some(rest) = n.strip_prefix(&format!("{base}.")) {
                if rest.len() == 3 {
                    if let Ok(v) = rest.parse::<u32>() {
                        present.push(v);
                    }
                }
            }
        }
    }
    present.sort_unstable();
    let max = *present.last().unwrap_or(&1);
    let mut vols = Vec::new();
    for i in 1..=max {
        let p = dir.join(format!("{base}.{i:03}"));
        if !p.exists() {
            return Err(NfError::MissingVolume(format!("{base}.{i:03}")));
        }
        vols.push(p);
    }
    Ok(vols)
}

/// Source lisible et positionnable (fichier unique ou volumes).
fn open_source(path: &Path) -> NfResult<(BufReader<MultiReader>, Vec<PathBuf>)> {
    let vols = collect_volumes(path)?;
    let r = MultiReader::open(&vols)?;
    Ok((BufReader::with_capacity(BUF_SIZE, r), vols))
}

fn vol_names(v: &[PathBuf]) -> Vec<String> {
    v.iter().map(|p| p.file_name().unwrap_or_default().to_string_lossy().to_string()).collect()
}

// ============================ Temps ============================

fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146097 + doe - 719468
}
fn civil_from_days(z: i64) -> (i64, u32, u32) {
    let z = z + 719468;
    let era = if z >= 0 { z } else { z - 146096 } / 146097;
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    (if m <= 2 { y + 1 } else { y }, m, d)
}
fn zip_time_to_unix(t: zip::DateTime) -> i64 {
    days_from_civil(t.year() as i64, t.month() as i64, t.day() as i64) * 86400
        + t.hour() as i64 * 3600
        + t.minute() as i64 * 60
        + t.second() as i64
}
fn unix_to_zip_time(secs: i64) -> Option<zip::DateTime> {
    let (y, m, d) = civil_from_days(secs.div_euclid(86400));
    let s = secs.rem_euclid(86400);
    zip::DateTime::from_date_and_time(y as u16, m as u8, d as u8, (s / 3600) as u8, ((s % 3600) / 60) as u8, (s % 60) as u8).ok()
}
fn nt_to_unix(t: sevenz_rust2::NtTime) -> i64 {
    let v: u64 = t.into();
    (v / 10_000_000) as i64 - 11_644_473_600
}
fn file_mtime(p: &Path) -> Option<i64> {
    fs::metadata(p).ok()?.modified().ok()?.duration_since(std::time::UNIX_EPOCH).ok().map(|d| d.as_secs() as i64)
}
fn set_mtime(p: &Path, secs: i64) {
    if secs <= 0 {
        return;
    }
    let t = std::time::UNIX_EPOCH + std::time::Duration::from_secs(secs as u64);
    let _ = File::options().write(true).open(p).and_then(|f| f.set_modified(t));
}

// ============================ Lister ============================

pub fn list(path: &Path, password: Option<&Secret>) -> NfResult<Listing> {
    let fmt = detect(path).ok_or_else(|| NfError::Unsupported("format inconnu".into()))?;
    let mut listing = match fmt {
        Format::Zip => list_zip(path, password)?,
        Format::SevenZ => list_7z(path, password)?,
        Format::Rar => list_rar(path, password)?,
        Format::Tar | Format::TarGz | Format::TarBz2 | Format::TarXz => list_tar(path, fmt)?,
        Format::Gz | Format::Bz2 | Format::Xz => list_single(path, fmt)?,
    };
    listing.total_size = listing.entries.iter().map(|e| e.size).sum();
    listing.encrypted |= listing.entries.iter().any(|e| e.encrypted);
    Ok(listing)
}

fn list_zip(path: &Path, _pw: Option<&Secret>) -> NfResult<Listing> {
    let (src, vols) = open_source(path)?;
    let mut za = zip::ZipArchive::new(src)?;
    let mut entries = Vec::with_capacity(za.len());
    let mut packed = 0;
    for i in 0..za.len() {
        // by_index_raw : pas de déchiffrement nécessaire pour lister.
        let f = za.by_index_raw(i)?;
        let name = String::from_utf8_lossy(f.name_raw()).replace('\\', "/");
        packed += f.compressed_size();
        entries.push(Entry {
            path: name.trim_end_matches('/').to_string(),
            is_dir: f.is_dir(),
            size: f.size(),
            packed_size: Some(f.compressed_size()),
            mtime: f.last_modified().map(zip_time_to_unix),
            encrypted: f.encrypted(),
            crc32: Some(f.crc32()),
            is_link: f.is_symlink(),
        });
    }
    Ok(Listing { format: Format::Zip, entries, total_size: 0, total_packed: Some(packed), encrypted: false, volumes: vol_names(&vols) })
}

fn sz_password(pw: Option<&Secret>) -> sevenz_rust2::Password {
    pw.map(|p| sevenz_rust2::Password::new(p.as_str())).unwrap_or_else(sevenz_rust2::Password::empty)
}

fn list_7z(path: &Path, pw: Option<&Secret>) -> NfResult<Listing> {
    let (mut src, vols) = open_source(path)?;
    let archive = sevenz_rust2::Archive::read(&mut src, &sz_password(pw))?;
    let packed: u64 = archive.pack_sizes().iter().sum();
    let mut entries = Vec::with_capacity(archive.files.len());
    for (i, f) in archive.files.iter().enumerate() {
        if f.is_anti_item {
            continue;
        }
        entries.push(Entry {
            path: f.name.replace('\\', "/"),
            is_dir: f.is_directory,
            size: f.size,
            packed_size: None,
            mtime: f.has_last_modified_date.then(|| nt_to_unix(f.last_modified_date)),
            encrypted: archive.is_file_encrypted(i),
            crc32: f.has_crc.then_some(f.crc as u32),
            is_link: false,
        });
    }
    Ok(Listing { format: Format::SevenZ, entries, total_size: 0, total_packed: Some(packed), encrypted: false, volumes: vol_names(&vols) })
}

fn tar_reader<'a>(path: &Path, fmt: Format, ctl: Option<&'a TaskCtl>) -> NfResult<Box<dyn Read + 'a>> {
    let f = File::open(path)?;
    let base: Box<dyn Read + 'a> = match ctl {
        // La progression d'une archive compressée suit les octets *lus* de la source.
        Some(c) => Box::new(ProgressReader { inner: BufReader::with_capacity(BUF_SIZE, f), ctl: c }),
        None => Box::new(BufReader::with_capacity(BUF_SIZE, f)),
    };
    Ok(match fmt {
        Format::Tar => base,
        Format::TarGz | Format::Gz => Box::new(flate2::read::MultiGzDecoder::new(base)),
        Format::TarBz2 | Format::Bz2 => Box::new(bzip2::read::MultiBzDecoder::new(base)),
        Format::TarXz | Format::Xz => Box::new(liblzma::read::XzDecoder::new_multi_decoder(base)),
        _ => return Err(NfError::Unsupported("flux".into())),
    })
}

fn tar_entry_meta<R: Read>(e: &tar::Entry<'_, R>) -> (String, bool, bool) {
    let name = String::from_utf8_lossy(&e.path_bytes()).replace('\\', "/");
    let t = e.header().entry_type();
    (name.trim_end_matches('/').to_string(), t.is_dir(), t.is_symlink() || t.is_hard_link())
}

fn list_tar(path: &Path, fmt: Format) -> NfResult<Listing> {
    let mut ar = tar::Archive::new(tar_reader(path, fmt, None)?);
    let mut entries = Vec::new();
    for e in ar.entries()? {
        let e = e.map_err(|e| NfError::Corrupt(e.to_string()))?;
        let (name, is_dir, is_link) = tar_entry_meta(&e);
        if name.is_empty() {
            continue;
        }
        let t = e.header().entry_type();
        if !(t.is_file() || t.is_dir() || is_link || t == tar::EntryType::Continuous) {
            continue; // en-têtes PAX / GNU longnames déjà résolus
        }
        entries.push(Entry {
            path: name,
            is_dir,
            size: e.header().size().unwrap_or(0),
            packed_size: None,
            mtime: e.header().mtime().ok().map(|m| m as i64),
            encrypted: false,
            crc32: None,
            is_link,
        });
    }
    let packed = (fmt != Format::Tar).then(|| fs::metadata(path).map(|m| m.len()).unwrap_or(0));
    Ok(Listing { format: fmt, entries, total_size: 0, total_packed: packed, encrypted: false, volumes: vec![] })
}

fn single_name(path: &Path) -> String {
    let n = path.file_name().unwrap_or_default().to_string_lossy().to_string();
    for ext in [".gz", ".bz2", ".xz", ".GZ", ".BZ2", ".XZ"] {
        if let Some(s) = n.strip_suffix(ext) {
            if !s.is_empty() {
                return s.to_string();
            }
        }
    }
    format!("{n}.out")
}

fn list_single(path: &Path, fmt: Format) -> NfResult<Listing> {
    let packed = fs::metadata(path)?.len();
    // Taille réelle inconnue sans décompresser ; le format gzip stocke ISIZE (mod 2^32).
    let mut size = 0;
    if fmt == Format::Gz && packed >= 18 {
        let mut f = File::open(path)?;
        f.seek(SeekFrom::End(-4))?;
        let mut b = [0u8; 4];
        f.read_exact(&mut b)?;
        size = u32::from_le_bytes(b) as u64;
    }
    Ok(Listing {
        format: fmt,
        entries: vec![Entry { path: single_name(path), is_dir: false, size, packed_size: Some(packed), mtime: file_mtime(path), encrypted: false, crc32: None, is_link: false }],
        total_size: 0,
        total_packed: Some(packed),
        encrypted: false,
        volumes: vec![],
    })
}

#[cfg(feature = "rar")]
fn rar_err(e: unrar::error::UnrarError) -> NfError {
    use unrar::error::Code;
    match e.code {
        Code::MissingPassword => NfError::PasswordRequired,
        Code::BadPassword => NfError::WrongPassword,
        Code::EOpen => NfError::MissingVolume("volume RAR suivant introuvable".into()),
        Code::BadData | Code::BadArchive | Code::EndArchive => NfError::Corrupt(format!("{e}")),
        Code::UnknownFormat => NfError::Unsupported("RAR".into()),
        Code::ECreate | Code::EWrite => NfError::Io(format!("{e}")),
        _ => NfError::Corrupt(format!("{e}")),
    }
}

#[cfg(feature = "rar")]
fn rar_archive<'a>(path: &'a Path, pw: Option<&'a Secret>) -> unrar::Archive<'a> {
    match pw {
        Some(p) => unrar::Archive::with_password(path, p.as_bytes()),
        None => unrar::Archive::new(path),
    }
}

#[cfg(feature = "rar")]
fn list_rar(path: &Path, pw: Option<&Secret>) -> NfResult<Listing> {
    let ar = rar_archive(path, pw).open_for_listing().map_err(rar_err)?;
    let mut entries = Vec::new();
    for h in ar {
        let h = h.map_err(rar_err)?;
        entries.push(Entry {
            path: h.filename.to_string_lossy().replace('\\', "/"),
            is_dir: h.is_directory(),
            size: h.unpacked_size,
            packed_size: None,
            mtime: None,
            encrypted: h.is_encrypted(),
            crc32: Some(h.file_crc),
            is_link: false,
        });
    }
    Ok(Listing { format: Format::Rar, entries, total_size: 0, total_packed: fs::metadata(path).ok().map(|m| m.len()), encrypted: false, volumes: vec![] })
}
#[cfg(not(feature = "rar"))]
fn list_rar(_: &Path, _: Option<&Secret>) -> NfResult<Listing> {
    Err(NfError::Unsupported("RAR (module non inclus dans cette version)".into()))
}

// ============================ Extraire ============================

fn selected(sel: &[String], path: &str) -> bool {
    sel.is_empty()
        || sel.iter().any(|s| {
            let s = s.trim_end_matches('/');
            path == s || path.starts_with(&format!("{s}/"))
        })
}

/// Racine d'extraction (avec dossier au nom de l'archive si demandé).
fn extraction_root(archive: &Path, opts: &ExtractOpts) -> NfResult<PathBuf> {
    fs::create_dir_all(&opts.dest)?;
    if !opts.create_folder {
        return Ok(opts.dest.clone());
    }
    let mut name = strip_volume_suffix(&archive.file_name().unwrap_or_default().to_string_lossy());
    for ext in [".tar.gz", ".tar.bz2", ".tar.xz", ".tgz", ".tbz2", ".txz", ".zip", ".7z", ".rar", ".tar", ".gz", ".bz2", ".xz"] {
        if name.to_lowercase().ends_with(ext) && name.len() > ext.len() {
            name.truncate(name.len() - ext.len());
            break;
        }
    }
    let root = resolve_conflict(&opts.dest.join(&name), ConflictPolicy::Rename).unwrap();
    fs::create_dir_all(&root)?;
    Ok(root)
}

/// Résultat de l'écriture d'une entrée.
enum Wrote {
    Done,
    Skipped,
}

fn write_entry(root: &Path, raw: &str, is_dir: bool, reader: &mut dyn Read, mtime: Option<i64>, policy: ConflictPolicy, ctl: &TaskCtl, count: bool) -> NfResult<Wrote> {
    let rel = sanitize_entry_name(raw)?;
    let target = safe_join(root, &rel)?;
    ctl.set_current(raw);
    if is_dir {
        fs::create_dir_all(&target)?;
        return Ok(Wrote::Done);
    }
    let Some(target) = resolve_conflict(&target, policy) else {
        return Ok(Wrote::Skipped);
    };
    let mut out = AtomicFile::create(&target)?;
    copy_stream_opts(reader, out.writer(), ctl, count)?;
    out.commit()?;
    if let Some(t) = mtime {
        set_mtime(&target, t);
    }
    Ok(Wrote::Done)
}

/// Gère une erreur d'entrée : fatale (annulation, espace, mot de passe) ou
/// consignée dans le rapport puis on continue.
fn entry_error(ctl: &TaskCtl, name: &str, e: NfError) -> NfResult<()> {
    match e {
        NfError::Cancelled | NfError::NoSpace | NfError::WrongPassword | NfError::PasswordRequired => Err(e),
        other => {
            ctl.fail(name, &other);
            Ok(())
        }
    }
}

pub fn extract(path: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<ExtractReport> {
    let fmt = detect(path).ok_or_else(|| NfError::Unsupported("format inconnu".into()))?;
    let root = extraction_root(path, opts)?;
    let res = match fmt {
        Format::Zip => extract_zip(path, &root, opts, ctl),
        Format::SevenZ => extract_7z(path, &root, opts, ctl),
        Format::Rar => extract_rar(path, &root, opts, ctl),
        Format::Tar | Format::TarGz | Format::TarBz2 | Format::TarXz => extract_tar(path, fmt, &root, opts, ctl),
        Format::Gz | Format::Bz2 | Format::Xz => extract_single(path, fmt, &root, opts, ctl),
    };
    // Dossier créé pour rien (erreur / annulation) : on le retire s'il est vide.
    if res.is_err() && opts.create_folder {
        let _ = fs::remove_dir(&root);
    }
    res?;
    Ok(ExtractReport { dest: root.display().to_string(), extracted: ctl.items_done.load(Relaxed), skipped: ctl.skipped() })
}

fn extract_zip(path: &Path, root: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<()> {
    let (src, _) = open_source(path)?;
    let mut za = zip::ZipArchive::new(src)?;
    // Total pour la progression.
    let mut idx = Vec::new();
    for i in 0..za.len() {
        let f = za.by_index_raw(i)?;
        let name = String::from_utf8_lossy(f.name_raw()).replace('\\', "/");
        if selected(&opts.selection, name.trim_end_matches('/')) {
            ctl.add_total(f.size(), 1);
            idx.push(i);
        }
    }
    for i in idx {
        ctl.check()?;
        let mut f = match &opts.password {
            Some(pw) => za.by_index_decrypt(i, pw.as_bytes()),
            None => za.by_index(i),
        }?;
        let name = String::from_utf8_lossy(f.name_raw()).replace('\\', "/");
        if f.is_symlink() {
            ctl.skip(&name);
            continue;
        }
        let is_dir = f.is_dir();
        let mtime = f.last_modified().map(zip_time_to_unix);
        let size = f.size();
        let before = ctl.bytes_done.load(Relaxed);
        match write_entry(root, &name, is_dir, &mut f, mtime, opts.policy, ctl, true) {
            Ok(Wrote::Done) => ctl.item_done(),
            Ok(Wrote::Skipped) => {
                ctl.skip(&name);
                ctl.bytes_done.fetch_add(size, Relaxed);
            }
            Err(e) => {
                // Le CRC/HMAC est vérifié en fin de lecture : erreur → fichier jeté.
                let e = match e {
                    NfError::Corrupt(m) if opts.password.is_some() && ctl.bytes_done.load(Relaxed) == before => {
                        let _ = m;
                        NfError::WrongPassword
                    }
                    other => other,
                };
                entry_error(ctl, &name, e)?;
            }
        }
    }
    Ok(())
}

fn extract_7z(path: &Path, root: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<()> {
    let (src, _) = open_source(path)?;
    let pw = sz_password(opts.password.as_ref());
    let mut reader = sevenz_rust2::ArchiveReader::new(src, pw)?;
    let threads = std::thread::available_parallelism().map(|n| n.get() as u32).unwrap_or(2).min(4);
    reader.set_thread_count(threads);
    for f in &reader.archive().files {
        if selected(&opts.selection, &f.name.replace('\\', "/")) {
            ctl.add_total(f.size, 1);
        }
    }
    let mut fatal: Option<NfError> = None;
    let r = reader.for_each_entries_with_decision(|entry, data| {
        use sevenz_rust2::EntryDecision;
        let name = entry.name.replace('\\', "/");
        if entry.is_anti_item || !selected(&opts.selection, &name) {
            return Ok(EntryDecision::Continue);
        }
        if ctl.check().is_err() {
            fatal = Some(NfError::Cancelled);
            return Ok(EntryDecision::Stop);
        }
        let mtime = entry.has_last_modified_date.then(|| nt_to_unix(entry.last_modified_date));
        match write_entry(root, &name, entry.is_directory, data, mtime, opts.policy, ctl, true) {
            Ok(Wrote::Done) => ctl.item_done(),
            Ok(Wrote::Skipped) => {
                ctl.skip(&name);
                ctl.bytes_done.fetch_add(entry.size, Relaxed);
            }
            Err(e) => {
                if let Err(e) = entry_error(ctl, &name, e) {
                    fatal = Some(e);
                    return Ok(EntryDecision::Stop);
                }
            }
        }
        Ok(EntryDecision::Continue)
    });
    if let Some(e) = fatal {
        return Err(e);
    }
    r.map_err(NfError::from)
}

fn extract_tar(path: &Path, fmt: Format, root: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<()> {
    // Progression basée sur la taille de l'archive source (flux compressé).
    ctl.add_total(fs::metadata(path)?.len(), 0);
    let mut ar = tar::Archive::new(tar_reader(path, fmt, Some(ctl))?);
    for e in ar.entries()? {
        ctl.check()?;
        let mut e = match e {
            Ok(e) => e,
            Err(err) => {
                let nf: NfError = err.into();
                if matches!(nf, NfError::Cancelled) {
                    return Err(nf);
                }
                return Err(NfError::Corrupt(nf.to_string()));
            }
        };
        let (name, is_dir, is_link) = tar_entry_meta(&e);
        if name.is_empty() || !selected(&opts.selection, &name) {
            continue;
        }
        ctl.items_total.fetch_add(1, Relaxed);
        let t = e.header().entry_type();
        if is_link || !(t.is_file() || t.is_dir() || t == tar::EntryType::Continuous) {
            ctl.skip(&name);
            continue;
        }
        let mtime = e.header().mtime().ok().map(|m| m as i64);
        match write_entry(root, &name, is_dir, &mut e, mtime, opts.policy, ctl, false) {
            Ok(Wrote::Done) => ctl.item_done(),
            Ok(Wrote::Skipped) => ctl.skip(&name),
            Err(err) => entry_error(ctl, &name, err)?,
        }
    }
    // Fin du flux compressé : vérifie le CRC final (sinon la corruption passerait inaperçue).
    io::copy(&mut ar.into_inner(), &mut io::sink()).map_err(|e| NfError::Corrupt(format!("contrôle d'intégrité final : {e}")))?;
    let total = ctl.bytes_total.load(Relaxed);
    ctl.bytes_done.store(total, Relaxed);
    Ok(())
}


fn extract_single(path: &Path, fmt: Format, root: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<()> {
    ctl.add_total(fs::metadata(path)?.len(), 1);
    let name = single_name(path);
    let mut r = tar_reader(path, fmt, Some(ctl))?;
    match write_entry(root, &name, false, &mut r, file_mtime(path), opts.policy, ctl, false)? {
        Wrote::Done => ctl.item_done(),
        Wrote::Skipped => ctl.skip(&name),
    }
    Ok(())
}

#[cfg(feature = "rar")]
fn extract_rar(path: &Path, root: &Path, opts: &ExtractOpts, ctl: &TaskCtl) -> NfResult<()> {
    // Passe 1 : totaux.
    for h in rar_archive(path, opts.password.as_ref()).open_for_listing().map_err(rar_err)? {
        let h = h.map_err(rar_err)?;
        let n = h.filename.to_string_lossy().replace('\\', "/");
        if selected(&opts.selection, &n) {
            ctl.add_total(h.unpacked_size, 1);
        }
    }
    let mut ar = rar_archive(path, opts.password.as_ref()).open_for_processing().map_err(rar_err)?;
    loop {
        ctl.check()?;
        let Some(h) = ar.read_header().map_err(rar_err)? else { break };
        let e = h.entry();
        let name = e.filename.to_string_lossy().replace('\\', "/");
        let size = e.unpacked_size;
        if !selected(&opts.selection, &name) {
            ar = h.skip().map_err(rar_err)?;
            continue;
        }
        let prepared = sanitize_entry_name(&name).and_then(|rel| safe_join(root, &rel));
        let target = match prepared {
            Ok(t) => t,
            Err(err) => {
                ctl.fail(&name, &err);
                ar = h.skip().map_err(rar_err)?;
                continue;
            }
        };
        ctl.set_current(&name);
        if e.is_directory() {
            fs::create_dir_all(&target)?;
            ctl.item_done();
            ar = h.skip().map_err(rar_err)?;
            continue;
        }
        let Some(target) = resolve_conflict(&target, opts.policy) else {
            ctl.skip(&name);
            ctl.bytes_done.fetch_add(size, Relaxed);
            ar = h.skip().map_err(rar_err)?;
            continue;
        };
        if let Some(p) = target.parent() {
            fs::create_dir_all(p)?;
        }
        // unrar écrit lui-même : on cible un temporaire puis on renomme.
        let fname = target.file_name().unwrap_or_default().to_string_lossy().to_string();
        let tmp = target.with_file_name(format!(".{fname}{}", crate::filesystem::PART_SUFFIX));
        match h.extract_to(&tmp) {
            Ok(next) => {
                fs::rename(&tmp, &target)?;
                ctl.bytes_done.fetch_add(size, Relaxed);
                ctl.item_done();
                ar = next;
            }
            Err(err) => {
                let _ = fs::remove_file(&tmp);
                return Err(rar_err(err));
            }
        }
    }
    Ok(())
}
#[cfg(not(feature = "rar"))]
fn extract_rar(_: &Path, _: &Path, _: &ExtractOpts, _: &TaskCtl) -> NfResult<()> {
    Err(NfError::Unsupported("RAR".into()))
}

/// Vérifie l'intégrité en décompressant tout vers un puits (aucune écriture disque).
pub fn test(path: &Path, password: Option<&Secret>, ctl: &TaskCtl) -> NfResult<()> {
    let fmt = detect(path).ok_or_else(|| NfError::Unsupported("format inconnu".into()))?;
    let mut sink = io::sink();
    match fmt {
        Format::Zip => {
            let (src, _) = open_source(path)?;
            let mut za = zip::ZipArchive::new(src)?;
            for i in 0..za.len() {
                ctl.add_total(za.by_index_raw(i)?.size(), 1);
            }
            for i in 0..za.len() {
                let mut f = match password {
                    Some(p) => za.by_index_decrypt(i, p.as_bytes()),
                    None => za.by_index(i),
                }?;
                ctl.set_current(&String::from_utf8_lossy(f.name_raw()));
                copy_stream(&mut f, &mut sink, ctl)?;
                ctl.item_done();
            }
        }
        Format::SevenZ => {
            let (src, _) = open_source(path)?;
            let mut r = sevenz_rust2::ArchiveReader::new(src, sz_password(password))?;
            for f in &r.archive().files {
                ctl.add_total(f.size, 1);
            }
            let mut fatal = None;
            r.for_each_entries(|e, d| {
                ctl.set_current(&e.name);
                if let Err(err) = copy_stream(d, &mut io::sink(), ctl) {
                    fatal = Some(err);
                    return Ok(false);
                }
                ctl.item_done();
                Ok(true)
            })?;
            if let Some(e) = fatal {
                return Err(e);
            }
        }
        #[cfg(feature = "rar")]
        Format::Rar => {
            let mut ar = unrar_open_test(path, password)?;
            loop {
                ctl.check()?;
                let Some(h) = ar.read_header().map_err(rar_err)? else { break };
                ctl.set_current(&h.entry().filename.to_string_lossy());
                ar = h.test().map_err(rar_err)?;
                ctl.item_done();
            }
        }
        Format::Tar | Format::TarGz | Format::TarBz2 | Format::TarXz | Format::Gz | Format::Bz2 | Format::Xz => {
            ctl.add_total(fs::metadata(path)?.len(), 1);
            let mut r = tar_reader(path, fmt, Some(ctl))?;
            if matches!(fmt, Format::Gz | Format::Bz2 | Format::Xz) {
                io::copy(&mut r, &mut sink).map_err(NfError::from)?;
            } else {
                let mut ar = tar::Archive::new(r);
                for e in ar.entries()? {
                    let mut e = e.map_err(|e| NfError::Corrupt(e.to_string()))?;
                    io::copy(&mut e, &mut sink).map_err(|e| NfError::Corrupt(e.to_string()))?;
                }
                // Lire la fin du flux compressé : le contrôle CRC final doit passer.
                io::copy(&mut ar.into_inner(), &mut sink).map_err(|e| NfError::Corrupt(e.to_string()))?;
            }
            ctl.item_done();
        }
        #[allow(unreachable_patterns)]
        _ => return Err(NfError::Unsupported(format!("{fmt:?}"))),
    }
    Ok(())
}
#[cfg(feature = "rar")]
fn unrar_open_test<'a>(path: &'a Path, pw: Option<&'a Secret>) -> NfResult<unrar::OpenArchive<unrar::Process, unrar::CursorBeforeHeader>> {
    rar_archive(path, pw).open_for_processing().map_err(rar_err)
}

// ============================ Créer ============================

/// Parcourt les sources : (chemin disque, nom dans l'archive, est_dossier).
fn walk_sources(sources: &[PathBuf], ctl: &TaskCtl) -> NfResult<Vec<(PathBuf, String, bool)>> {
    fn rec(p: &Path, name: String, out: &mut Vec<(PathBuf, String, bool)>, ctl: &TaskCtl) -> NfResult<()> {
        ctl.check()?;
        let md = fs::symlink_metadata(p)?;
        if md.file_type().is_symlink() {
            ctl.skip(&p.display().to_string());
            return Ok(());
        }
        if md.is_dir() {
            out.push((p.to_path_buf(), name.clone(), true));
            let mut children: Vec<_> = fs::read_dir(p)?.flatten().collect();
            children.sort_by_key(|e| e.file_name());
            for c in children {
                rec(&c.path(), format!("{name}/{}", c.file_name().to_string_lossy()), out, ctl)?;
            }
        } else {
            ctl.add_total(md.len(), 1);
            out.push((p.to_path_buf(), name, false));
        }
        Ok(())
    }
    let mut out = Vec::new();
    for s in sources {
        let n = s.file_name().ok_or_else(|| NfError::Invalid("source sans nom".into()))?.to_string_lossy().to_string();
        rec(s, n, &mut out, ctl)?;
    }
    Ok(out)
}

pub fn create(opts: &CreateOpts, ctl: &TaskCtl) -> NfResult<CreateReport> {
    if !opts.format.can_create() {
        return Err(NfError::Unsupported("création RAR non prise en charge".into()));
    }
    if opts.password.is_some() && !opts.format.supports_password() {
        return Err(NfError::Unsupported("ce format ne gère pas les mots de passe".into()));
    }
    if opts.sources.is_empty() {
        return Err(NfError::Invalid("aucune source".into()));
    }
    let out_dir = opts.output.parent().unwrap_or(Path::new("."));
    for s in &opts.sources {
        if fs::canonicalize(s).ok() == fs::canonicalize(&opts.output).ok() {
            return Err(NfError::Invalid("l'archive ne peut pas se contenir elle-même".into()));
        }
    }
    let _ = out_dir;
    let target = resolve_conflict(&opts.output, opts.policy).ok_or_else(|| NfError::Invalid("une archive porte déjà ce nom".into()))?;
    let items = walk_sources(&opts.sources, ctl)?;
    let level = clamp_level(opts.level);
    let mut af = AtomicFile::create(&target)?;
    match opts.format {
        Format::Zip => create_zip(af.writer(), &items, level, opts.password.as_ref(), ctl)?,
        Format::SevenZ => create_7z(af.writer(), &items, level, opts.password.as_ref(), ctl)?,
        Format::Tar => create_tar(af.writer(), &items, ctl)?,
        Format::TarGz => {
            let mut enc = flate2::write::GzEncoder::new(af.writer(), flate2::Compression::new(level));
            create_tar(&mut enc, &items, ctl)?;
            enc.finish()?;
        }
        Format::TarBz2 => {
            let mut enc = bzip2::write::BzEncoder::new(af.writer(), bzip2::Compression::new(level.max(1)));
            create_tar(&mut enc, &items, ctl)?;
            enc.finish()?;
        }
        Format::TarXz => {
            let mut enc = xz_encoder(af.writer(), level)?;
            create_tar(&mut enc, &items, ctl)?;
            enc.finish()?;
        }
        Format::Gz | Format::Bz2 | Format::Xz => {
            let files: Vec<_> = items.iter().filter(|i| !i.2).collect();
            if files.len() != 1 || items.len() != 1 {
                return Err(NfError::Invalid("GZIP/BZIP2/XZ compressent un seul fichier ; utilisez TAR.* pour plusieurs".into()));
            }
            let mut src = File::open(&files[0].0)?;
            let w = af.writer();
            match opts.format {
                Format::Gz => {
                    let mut e = flate2::write::GzEncoder::new(w, flate2::Compression::new(level));
                    copy_stream(&mut src, &mut e, ctl)?;
                    e.finish()?;
                }
                Format::Bz2 => {
                    let mut e = bzip2::write::BzEncoder::new(w, bzip2::Compression::new(level.max(1)));
                    copy_stream(&mut src, &mut e, ctl)?;
                    e.finish()?;
                }
                _ => {
                    let mut e = xz_encoder(w, level)?;
                    copy_stream(&mut src, &mut e, ctl)?;
                    e.finish()?;
                }
            }
            ctl.item_done();
        }
        Format::Rar => unreachable!(),
    }
    ctl.set_current("Finalisation");
    let final_path = af.commit()?;
    let size = fs::metadata(&final_path)?.len();

    let verified = if opts.verify {
        ctl.set_current("Vérification");
        let vctl = TaskCtl::new();
        let ok = test(&final_path, opts.password.as_ref(), &vctl).is_ok();
        if !ok {
            let _ = fs::remove_file(&final_path);
            return Err(NfError::Corrupt("la vérification après création a échoué ; archive supprimée".into()));
        }
        Some(true)
    } else {
        None
    };

    let files = match opts.volume_size {
        Some(vs) if vs > 0 && size > vs => split_into_volumes(&final_path, vs, ctl)?,
        _ => vec![final_path.display().to_string()],
    };
    Ok(CreateReport { files, size, verified })
}

fn xz_encoder<W: Write>(w: W, level: u32) -> NfResult<liblzma::write::XzEncoder<W>> {
    let threads = std::thread::available_parallelism().map(|n| n.get() as u32).unwrap_or(1).min(4);
    let stream = liblzma::stream::MtStreamBuilder::new()
        .threads(threads)
        .preset(level)
        .check(liblzma::stream::Check::Crc64)
        .encoder()
        .map_err(|e| NfError::Io(e.to_string()))?;
    Ok(liblzma::write::XzEncoder::new_stream(w, stream))
}

fn create_zip<W: Write + Seek>(w: W, items: &[(PathBuf, String, bool)], level: u32, pw: Option<&Secret>, ctl: &TaskCtl) -> NfResult<()> {
    let mut zw = zip::ZipWriter::new(w);
    for (path, name, is_dir) in items {
        ctl.check()?;
        ctl.set_current(name);
        let mut o = zip::write::SimpleFileOptions::default().unix_permissions(if *is_dir { 0o755 } else { 0o644 });
        if let Some(t) = file_mtime(path).and_then(unix_to_zip_time) {
            o = o.last_modified_time(t);
        }
        if *is_dir {
            zw.add_directory(format!("{name}/"), o)?;
            continue;
        }
        let len = fs::metadata(path)?.len();
        o = if level == 0 {
            o.compression_method(zip::CompressionMethod::Stored)
        } else {
            o.compression_method(zip::CompressionMethod::Deflated).compression_level(Some(level as i64))
        };
        o = o.large_file(len >= 0xFFFF_FFFF);
        let o = match pw {
            Some(p) => o.with_aes_encryption(zip::AesMode::Aes256, p.as_str()),
            None => o,
        };
        zw.start_file(name.as_str(), o)?;
        let mut f = File::open(path)?;
        copy_stream(&mut f, &mut zw, ctl)?;
        ctl.item_done();
    }
    zw.finish()?;
    Ok(())
}

fn create_7z<W: Write + Seek>(w: W, items: &[(PathBuf, String, bool)], level: u32, pw: Option<&Secret>, ctl: &TaskCtl) -> NfResult<()> {
    use sevenz_rust2::{encoder_options::*, ArchiveEntry, ArchiveWriter, EncoderConfiguration, EncoderMethod};
    let mut sz = ArchiveWriter::new(w)?;
    let threads = std::thread::available_parallelism().map(|n| n.get() as u32).unwrap_or(1).min(4);
    let comp: EncoderConfiguration = if level == 0 {
        EncoderMethod::COPY.into()
    } else {
        Lzma2Options::from_level_mt(level, threads, 1 << 22).into()
    };
    let mut methods = Vec::new();
    if let Some(p) = pw {
        methods.push(AesEncoderOptions::new(sevenz_rust2::Password::new(p.as_str())).into());
        sz.set_encrypt_header(true);
    }
    methods.push(comp);
    sz.set_content_methods(methods);
    for (path, name, is_dir) in items {
        ctl.check()?;
        ctl.set_current(name);
        let entry = ArchiveEntry::from_path(path, name.clone());
        if *is_dir {
            sz.push_archive_entry::<File>(entry, None)?;
        } else {
            let r = ProgressReader { inner: BufReader::with_capacity(BUF_SIZE, File::open(path)?), ctl };
            sz.push_archive_entry(entry, Some(r)).map_err(|e| {
                if ctl.is_cancelled() {
                    NfError::Cancelled
                } else {
                    NfError::from(e)
                }
            })?;
            ctl.item_done();
        }
    }
    sz.finish()?;
    Ok(())
}

fn create_tar<W: Write>(w: W, items: &[(PathBuf, String, bool)], ctl: &TaskCtl) -> NfResult<()> {
    let mut b = tar::Builder::new(w);
    b.follow_symlinks(false);
    for (path, name, is_dir) in items {
        ctl.check()?;
        ctl.set_current(name);
        let md = fs::metadata(path)?;
        let mut h = tar::Header::new_gnu();
        h.set_metadata_in_mode(&md, tar::HeaderMode::Deterministic);
        h.set_mtime(file_mtime(path).unwrap_or(0).max(0) as u64);
        if *is_dir {
            h.set_entry_type(tar::EntryType::Directory);
            h.set_size(0);
            b.append_data(&mut h, format!("{name}/"), io::empty())?;
        } else {
            h.set_size(md.len());
            let r = ProgressReader { inner: BufReader::with_capacity(BUF_SIZE, File::open(path)?), ctl };
            b.append_data(&mut h, name, r).map_err(NfError::from)?;
            ctl.item_done();
        }
    }
    b.into_inner()?.flush()?;
    Ok(())
}

/// Découpe une archive en volumes « nom.001, nom.002… » (compatibles 7-Zip).
pub fn split_into_volumes(path: &Path, vol: u64, ctl: &TaskCtl) -> NfResult<Vec<String>> {
    let mut src = File::open(path)?;
    let total = src.metadata()?.len();
    let mut out = Vec::new();
    let mut i = 1;
    let mut left = total;
    let base = path.file_name().unwrap_or_default().to_string_lossy().to_string();
    while left > 0 {
        ctl.check()?;
        let vp = path.with_file_name(format!("{base}.{i:03}"));
        let mut af = AtomicFile::create(&vp)?;
        let n = left.min(vol);
        let mut take = (&mut src).take(n);
        io::copy(&mut take, af.writer())?;
        af.commit()?;
        out.push(vp.display().to_string());
        left -= n;
        i += 1;
    }
    fs::remove_file(path)?;
    Ok(out)
}

/// Ajoute des éléments à un ZIP existant (sur une copie, puis remplacement atomique).
pub fn zip_add(archive: &Path, sources: &[PathBuf], level: u32, pw: Option<&Secret>, ctl: &TaskCtl) -> NfResult<()> {
    if detect(archive) != Some(Format::Zip) {
        return Err(NfError::Unsupported("ajout possible uniquement dans un ZIP".into()));
    }
    let items = walk_sources(sources, ctl)?;
    let mut af = AtomicFile::create(archive)?;
    io::copy(&mut File::open(archive)?, af.writer())?;
    af.writer().flush()?;
    {
        let f = File::options().read(true).write(true).open(af.tmp_path())?;
        let mut zw = zip::ZipWriter::new_append(f)?;
        for (path, name, is_dir) in &items {
            ctl.check()?;
            let o = zip::write::SimpleFileOptions::default()
                .compression_method(if level == 0 { zip::CompressionMethod::Stored } else { zip::CompressionMethod::Deflated })
                .compression_level((level > 0).then_some(level as i64));
            if *is_dir {
                zw.add_directory(format!("{name}/"), o)?;
                continue;
            }
            let o = match pw {
                Some(p) => o.with_aes_encryption(zip::AesMode::Aes256, p.as_str()),
                None => o,
            };
            zw.start_file(name.as_str(), o)?;
            copy_stream(&mut File::open(path)?, &mut zw, ctl)?;
            ctl.item_done();
        }
        zw.finish()?;
    }
    // Le writer interne a écrit le contenu initial ; on le vide sans réécrire.
    commit_external(af)?;
    Ok(())
}

fn commit_external(af: AtomicFile) -> NfResult<()> {
    af.commit().map(|_| ())
}

/// Lit une entrée de petite taille (aperçu texte/image) sans extraction disque.
pub fn read_entry(path: &Path, entry: &str, password: Option<&Secret>, max: u64) -> NfResult<Vec<u8>> {
    let fmt = detect(path).ok_or_else(|| NfError::Unsupported("format inconnu".into()))?;
    let mut out = Vec::new();
    match fmt {
        Format::Zip => {
            let (src, _) = open_source(path)?;
            let mut za = zip::ZipArchive::new(src)?;
            let idx = (0..za.len())
                .find(|&i| za.by_index_raw(i).map(|f| String::from_utf8_lossy(f.name_raw()).replace('\\', "/") == entry).unwrap_or(false))
                .ok_or_else(|| NfError::NotFound(entry.into()))?;
            let f = match password {
                Some(p) => za.by_index_decrypt(idx, p.as_bytes()),
                None => za.by_index(idx),
            }?;
            f.take(max).read_to_end(&mut out)?;
        }
        Format::SevenZ => {
            let (src, _) = open_source(path)?;
            let mut r = sevenz_rust2::ArchiveReader::new(src, sz_password(password))?;
            let mut found = false;
            r.for_each_entries_with_decision(|e, d| {
                if e.name.replace('\\', "/") == entry {
                    found = true;
                    let _ = d.take(max).read_to_end(&mut out);
                    return Ok(sevenz_rust2::EntryDecision::Stop);
                }
                Ok(sevenz_rust2::EntryDecision::Continue)
            })?;
            if !found {
                return Err(NfError::NotFound(entry.into()));
            }
        }
        Format::Tar | Format::TarGz | Format::TarBz2 | Format::TarXz => {
            let mut ar = tar::Archive::new(tar_reader(path, fmt, None)?);
            for e in ar.entries()? {
                let e = e.map_err(|e| NfError::Corrupt(e.to_string()))?;
                if tar_entry_meta(&e).0 == entry {
                    e.take(max).read_to_end(&mut out)?;
                    return Ok(out);
                }
            }
            return Err(NfError::NotFound(entry.into()));
        }
        _ => return Err(NfError::Unsupported("aperçu non disponible pour ce format".into())),
    }
    Ok(out)
}
