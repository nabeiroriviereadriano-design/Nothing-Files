//! Module `filesystem` : chemins sûrs, écriture atomique, conflits,
//! copie / déplacement / suppression récursifs avec progression.

use crate::error::{NfError, NfResult};
use crate::task_engine::{copy_stream, TaskCtl};
use serde::Deserialize;
use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Write};
use std::path::{Component, Path, PathBuf};

pub const PART_SUFFIX: &str = ".nfpart";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum ConflictPolicy {
    Overwrite,
    #[default]
    Rename,
    Skip,
}

/// Transforme un nom d'entrée d'archive (non fiable) en chemin relatif sûr.
/// Refuse : chemins absolus, `..`, lettres de lecteur, octets NUL, noms vides.
pub fn sanitize_entry_name(raw: &str) -> NfResult<PathBuf> {
    if raw.contains('\0') {
        return Err(NfError::UnsafePath(raw.to_string()));
    }
    let normalized = raw.replace('\\', "/");
    if normalized.starts_with('/') {
        return Err(NfError::UnsafePath(raw.to_string()));
    }
    let mut out = PathBuf::new();
    for (i, part) in normalized.split('/').enumerate() {
        match part {
            "" | "." => continue,
            ".." => return Err(NfError::UnsafePath(raw.to_string())),
            p => {
                // "C:" en tête = chemin Windows absolu
                if i == 0 && p.len() == 2 && p.ends_with(':') {
                    return Err(NfError::UnsafePath(raw.to_string()));
                }
                out.push(p);
            }
        }
    }
    // Double vérification composant par composant.
    if out.as_os_str().is_empty() || out.components().any(|c| !matches!(c, Component::Normal(_))) {
        return Err(NfError::UnsafePath(raw.to_string()));
    }
    Ok(out)
}

/// Joint `rel` à `root` et vérifie que le résultat reste sous `root`
/// (y compris après résolution des liens symboliques déjà présents).
pub fn safe_join(root: &Path, rel: &Path) -> NfResult<PathBuf> {
    let joined = root.join(rel);
    let canon_root = fs::canonicalize(root).unwrap_or_else(|_| root.to_path_buf());
    // On canonicalise le parent existant le plus proche.
    let mut probe = joined.parent().map(Path::to_path_buf);
    while let Some(p) = probe {
        if p.exists() {
            let c = fs::canonicalize(&p)?;
            if !c.starts_with(&canon_root) {
                return Err(NfError::UnsafePath(rel.display().to_string()));
            }
            break;
        }
        probe = p.parent().map(Path::to_path_buf);
    }
    // Un lien symbolique existant à la cible ne doit jamais être suivi.
    if let Ok(md) = fs::symlink_metadata(&joined) {
        if md.file_type().is_symlink() {
            return Err(NfError::UnsafePath(rel.display().to_string()));
        }
    }
    Ok(joined)
}

/// Renvoie un nom libre : « fichier (1).txt », « fichier (2).txt »…
pub fn unique_path(p: &Path) -> PathBuf {
    if !p.exists() {
        return p.to_path_buf();
    }
    let parent = p.parent().unwrap_or(Path::new(""));
    let stem = p.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_default();
    let ext = p.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default();
    for i in 1..10_000 {
        let c = parent.join(format!("{stem} ({i}){ext}"));
        if !c.exists() {
            return c;
        }
    }
    parent.join(format!("{stem} ({}){ext}", std::process::id()))
}

/// Résout un conflit ; `None` = ignorer l'élément.
pub fn resolve_conflict(target: &Path, policy: ConflictPolicy) -> Option<PathBuf> {
    if !target.exists() {
        return Some(target.to_path_buf());
    }
    match policy {
        ConflictPolicy::Overwrite => Some(target.to_path_buf()),
        ConflictPolicy::Rename => Some(unique_path(target)),
        ConflictPolicy::Skip => None,
    }
}

/// Fichier écrit d'abord sous `.nom.nfpart`, puis renommé à la finalisation.
/// S'il est abandonné (erreur, annulation), le temporaire est supprimé :
/// un fichier incomplet n'est jamais présenté comme un résultat valide.
pub struct AtomicFile {
    tmp: PathBuf,
    target: PathBuf,
    writer: Option<BufWriter<File>>,
    committed: bool,
}

