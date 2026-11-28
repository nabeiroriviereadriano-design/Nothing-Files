# Architecture

```
┌──────────────────────── Kotlin / Jetpack Compose ────────────────────────┐
│ ui/screens  Accueil · Explorateur · Archive · Tâches · Recherche · …      │
│ ui/dialogs  Compression · Mot de passe · Conflits · Propriétés · Dossier  │
│ tasks       TaskManager (file, sémaphore, sondage 4×/s) + TaskService FGS │
│ data        FileRepo (java.io + MediaStore + StatFs) · Prefs · Trash      │
│ engine      NativeEngine (JNI) · Engine (JSON → types Kotlin)             │
└───────────────────────────────┬───────────────────────────────────────────┘
                                │ JNI (fonctions bloquantes, appelées sur Dispatchers.IO)
┌───────────────────────────────▼──────────────── Rust : nf_engine ─────────┐
│ android_bridge  20 fonctions JNI, panique capturée (jamais de crash)      │
│ api             façade JSON testable sur PC                               │
│ archive         ZIP · 7z · RAR · TAR(+gz/bz2/xz) · GZ/BZ2/XZ · volumes    │
│ filesystem      chemins sûrs · AtomicFile · conflits · copie/déplacement  │
│ task_engine     progression atomique · pause · annulation · rapport       │
│ compression     détection par signature · niveaux                         │
│ crypto          mots de passe zeroizés, jamais journalisés                │
│ checksum        CRC32 + SHA-256 en flux                                   │
│ logging         journal anonymisé (extensions seulement)                  │
└───────────────────────────────────────────────────────────────────────────┘
```

## Choix techniques (décisions §20)

| Décision | Choix | Raison |
|---|---|---|
| Interop | JNI manuel (`jni` 0.21) + JSON | aucune génération de code, aucun rappel natif → Kotlin ; facile à tester |
| ZIP | `zip` 9 (deflate, deflate64, bzip2, lzma, zstd, AES) | pur Rust sauf zstd |
| 7z | `sevenz-rust2` 0.27 | pur Rust, LZMA2 multi-thread, AES-256 |
| RAR | `unrar` 0.5 (UnRAR officiel) | seule implémentation fiable RAR5 ; extraction seulement |
| XZ | `liblzma` statique, encodeur multi-thread | performance |
| Progression | sondage `taskSnapshot` toutes les 250 ms | pas de JNI depuis threads natifs, coût négligeable |
| Accès stockage | « Accès à tous les fichiers » + MediaStore | indispensable pour un gestionnaire de fichiers rapide ; SAF reste utilisé pour les fichiers reçus d'autres apps |
| Reprise après arrêt du processus | non : la tâche est marquée interrompue, les `.nfpart` sont nettoyés au démarrage | reprise sûre impossible à garantir pour une archive compressée |

## Performances

- Tampons de 256 Ko, flux par blocs ; aucune archive chargée en mémoire (test : 200 Mo traités avec un pic < 100 Mo).
- Compilation release : LTO « fat », `codegen-units = 1`, `opt-level = 3`.
- Listes Compose paresseuses avec clés stables, tri en arrière-plan, miniatures Coil réduites à 160 px.
- Nombre de tâches simultanées réglable (1-4).

## Hors périmètre V1 (tel que demandé)

Root, fichiers privés d'autres apps, cloud, publicité, création RAR, ISO. Prévu V2 : deux panneaux tablette, onglets, raccourcis clavier, SAF arborescent complet (cartes SD sans accès complet).
