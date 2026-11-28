//! Module `checksum` : CRC32 et SHA-256 calculés en flux.

use crate::error::NfResult;
use crate::task_engine::{TaskCtl, BUF_SIZE};
use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::Read;
use std::path::Path;
use std::sync::atomic::Ordering::Relaxed;

#[derive(Debug, serde::Serialize)]
pub struct Checksums {
    pub crc32: String,
    pub sha256: String,
    pub size: u64,
}

pub fn hash_file(path: &Path, ctl: &TaskCtl) -> NfResult<Checksums> {
    let mut f = File::open(path)?;
    let len = f.metadata()?.len();
    ctl.add_total(len, 1);
    ctl.set_current(&path.display().to_string());
    let mut sha = Sha256::new();
    let mut crc = crc32fast::Hasher::new();
    let mut buf = vec![0u8; BUF_SIZE];
    let mut size = 0u64;
    loop {
        ctl.check()?;
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        sha.update(&buf[..n]);
        crc.update(&buf[..n]);
        size += n as u64;
        ctl.bytes_done.fetch_add(n as u64, Relaxed);
    }
    ctl.item_done();
    let digest = sha.finalize();
    Ok(Checksums {
        crc32: format!("{:08x}", crc.finalize()),
        sha256: digest.iter().map(|b| format!("{b:02x}")).collect(),
        size,
    })
}
