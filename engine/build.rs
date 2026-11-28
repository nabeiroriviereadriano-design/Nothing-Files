//! Ajustements d'édition de liens pour Android (module RAR / UnRAR en C++).
use std::{env, fs, path::PathBuf};

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    let android = env::var("CARGO_CFG_TARGET_OS").map(|o| o == "android").unwrap_or(false);
    let rar = env::var("CARGO_FEATURE_RAR").is_ok();
    if android && rar {
        // UnRAR demande -lpthread, qui fait partie de la libc sur Android :
        // une archive vide suffit à satisfaire l'éditeur de liens.
        let out = PathBuf::from(env::var("OUT_DIR").unwrap());
        fs::write(out.join("libpthread.a"), b"!<arch>\n").unwrap();
        println!("cargo:rustc-link-search=native={}", out.display());
        // UnRAR ne lie pas de bibliothèque C++ (cpp_link_stdlib(None)) : on
        // embarque la libc++ statique du NDK (résolue par l'éditeur de liens dans le sysroot).
        println!("cargo:rustc-link-lib=c++_static");
        println!("cargo:rustc-link-lib=c++abi");
    }
}