impl AtomicFile {
    pub fn create(target: &Path) -> NfResult<Self> {
        let parent = target.parent().unwrap_or(Path::new("."));
        fs::create_dir_all(parent)?;
        let name = target.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
        let tmp = parent.join(format!(".{name}{PART_SUFFIX}"));
        let f = File::create(&tmp)?;
        Ok(AtomicFile {
            tmp,
            target: target.to_path_buf(),
            writer: Some(BufWriter::with_capacity(256 * 1024, f)),
            committed: false,
        })
    }
    pub fn tmp_path(&self) -> &Path {
        &self.tmp
    }
    pub fn writer(&mut self) -> &mut BufWriter<File> {
        self.writer.as_mut().expect("writer")
    }
    pub fn commit(mut self) -> NfResult<PathBuf> {
        if let Some(mut w) = self.writer.take() {
            w.flush()?;
            let f = w.into_inner().map_err(|e| NfError::Io(e.to_string()))?;
            f.sync_all()?;
        }
        if self.target.is_dir() {
            return Err(NfError::Invalid(format!(
                "un dossier porte déjà le nom {}",
                self.target.display()
            )));
        }
        fs::rename(&self.tmp, &self.target)?;
        self.committed = true;
        Ok(self.target.clone())
    }
}
impl Drop for AtomicFile {
    fn drop(&mut self) {
        if !self.committed {
            self.writer.take();
            let _ = fs::remove_file(&self.tmp);
        }
    }
}

/// Taille totale et nombre d'éléments d'un arbre (sans suivre les liens).
pub fn measure(path: &Path, ctl: &TaskCtl) -> NfResult<(u64, u64)> {
    let md = fs::symlink_metadata(path)?;
    if md.is_dir() {
        let mut size = 0;
        let mut items = 1;
        for e in fs::read_dir(path)? {
            ctl.check()?;
            let (s, i) = measure(&e?.path(), ctl)?;
            size += s;
            items += i;
        }
        Ok((size, items))
    } else {
        Ok((md.len(), 1))
    }
}

fn copy_file_atomic(src: &Path, dst: &Path, ctl: &TaskCtl) -> NfResult<()> {
    let mut input = BufReader::with_capacity(256 * 1024, File::open(src)?);
    let mut out = AtomicFile::create(dst)?;
    copy_stream(&mut input, out.writer(), ctl)?;
    out.commit()?;
    if let Ok(md) = fs::metadata(src) {
        if let Ok(m) = md.modified() {
            let _ = File::options().write(true).open(dst).and_then(|f| f.set_modified(m));
        }
    }
    Ok(())
}

fn copy_tree(src: &Path, dst: &Path, policy: ConflictPolicy, ctl: &TaskCtl) -> NfResult<()> {
    ctl.check()?;
    ctl.set_current(&src.display().to_string());
    let md = fs::symlink_metadata(src)?;
    if md.file_type().is_symlink() {
        // Gestion prudente : les liens symboliques ne sont pas suivis.
        ctl.skip(&src.display().to_string());
        return Ok(());
    }
    if md.is_dir() {
        let target = if dst.exists() && dst.is_dir() {
            dst.to_path_buf() // fusion de dossiers
        } else {
            match resolve_conflict(dst, policy) {
                Some(t) => t,
                None => {
                    ctl.skip(&src.display().to_string());
                    return Ok(());
                }
            }
        };
        fs::create_dir_all(&target)?;
        ctl.item_done();
        for e in fs::read_dir(src)? {
            let e = e?;
            let child_dst = target.join(e.file_name());
            if let Err(err) = copy_tree(&e.path(), &child_dst, policy, ctl) {
                if matches!(err, NfError::Cancelled | NfError::NoSpace) {
                    return Err(err);
                }
                ctl.fail(&e.path().display().to_string(), &err);
            }
        }
        return Ok(());
    }
    let Some(target) = resolve_conflict(dst, policy) else {
        ctl.skip(&src.display().to_string());
        ctl.bytes_done.fetch_add(md.len(), std::sync::atomic::Ordering::Relaxed);
        return Ok(());
    };
    copy_file_atomic(src, &target, ctl)?;
    ctl.item_done();
    Ok(())
}

