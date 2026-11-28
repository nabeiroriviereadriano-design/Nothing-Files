# Formats pris en charge — liste exacte

Règle du cahier des charges (§20) : rien n'est affiché comme pris en charge sans test. L'application lit les capacités **réellement compilées** dans le moteur (`capabilities()`), elle n'affiche jamais un format absent.

| Format | Lire / parcourir | Extraire | Créer | Mot de passe | Volumes | Validé par test auto |
|---|---|---|---|---|---|---|
| ZIP | ✓ | ✓ (tout / sélection) | ✓ Stored, Deflate 1-9 | lecture AES-128/192/256 + ZipCrypto ; création AES-256 | lecture et création `.zip.001…` | ✓ (aller-retour, interop `zip`/`unzip` système) |
| 7z | ✓ | ✓ | ✓ LZMA2 multi-thread, Copy | AES-256 contenu **et** noms de fichiers | lecture et création `.7z.001…` | ✓ |
| RAR (v4/v5) | ✓ | ✓ | ✗ (licence RAR) | lecture | multi-part géré par unrar | ✓ sur archives de référence (solide, chiffrée, unicode) |
| TAR | ✓ | ✓ | ✓ | — | — | ✓ |
| TAR.GZ / TGZ | ✓ | ✓ | ✓ | — | — | ✓ (interop `tar` système) |
| TAR.BZ2 | ✓ | ✓ | ✓ | — | — | ✓ |
| TAR.XZ | ✓ | ✓ | ✓ (XZ multi-thread) | — | — | ✓ |
| GZ / BZ2 / XZ (un fichier) | ✓ | ✓ | ✓ | — | — | ✓ |
| ISO | ✗ | ✗ | ✗ | — | — | non pris en charge |

## Limites connues

- **ZIP chiffré** : les noms des fichiers restent visibles (propre au format). ZipCrypto est signalé comme faible ; la création utilise toujours AES-256.
- **Ajout à une archive existante** : ZIP uniquement ; l'opération se fait sur une copie puis remplace l'original (jamais d'archive à moitié écrite).
- **RAR** : bibliothèque officielle UnRAR (licence : extraction autorisée, création interdite). Si elle ne compile pas pour une architecture, la CI produit un APK sans RAR et l'app ne l'annonce pas.
- **Archives fractionnées créées** : découpe « octets » compatible 7-Zip (`nom.7z.001`, `.002`…). La création demande temporairement l'espace d'une archive complète.
- **Taille d'un GZ** : inconnue avant décompression (le champ ISIZE est modulo 4 Go).
- **Liens symboliques** : jamais créés à l'extraction ni suivis à la compression ; signalés « ignorés ».
- **Aperçu dans une archive** : texte (64 Ko) et fichiers ≤ 256 Mo ouverts via un fichier temporaire privé.

## Sécurité d'extraction (testée)

- Chemins absolus, `..`, lettres de lecteur, octets NUL → bloqués (`UNSAFE_PATH`), le reste de l'archive est extrait.
- Écriture via un lien symbolique placé par l'archive → bloquée.
- Écriture temporaire `.nom.nfpart` puis renommage : un fichier incomplet n'apparaît jamais comme valide ; nettoyage à l'annulation et au démarrage.
- Limite d'écriture = espace libre de la destination (protection « bombes » de décompression) → `NO_SPACE`.
- CRC / HMAC vérifiés ; corruption ou troncature → `CORRUPT`, rien de partiel conservé.

## Matrice de tests à faire sur appareil réel

Avant d'annoncer publiquement chaque format : ouvrir, extraire, créer et vérifier sur au moins un appareil récent et un appareil modeste (Android 8 et 14+), stockage interne et carte SD.
