//! Tests d'intégration du moteur (cahier des charges §15.1).

use nf_engine::archive::{self, CreateOpts, ExtractOpts};
use nf_engine::compression::{detect, Format};
use nf_engine::crypto::Secret;
use nf_engine::error::NfError;
use nf_engine::filesystem::{self, ConflictPolicy};
use nf_engine::task_engine::TaskCtl;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering::Relaxed;
use std::sync::Arc;

fn fixtures() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures")
}

/// Arbre de test : fichiers texte, binaire pseudo-aléatoire, sous-dossier, nom unicode.
fn sample_tree(root: &Path) -> PathBuf {
    let d = root.join("projet");
    fs::create_dir_all(d.join("sous dossier/profond")).unwrap();
    fs::write(d.join("lisez-moi.txt"), "Bonjour NOTHING FILES\n".repeat(500)).unwrap();
    fs::write(d.join("sous dossier/données é€.txt"), "accents ✓").unwrap();
    let mut x: u64 = 0x9E3779B97F4A7C15;
    let bin: Vec<u8> = (0..300_000)
        .map(|_| {
            x ^= x << 13;
            x ^= x >> 7;
            x ^= x << 17;
            x as u8
        })
        .collect();
    fs::write(d.join("sous dossier/profond/bruit.bin"), bin).unwrap();
    fs::write(d.join("vide.txt"), "").unwrap();
    d
}

fn assert_same_tree(a: &Path, b: &Path) {
    let mut n = 0;
    for e in walk(a) {
        let rel = e.strip_prefix(a).unwrap();
        let other = b.join(rel);
        if e.is_dir() {
            assert!(other.is_dir(), "dossier manquant {rel:?}");
        } else {
            assert_eq!(fs::read(&e).unwrap(), fs::read(&other).unwrap_or_else(|_| panic!("fichier manquant {rel:?}")), "contenu différent {rel:?}");
            n += 1;
        }
    }
    assert!(n >= 4);
}
fn walk(p: &Path) -> Vec<PathBuf> {
    let mut v = vec![];
    for e in fs::read_dir(p).unwrap().flatten() {
        let path = e.path();
        if path.is_dir() {
            v.extend(walk(&path));
        }
        v.push(path);
    }
    v
}

fn create(src: &Path, out: &Path, format: Format, pw: Option<&str>) -> archive::CreateReport {
    let ctl = TaskCtl::new();
    let r = archive::create(
        &CreateOpts {
            sources: vec![src.to_path_buf()],
            output: out.to_path_buf(),
            format,
            level: 6,
            volume_size: None,
            verify: true,
            policy: ConflictPolicy::Overwrite,
            password: pw.map(Secret::new),
        },
        &ctl,
    )
    .unwrap_or_else(|e| panic!("création {format:?}: {e}"));
    assert_eq!(ctl.items_failed.load(Relaxed), 0);
    r
}

fn extract_to(arc: &Path, dest: &Path, pw: Option<&str>, sel: Vec<String>) -> Result<archive::ExtractReport, NfError> {
    let ctl = TaskCtl::new();
    archive::extract(
        arc,
        &ExtractOpts { dest: dest.to_path_buf(), selection: sel, policy: ConflictPolicy::Rename, create_folder: false, password: pw.map(Secret::new) },
        &ctl,
    )
}

#[test]
fn roundtrip_all_creatable_formats() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    for (fmt, ext) in [
        (Format::Zip, "zip"),
        (Format::SevenZ, "7z"),
        (Format::Tar, "tar"),
        (Format::TarGz, "tar.gz"),
        (Format::TarBz2, "tar.bz2"),
        (Format::TarXz, "tar.xz"),
    ] {
        let out = t.path().join(format!("a.{ext}"));
        let rep = create(&src, &out, fmt, None);
        assert_eq!(rep.verified, Some(true));
        assert_eq!(detect(&out), Some(fmt), "détection {ext}");
        let listing = archive::list(&out, None).unwrap();
        assert!(listing.entries.iter().any(|e| e.path == "projet/sous dossier/profond/bruit.bin" && e.size == 300_000), "{ext}: {:?}", listing.entries);
        let dest = t.path().join(format!("x_{ext}"));
        extract_to(&out, &dest, None, vec![]).unwrap();
        assert_same_tree(&src, &dest.join("projet"));
        // Aucun fichier temporaire ne doit rester.
        assert!(walk(&dest).iter().all(|p| !p.to_string_lossy().ends_with(".nfpart")));
    }
}