fn check_not_inside(src: &Path, dest_dir: &Path) -> NfResult<()> {
    let s = fs::canonicalize(src)?;
    let d = fs::canonicalize(dest_dir)?;
    if d.starts_with(&s) {
        return Err(NfError::Invalid(
            "impossible de copier ou déplacer un dossier dans lui-même".into(),
        ));
    }
    Ok(())
}

/// Copie plusieurs sources dans `dest_dir`.
pub fn copy_items(sources: &[PathBuf], dest_dir: &Path, policy: ConflictPolicy, ctl: &TaskCtl) -> NfResult<()> {
    for s in sources {
        check_not_inside(s, dest_dir)?;
    }
    for s in sources {
        let (b, i) = measure(s, ctl)?;
        ctl.add_total(b, i);
    }
    for s in sources {
        let name = s.file_name().ok_or_else(|| NfError::Invalid("source sans nom".into()))?;
        if let Err(e) = copy_tree(s, &dest_dir.join(name), policy, ctl) {
            if matches!(e, NfError::Cancelled | NfError::NoSpace) {
                return Err(e);
            }
            ctl.fail(&s.display().to_string(), &e);
        }
    }
    Ok(())
}

/// Déplace : `rename` instantané si même volume, sinon copie puis suppression
/// de la source uniquement si la copie de cet élément a réussi.
pub fn move_items(sources: &[PathBuf], dest_dir: &Path, policy: ConflictPolicy, ctl: &TaskCtl) -> NfResult<()> {
    for s in sources {
        check_not_inside(s, dest_dir)?;
    }
    ctl.add_total(0, sources.len() as u64);
    for s in sources {
        ctl.check()?;
        let name = s.file_name().ok_or_else(|| NfError::Invalid("source sans nom".into()))?;
        let Some(target) = resolve_conflict(&dest_dir.join(name), policy) else {
            ctl.skip(&s.display().to_string());
            continue;
        };
        if fs::canonicalize(s).ok() == fs::canonicalize(&target).ok() {
            ctl.skip(&s.display().to_string());
            continue;
        }
        ctl.set_current(&s.display().to_string());
        if policy == ConflictPolicy::Overwrite && target.is_file() {
            fs::remove_file(&target)?;
        }
        match fs::rename(s, &target) {
            Ok(()) => ctl.item_done(),
            Err(e) if e.raw_os_error() == Some(18) => {
                // EXDEV : volumes différents
                let before = ctl.items_failed.load(std::sync::atomic::Ordering::Relaxed);
                let (b, _) = measure(s, ctl)?;
                ctl.add_total(b, 0);
                copy_tree(s, &target, policy, ctl)?;
                let after = ctl.items_failed.load(std::sync::atomic::Ordering::Relaxed);
                if after == before {
                    remove_tree(s, ctl)?;
                }
                ctl.item_done();
            }
            Err(e) => ctl.fail(&s.display().to_string(), &e.into()),
        }
    }
    Ok(())
}

fn remove_tree(p: &Path, ctl: &TaskCtl) -> NfResult<()> {
    ctl.check()?;
    let md = fs::symlink_metadata(p)?;
    if md.is_dir() {
        for e in fs::read_dir(p)? {
            remove_tree(&e?.path(), ctl)?;
        }
        fs::remove_dir(p)?;
    } else {
        fs::remove_file(p)?;
    }
    Ok(())
}

/// Suppression définitive (la corbeille est gérée côté Kotlin par déplacement).
pub fn delete_items(paths: &[PathBuf], ctl: &TaskCtl) -> NfResult<()> {
    ctl.add_total(0, paths.len() as u64);
    for p in paths {
        ctl.set_current(&p.display().to_string());
        match remove_tree(p, ctl) {
            Ok(()) => ctl.item_done(),
            Err(NfError::Cancelled) => return Err(NfError::Cancelled),
            Err(e) => ctl.fail(&p.display().to_string(), &e),
        }
    }
    Ok(())
}

/// Nettoie les `.nfpart` orphelins (après un arrêt brutal du processus).
pub fn cleanup_partials(dir: &Path) -> u64 {
    let mut n = 0;
    if let Ok(rd) = fs::read_dir(dir) {
        for e in rd.flatten() {
            let p = e.path();
            if p.to_string_lossy().ends_with(PART_SUFFIX) && fs::remove_file(&p).is_ok() {
                n += 1;
            }
        }
    }
    n
}
