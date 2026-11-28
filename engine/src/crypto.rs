//! Module `crypto` : mots de passe en mémoire effacée après usage.
//! Aucun mot de passe n'est jamais écrit sur disque ni dans les journaux.

use zeroize::Zeroizing;

#[derive(Clone, Default)]
pub struct Secret(Zeroizing<String>);

impl Secret {
    pub fn new(s: impl Into<String>) -> Self {
        Secret(Zeroizing::new(s.into()))
    }
    pub fn from_opt(s: Option<String>) -> Option<Self> {
        s.filter(|p| !p.is_empty()).map(Secret::new)
    }
    pub fn as_str(&self) -> &str {
        &self.0
    }
    pub fn as_bytes(&self) -> &[u8] {
        self.0.as_bytes()
    }
}

impl std::fmt::Debug for Secret {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Secret(***)")
    }
}

/// Méthodes de chiffrement réellement prises en charge, exposées à l'UI.
pub fn supported_encryption() -> serde_json::Value {
    serde_json::json!({
        "zip": {
            "create": ["AES-256"],
            "read": ["AES-128", "AES-192", "AES-256", "ZipCrypto"],
            "weak": ["ZipCrypto"],
            "note": "Les noms de fichiers d'une archive ZIP restent visibles même chiffrée."
        },
        "7z": {
            "create": ["AES-256 (contenu + en-têtes)"],
            "read": ["AES-256"],
            "weak": []
        },
        "rar": { "create": [], "read": ["RAR4", "RAR5 (AES)"], "weak": [] }
    })
}