#[test]
fn single_stream_formats() {
    let t = tempfile::tempdir().unwrap();
    let f = t.path().join("journal.log");
    fs::write(&f, "ligne\n".repeat(10_000)).unwrap();
    for (fmt, ext) in [(Format::Gz, "gz"), (Format::Bz2, "bz2"), (Format::Xz, "xz")] {
        let out = t.path().join(format!("journal.log.{ext}"));
        create(&f, &out, fmt, None);
        assert_eq!(detect(&out), Some(fmt));
        let dest = t.path().join(ext);
        extract_to(&out, &dest, None, vec![]).unwrap();
        assert_eq!(fs::read(dest.join("journal.log")).unwrap(), fs::read(&f).unwrap());
    }
}

#[test]
fn interop_with_system_tools() {
    // Archives produites par zip/tar système → lues par le moteur.
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let ok = std::process::Command::new("zip").args(["-qr", "sys.zip", "projet"]).current_dir(t.path()).status().map(|s| s.success()).unwrap_or(false);
    if ok {
        extract_to(&t.path().join("sys.zip"), &t.path().join("z"), None, vec![]).unwrap();
        assert_same_tree(&src, &t.path().join("z/projet"));
    }
    let ok = std::process::Command::new("tar").args(["-cJf", "sys.tar.xz", "projet"]).current_dir(t.path()).status().map(|s| s.success()).unwrap_or(false);
    if ok {
        extract_to(&t.path().join("sys.tar.xz"), &t.path().join("tx"), None, vec![]).unwrap();
        assert_same_tree(&src, &t.path().join("tx/projet"));
    }
    // Archive du moteur → lue par unzip système.
    create(&src, &t.path().join("moteur.zip"), Format::Zip, None);
    if let Ok(o) = std::process::Command::new("unzip").args(["-tq", "moteur.zip"]).current_dir(t.path()).output() {
        assert!(o.status.success(), "unzip -t: {}", String::from_utf8_lossy(&o.stdout));
    }
}

#[test]
fn passwords_zip_and_7z() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    for (fmt, ext) in [(Format::Zip, "zip"), (Format::SevenZ, "7z")] {
        let out = t.path().join(format!("secret.{ext}"));
        create(&src, &out, fmt, Some("motdepasse€"));
        // Sans mot de passe
        let e = extract_to(&out, &t.path().join(format!("np_{ext}")), None, vec![]);
        match fmt {
            Format::SevenZ => assert!(matches!(archive::list(&out, None), Err(NfError::PasswordRequired | NfError::WrongPassword)), "7z en-têtes chiffrés"),
            _ => assert!(matches!(e, Err(NfError::PasswordRequired)), "{ext} sans mdp: {e:?}"),
        }
        // Mauvais mot de passe
        let e = extract_to(&out, &t.path().join(format!("bad_{ext}")), Some("faux"), vec![]);
        assert!(matches!(e, Err(NfError::WrongPassword)), "{ext} mauvais mdp: {e:?}");
        // Bon mot de passe
        let dest = t.path().join(format!("ok_{ext}"));
        extract_to(&out, &dest, Some("motdepasse€"), vec![]).unwrap();
        assert_same_tree(&src, &dest.join("projet"));
    }
    // Mot de passe refusé pour TAR
    let ctl = TaskCtl::new();
    let r = archive::create(&CreateOpts { sources: vec![src], output: t.path().join("x.tar"), format: Format::Tar, level: 5, volume_size: None, verify: false, policy: ConflictPolicy::Rename, password: Some(Secret::new("x")) }, &ctl);
    assert!(matches!(r, Err(NfError::Unsupported(_))));
}

