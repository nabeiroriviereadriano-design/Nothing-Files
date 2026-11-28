//! NOTHING FILES — moteur natif.
//!
//! Modules (cf. cahier des charges §2.2) : `error` (core), `filesystem`,
//! `archive`, `compression`, `crypto`, `checksum`, `task_engine`,
//! `android_bridge`, `logging`.

pub mod archive;
pub mod checksum;
pub mod compression;
pub mod crypto;
pub mod error;
pub mod filesystem;
pub mod logging;
pub mod task_engine;

#[cfg(feature = "android")]
pub mod android_bridge;

pub mod api;

pub const VERSION: &str = env!("CARGO_PKG_VERSION");
