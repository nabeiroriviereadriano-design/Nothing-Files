# NOTHING FILES

Gestionnaire de fichiers et d'archives Android : interface sobre inspirée de Nothing OS, accueil organisé comme *Files by Google*, moteur d'archives natif en Rust.

> Projet indépendant, non affilié à Nothing Technology ni à Google.

## Ce que contient le dépôt

```
engine/     Moteur Rust (archives, compression, empreintes, tâches, pont JNI) + tests
android/    Application Kotlin / Jetpack Compose
docs/       Architecture, formats pris en charge, guide utilisateur
.github/    Compilation automatique de l'APK (GitHub Actions)
```

## Obtenir l'APK (recommandé : GitHub Actions)

1. Créez un dépôt GitHub (par ex. `nothing-files`) et poussez tout le dossier.
2. Onglet **Actions** → « Build APK » se lance tout seul (≈ 10 min).
3. Téléchargez l'artefact **NothingFiles-apk** et installez-le sur le téléphone.
4. Pour une release publique : `git tag v1.0.0 && git push --tags` → l'APK est attaché à la release.

Chaque build est signé avec la même clé (`android/app/signing/dev.keystore`) : **les nouvelles versions s'installent par-dessus les anciennes** sans désinstaller. Pour utiliser votre propre clé, ajoutez les secrets `NF_KEYSTORE_BASE64`, `NF_KEYSTORE_PASSWORD`, `NF_KEY_ALIAS`, `NF_KEY_PASSWORD` (attention : changer de clé impose une désinstallation unique).

## Compiler en local

Prérequis : Android Studio (SDK 35, NDK), JDK 17, Rust stable, `cargo install cargo-ndk`, puis :

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cd android
./gradlew assembleRelease        # compile aussi le moteur Rust (tâche buildRust)
```

APK : `android/app/build/outputs/apk/release/app-release.apk`.

Tests du moteur : `cd engine && cargo test --release` (17 tests).

## Désinstallation

Paramètres → **Désinstaller Nothing Files** : supprime la corbeille interne (`.NothingFilesTrash`) et les fichiers temporaires, puis ouvre la désinstallation Android. Vos autres fichiers ne sont jamais touchés.

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — modules, pont Kotlin/Rust, sécurité
- [docs/FORMATS.md](docs/FORMATS.md) — liste exacte des formats et de leurs limites
- [docs/GUIDE.md](docs/GUIDE.md) — guide utilisateur