#[test]
fn selective_extraction() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    for ext in ["zip", "7z", "tar.gz"] {
        let fmt = match ext { "zip" => Format::Zip, "7z" => Format::SevenZ, _ => Format::TarGz };
        let out = t.path().join(format!("s.{ext}"));
        create(&src, &out, fmt, None);
        let dest = t.path().join(format!("sel_{ext}"));
        extract_to(&out, &dest, None, vec!["projet/sous dossier/profond".into()]).unwrap();
        assert!(dest.join("projet/sous dossier/profond/bruit.bin").is_file(), "{ext}");
        assert!(!dest.join("projet/lisez-moi.txt").exists(), "{ext} ne doit pas extraire hors sélection");
        let bytes = archive::read_entry(&out, "projet/lisez-moi.txt", None, 100).unwrap();
        assert_eq!(bytes.len(), 100);
        assert!(bytes.starts_with(b"Bonjour"));
    }
}

#[test]
fn path_traversal_is_blocked_zip() {
    let t = tempfile::tempdir().unwrap();
    let evil = t.path().join("evil.zip");
    {
        let mut zw = zip::ZipWriter::new(fs::File::create(&evil).unwrap());
        let o = zip::write::SimpleFileOptions::default();
        for name in ["../../evade.txt", "/etc/absolu.txt", "ok/../../evade2.txt", "C:/win.txt", "sain/fichier.txt"] {
            zw.start_file(name, o).unwrap();
            zw.write_all(b"pirate").unwrap();
        }
        zw.finish().unwrap();
    }
    let dest = t.path().join("dest");
    let ctl = TaskCtl::new();
    archive::extract(&evil, &ExtractOpts { dest: dest.clone(), selection: vec![], policy: ConflictPolicy::Rename, create_folder: false, password: None }, &ctl).unwrap();
    assert!(dest.join("sain/fichier.txt").is_file());
    assert!(!t.path().join("evade.txt").exists());
    assert!(!t.path().join("evade2.txt").exists());
    assert!(!Path::new("/etc/absolu.txt").exists());
    let fails = ctl.failures();
    assert_eq!(fails.len(), 4, "{fails:?}");
    assert!(fails.iter().all(|f| f.code == "UNSAFE_PATH"));
}

#[test]
fn path_traversal_and_symlinks_blocked_tar() {
    let t = tempfile::tempdir().unwrap();
    let evil = t.path().join("evil.tar");
    {
        let mut b = tar::Builder::new(fs::File::create(&evil).unwrap());
        // Lien symbolique pointant hors de la destination, puis écriture "à travers".
        let mut h = tar::Header::new_gnu();
        h.set_entry_type(tar::EntryType::Symlink);
        h.set_size(0);
        b.append_link(&mut h, "lien", "/tmp").unwrap();
        let mut h = tar::Header::new_gnu();
        h.set_size(6);
        b.append_data(&mut h, "lien/pirate.txt", &b"pirate"[..]).unwrap();
        // Nom brut avec ".." (contourne la validation de tar::Builder)
        let mut h = tar::Header::new_old();
        h.as_old_mut().name[..15].copy_from_slice(b"../evasion.txt\0");
        h.set_size(6);
        h.set_cksum();
        b.append(&h, &b"pirate"[..]).unwrap();
        b.finish().unwrap();
    }
    let dest = t.path().join("d");
    let ctl = TaskCtl::new();
    archive::extract(&evil, &ExtractOpts { dest: dest.clone(), selection: vec![], policy: ConflictPolicy::Rename, create_folder: false, password: None }, &ctl).unwrap();
    assert!(!Path::new("/tmp/pirate.txt").exists());
    assert!(!t.path().join("evasion.txt").exists());
    assert!(fs::symlink_metadata(dest.join("lien")).map(|m| !m.file_type().is_symlink()).unwrap_or(true));
    assert!(ctl.items_skipped.load(Relaxed) >= 1);
}

