//! Module `core` : erreurs communes, mappées en codes stables pour Kotlin.

use std::io;

#[derive(Debug, thiserror::Error)]
pub enum NfError {
    #[error("Opération annulée")]
    Cancelled,
    #[error("Mot de passe requis")]
    PasswordRequired,
    #[error("Mot de passe incorrect")]
    WrongPassword,
    #[error("Archive invalide, corrompue ou tronquée : {0}")]
    Corrupt(String),
    #[error("Format non pris en charge : {0}")]
    Unsupported(String),
    #[error("Chemin dangereux bloqué : {0}")]
    UnsafePath(String),
    #[error("Volume manquant : {0}")]
    MissingVolume(String),
    #[error("Espace de stockage insuffisant")]
    NoSpace,
    #[error("Élément introuvable : {0}")]
    NotFound(String),
    #[error("Accès refusé : {0}")]
    PermissionDenied(String),
    #[error("Opération invalide : {0}")]
    Invalid(String),
    #[error("Erreur d'entrée/sortie : {0}")]
    Io(String),
}

impl NfError {
    /// Code stable utilisé côté Kotlin pour choisir le message affiché.
    pub fn code(&self) -> &'static str {
        match self {
            NfError::Cancelled => "CANCELLED",
            NfError::PasswordRequired => "PASSWORD_REQUIRED",
            NfError::WrongPassword => "WRONG_PASSWORD",
            NfError::Corrupt(_) => "CORRUPT",
            NfError::Unsupported(_) => "UNSUPPORTED",
            NfError::UnsafePath(_) => "UNSAFE_PATH",
            NfError::MissingVolume(_) => "MISSING_VOLUME",
            NfError::NoSpace => "NO_SPACE",
            NfError::NotFound(_) => "NOT_FOUND",
            NfError::PermissionDenied(_) => "PERMISSION_DENIED",
            NfError::Invalid(_) => "INVALID",
            NfError::Io(_) => "IO",
        }
    }
}

impl From<io::Error> for NfError {
    fn from(e: io::Error) -> Self {
        // ENOSPC = 28 sur Linux/Android
        if e.raw_os_error() == Some(28) {
            return NfError::NoSpace;
        }
        match e.kind() {
            io::ErrorKind::NotFound => NfError::NotFound(e.to_string()),
            io::ErrorKind::PermissionDenied => NfError::PermissionDenied(e.to_string()),
            io::ErrorKind::UnexpectedEof | io::ErrorKind::InvalidData => {
                NfError::Corrupt(e.to_string())
            }
            io::ErrorKind::Interrupted => NfError::Cancelled,
            _ => {
                if let Some(inner) = e.get_ref() {
                    if let Some(nf) = inner.downcast_ref::<CancelMarker>() {
                        let _ = nf;
                        return NfError::Cancelled;
                    }
                }
                NfError::Io(e.to_string())
            }
        }
    }
}

/// Marqueur glissé dans un `io::Error` quand une annulation survient
/// à l'intérieur d'un `Read`/`Write` appelé par une bibliothèque tierce.
#[derive(Debug)]
pub struct CancelMarker;
impl std::fmt::Display for CancelMarker {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("cancelled")
    }
}
impl std::error::Error for CancelMarker {}

pub fn cancel_io_error() -> io::Error {
    io::Error::new(io::ErrorKind::Interrupted, CancelMarker)
}

impl From<zip::result::ZipError> for NfError {
    fn from(e: zip::result::ZipError) -> Self {
        use zip::result::ZipError as Z;
        match e {
            Z::Io(io) => io.into(),
            Z::InvalidPassword => NfError::WrongPassword,
            Z::UnsupportedArchive(msg) if msg == Z::PASSWORD_REQUIRED => NfError::PasswordRequired,
            Z::UnsupportedArchive(msg) => NfError::Unsupported(msg.to_string()),
            Z::FileNotFound => NfError::NotFound("entrée d'archive".into()),
            other => NfError::Corrupt(other.to_string()),
        }
    }
}

impl From<sevenz_rust2::Error> for NfError {
    fn from(e: sevenz_rust2::Error) -> Self {
        use sevenz_rust2::Error as S;
        match e {
            S::PasswordRequired => NfError::PasswordRequired,
            S::MaybeBadPassword(_) => NfError::WrongPassword,
            S::Io(io, _) => io.into(),
            S::FileOpen(io, _) => io.into(),
            S::UnsupportedCompressionMethod(m) => NfError::Unsupported(m),
            other => {
                let s = other.to_string();
                if s.to_lowercase().contains("password") {
                    NfError::WrongPassword
                } else {
                    NfError::Corrupt(s)
                }
            }
        }
    }
}

pub type NfResult<T> = Result<T, NfError>;