#[test]
fn corrupt_and_truncated_archives() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    for (fmt, ext) in [(Format::Zip, "zip"), (Format::SevenZ, "7z"), (Format::TarXz, "tar.xz")] {
        let out = t.path().join(format!("c.{ext}"));
        create(&src, &out, fmt, None);
        let mut bytes = fs::read(&out).unwrap();
        // Tronquée
        let trunc = t.path().join(format!("t.{ext}"));
        fs::write(&trunc, &bytes[..bytes.len() / 2]).unwrap();
        let ctl = TaskCtl::new();
        let r = archive::test(&trunc, None, &ctl);
        assert!(r.is_err(), "{ext} tronquée doit échouer");
        // Octets altérés au milieu
        let mid = bytes.len() / 2;
        for b in &mut bytes[mid..mid + 64] {
            *b ^= 0xA5;
        }
        let bad = t.path().join(format!("b.{ext}"));
        fs::write(&bad, &bytes).unwrap();
        let ctl = TaskCtl::new();
        assert!(archive::test(&bad, None, &ctl).is_err(), "{ext} corrompue doit échouer");
        // L'extraction ne laisse aucun fichier partiel.
        let dest = t.path().join(format!("bd_{ext}"));
        let _ = extract_to(&bad, &dest, None, vec![]);
        if dest.exists() {
            assert!(walk(&dest).iter().all(|p| !p.to_string_lossy().ends_with(".nfpart")));
        }
    }
    // Fichier qui n'est pas une archive
    fs::write(t.path().join("faux.zip"), b"pas une archive").unwrap();
    assert!(archive::list(&t.path().join("faux.zip"), None).is_err());
}

#[test]
fn split_volumes_create_read_and_missing() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    for (fmt, ext) in [(Format::SevenZ, "7z"), (Format::Zip, "zip")] {
        let ctl = TaskCtl::new();
        let out = t.path().join(format!("v.{ext}"));
        let rep = archive::create(&CreateOpts { sources: vec![src.clone()], output: out.clone(), format: fmt, level: 0, volume_size: Some(64 * 1024), verify: false, policy: ConflictPolicy::Overwrite, password: None }, &ctl).unwrap();
        assert!(rep.files.len() >= 4, "{ext}: {:?}", rep.files);
        assert!(!out.exists());
        let first = PathBuf::from(&rep.files[0]);
        let listing = archive::list(&first, None).unwrap();
        assert_eq!(listing.volumes.len(), rep.files.len());
        let dest = t.path().join(format!("vx_{ext}"));
        extract_to(&first, &dest, None, vec![]).unwrap();
        assert_same_tree(&src, &dest.join("projet"));
        // Volume manquant
        fs::remove_file(&rep.files[1]).unwrap();
        assert!(matches!(archive::list(&first, None), Err(NfError::MissingVolume(_))));
    }
}

#[test]
fn cancellation_leaves_no_misleading_result() {
    let t = tempfile::tempdir().unwrap();
    let big = t.path().join("gros.bin");
    {
        let mut f = fs::File::create(&big).unwrap();
        let chunk = vec![7u8; 1 << 20];
        for _ in 0..64 {
            f.write_all(&chunk).unwrap();
        }
    }
    // Création annulée en cours
    let ctl = Arc::new(TaskCtl::new());
    let c2 = ctl.clone();
    let out = t.path().join("annule.7z");
    let o2 = out.clone();
    let b2 = big.clone();
    let h = std::thread::spawn(move || {
        archive::create(&CreateOpts { sources: vec![b2], output: o2, format: Format::SevenZ, level: 9, volume_size: None, verify: false, policy: ConflictPolicy::Overwrite, password: None }, &c2)
    });
    while ctl.bytes_done.load(Relaxed) == 0 {
        std::thread::yield_now();
    }
    ctl.cancel();
    let r = h.join().unwrap();
    assert!(matches!(r, Err(NfError::Cancelled)), "{r:?}");
    assert!(!out.exists(), "aucune archive finale après annulation");
    assert!(fs::read_dir(t.path()).unwrap().flatten().all(|e| !e.file_name().to_string_lossy().ends_with(".nfpart")));

    // Copie annulée
    let ctl = Arc::new(TaskCtl::new());
    let c2 = ctl.clone();
    let dst = t.path().join("dst");
    fs::create_dir_all(&dst).unwrap();
    let (b2, d2) = (big.clone(), dst.clone());
    let h = std::thread::spawn(move || filesystem::copy_items(&[b2], &d2, ConflictPolicy::Rename, &c2));
    while ctl.bytes_done.load(Relaxed) == 0 {
        std::thread::yield_now();
    }
    ctl.cancel();
    assert!(matches!(h.join().unwrap(), Err(NfError::Cancelled)));
    assert_eq!(fs::read_dir(&dst).unwrap().count(), 0, "ni fichier final ni temporaire");
}

#[test]
fn pause_and_resume() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let ctl = Arc::new(TaskCtl::new());
    ctl.set_paused(true);
    let c2 = ctl.clone();
    let (s2, d2) = (src.clone(), t.path().join("p"));
    fs::create_dir_all(&d2).unwrap();
    let h = std::thread::spawn(move || filesystem::copy_items(&[s2], &d2, ConflictPolicy::Rename, &c2));
    std::thread::sleep(std::time::Duration::from_millis(300));
    assert_eq!(ctl.bytes_done.load(Relaxed), 0, "aucun progrès en pause");
    ctl.set_paused(false);
    h.join().unwrap().unwrap();
    assert_same_tree(&src, &t.path().join("p/projet"));
}

#[test]
fn checksums_known_vectors() {
    let t = tempfile::tempdir().unwrap();
    let f = t.path().join("abc.txt");
    fs::write(&f, b"abc").unwrap();
    let c = nf_engine::checksum::hash_file(&f, &TaskCtl::new()).unwrap();
    assert_eq!(c.sha256, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    assert_eq!(c.crc32, "352441c2");
}

#[test]
fn file_operations_and_conflicts() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let dst = t.path().join("dst");
    fs::create_dir_all(&dst).unwrap();
    let ctl = TaskCtl::new();
    filesystem::copy_items(&[src.clone()], &dst, ConflictPolicy::Rename, &ctl).unwrap();
    assert_same_tree(&src, &dst.join("projet"));
    // Copier un dossier dans lui-même est refusé.
    let r = filesystem::copy_items(&[src.clone()], &src.join("sous dossier"), ConflictPolicy::Rename, &TaskCtl::new());
    assert!(matches!(r, Err(NfError::Invalid(_))));
    // Conflit « renommer »
    let f = src.join("lisez-moi.txt");
    filesystem::copy_items(&[f.clone()], &dst, ConflictPolicy::Rename, &TaskCtl::new()).unwrap();
    filesystem::copy_items(&[f.clone()], &dst, ConflictPolicy::Rename, &TaskCtl::new()).unwrap();
    assert!(dst.join("lisez-moi (1).txt").is_file());
    // Conflit « ignorer »
    let c = TaskCtl::new();
    filesystem::copy_items(&[f.clone()], &dst, ConflictPolicy::Skip, &c).unwrap();
    assert_eq!(c.items_skipped.load(Relaxed), 1);
    // Déplacement puis suppression
    let mv = t.path().join("mv");
    fs::create_dir_all(&mv).unwrap();
    filesystem::move_items(&[dst.join("projet")], &mv, ConflictPolicy::Rename, &TaskCtl::new()).unwrap();
    assert!(mv.join("projet/lisez-moi.txt").is_file() && !dst.join("projet").exists());
    filesystem::delete_items(&[mv.join("projet")], &TaskCtl::new()).unwrap();
    assert!(!mv.join("projet").exists());
}

#[test]
fn zip_append_keeps_existing_entries() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let out = t.path().join("a.zip");
    create(&src.join("lisez-moi.txt"), &out, Format::Zip, None);
    let extra = t.path().join("ajout.txt");
    fs::write(&extra, "nouveau").unwrap();
    archive::zip_add(&out, &[extra], 6, None, &TaskCtl::new()).unwrap();
    let names: Vec<_> = archive::list(&out, None).unwrap().entries.into_iter().map(|e| e.path).collect();
    assert_eq!(names, vec!["lisez-moi.txt", "ajout.txt"]);
    archive::test(&out, None, &TaskCtl::new()).unwrap();
}

#[test]
fn write_limit_reports_no_space() {
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let out = t.path().join("l.zip");
    create(&src, &out, Format::Zip, None);
    let ctl = TaskCtl::new();
    ctl.write_limit.store(10_000, Relaxed);
    let r = archive::extract(&out, &ExtractOpts { dest: t.path().join("lim"), selection: vec![], policy: ConflictPolicy::Rename, create_folder: true, password: None }, &ctl);
    assert!(matches!(r, Err(NfError::NoSpace)), "{r:?}");
}

#[cfg(feature = "rar")]
#[test]
fn rar_read_extract_and_password() {
    let t = tempfile::tempdir().unwrap();
    let solid = fixtures().join("solid.rar");
    let l = archive::list(&solid, None).unwrap();
    assert_eq!(l.format, Format::Rar);
    assert!(!l.entries.is_empty());
    let dest = t.path().join("rar");
    extract_to(&solid, &dest, None, vec![]).unwrap();
    let files: Vec<_> = walk(&dest).into_iter().filter(|p| p.is_file()).collect();
    assert_eq!(files.len(), l.entries.iter().filter(|e| !e.is_dir).count());
    archive::test(&solid, None, &TaskCtl::new()).unwrap();

    let crypted = fixtures().join("crypted.rar");
    let e = extract_to(&crypted, &t.path().join("c1"), Some("mauvais"), vec![]);
    assert!(matches!(e, Err(NfError::WrongPassword | NfError::Corrupt(_))), "{e:?}");
    extract_to(&crypted, &t.path().join("c2"), Some("unrar"), vec![]).unwrap();
    assert!(t.path().join("c2/.gitignore").is_file());

    // Unicode
    let u = fixtures().join("unicode.rar");
    extract_to(&u, &t.path().join("u"), None, vec![]).unwrap();
}

/// Lancé seul (`--ignored`) : le pic mémoire est mesuré pour tout le processus.
#[test]
#[ignore]
fn memory_stays_bounded_on_large_file() {
    // 200 Mo traités en flux : la mémoire résidente ne doit pas suivre la taille.
    let t = tempfile::tempdir().unwrap();
    let big = t.path().join("gros.bin");
    {
        let f = fs::File::create(&big).unwrap();
        f.set_len(200 << 20).unwrap();
    }
    let rss = || -> u64 {
        fs::read_to_string("/proc/self/status").ok().and_then(|s| s.lines().find(|l| l.starts_with("VmHWM")).and_then(|l| l.split_whitespace().nth(1)?.parse().ok())).unwrap_or(0)
    };
    let before = rss();
    let out = t.path().join("gros.tar.gz");
    create(&big, &out, Format::TarGz, None);
    extract_to(&out, &t.path().join("g"), None, vec![]).unwrap();
    let peak = rss();
    eprintln!("VmHWM avant {before} ko, pic {peak} ko");
    assert!(peak.saturating_sub(before) < 100 * 1024, "pic mémoire trop élevé");
}

#[test]
fn json_api_contract_used_by_kotlin() {
    use nf_engine::{api, task_engine};
    let t = tempfile::tempdir().unwrap();
    let src = sample_tree(t.path());
    let out = t.path().join("api.7z");
    let id = task_engine::task_create();
    let opts = serde_json::json!({"sources":[src], "output": out, "format":"seven_z", "level":5, "verify":true, "policy":"rename"}).to_string();
    let r: serde_json::Value = serde_json::from_str(&api::create(id, &opts, Some("pw".into()))).unwrap();
    assert_eq!(r["ok"], true, "{r}");
    assert!(r["data"]["files"][0].as_str().unwrap().ends_with("api.7z"));
    let snap: serde_json::Value = serde_json::from_str(&api::task_snapshot(id)).unwrap();
    assert!(snap["data"]["bytes_done"].as_u64().unwrap() > 0);
    task_engine::task_release(id);

    let l: serde_json::Value = serde_json::from_str(&api::list_archive(out.to_str().unwrap(), Some("pw".into()))).unwrap();
    assert_eq!(l["data"]["format"], "seven_z");
    assert!(l["data"]["entries"][0]["is_dir"].is_boolean());
    let bad: serde_json::Value = serde_json::from_str(&api::list_archive(out.to_str().unwrap(), Some("non".into()))).unwrap();
    assert_eq!(bad["ok"], false);
    assert_eq!(bad["code"], "WRONG_PASSWORD");

    let id = task_engine::task_create();
    let eo = serde_json::json!({"dest": t.path().join("o"), "selection": [], "policy":"rename", "create_folder": true}).to_string();
    let r: serde_json::Value = serde_json::from_str(&api::extract(id, out.to_str().unwrap(), &eo, Some("pw".into()))).unwrap();
    assert_eq!(r["ok"], true, "{r}");
    assert!(r["data"]["dest"].as_str().unwrap().ends_with("/o/api"));
    let caps: serde_json::Value = serde_json::from_str(&api::capabilities()).unwrap();
    assert!(caps["data"]["create"].as_array().unwrap().iter().all(|f| f != "rar"));
    let unknown: serde_json::Value = serde_json::from_str(&api::task_snapshot(999_999)).unwrap();
    assert_eq!(unknown["ok"], false);
}
