# Link Vault (`cn.linkvault`) — Agent Engineering Guide

Offline-first Android bookmark & encrypted note vault (`minSdk 26`, `targetSdk 35`, Kotlin 2.0, Jetpack Compose, Room v5, zero non-AndroidX runtime dependencies).

## Layered Architecture (Strict Unidirectional DAG)

Source lives under `app/src/main/java/cn/linkvault/` across five physical layers (`package cn.linkvault`). Dependencies point strictly downward:

1. `ui/` — Compose screens, `VaultTheme`/`Glyph`, `MainActivity`. Pure rendering and user-intent dispatch. Accesses state exclusively through `state/` controllers/ViewModel and pure formatting in `domain/`/`core/`.
2. `state/` — `VaultViewModel` facade and focused controllers/coordinators (`NotesController`, `AnalysisController`, `BackupCoordinator`, `UpdateController`, `BusyRunner`). Owns UI state, coroutine concurrency, undo tokens, and session lifecycle.
3. `data/` — Persistence and external boundaries (`Database`/`Migrations`, `VaultPreferences`, `VaultSavedState`, `Snapshots`, `AnalysisStore`, `ImageCache`, `Net`, `AiClient`, `Translate`, `Analysis`, `Backup`, `SecureBackup`, `Updater`, `Capture`).
4. `domain/` — Pure offline business rules (`Links`, `TagRules`, `Titles`, `Html`, `NoteCrypto`/`KeySession`). Zero Android UI, Room, file, or network I/O.
5. `core/` — Pure primitives (`VaultLimits`, `VaultCrypto`, `Hashes`/`Secrets`, `Streams`, `Stamp`). Zero business coupling, zero Android UI/Room imports.

`ArchitectureContractTest` enforces this DAG and Single Source of Truth invariants on every `testDebugUnitTest` run.

## Single Source of Truth (Where to Edit)

- **Field & payload limits**: `core/VaultLimits.kt`
- **PBKDF2 + AES-GCM primitives**: `core/VaultCrypto.kt` (`NoteCrypto` owns `LVNOTE` v1 envelope; `SecureBackup` owns `LVSECURE` v1 envelope)
- **SHA-256, hex encoding & secret redaction**: `core/Hashes.kt`
- **Bounded stream readers**: `core/Streams.kt`
- **Date & relative time formatting (`java.time`)**: `core/Stamp.kt`
- **URL canonicalization, host extraction & site names**: `domain/Links.kt`
- **Tag parsing, normalization, sorting & mutation rules**: `domain/TagRules.kt`
- **Title cleanup & article heading extraction**: `domain/Titles.kt`
- **HTML entity escaping/decoding & Reader Markdown**: `domain/Html.kt`
- **HTTP transport, redirect policies, gzip & charset decoding**: `data/Net.kt`
- **OpenAI-compatible AI request/response & provider presets**: `data/AiClient.kt`
- **SharedPreferences & SavedStateHandle keys**: `data/VaultPreferences.kt`, `data/VaultSavedState.kt`
- **Room entities, DAOs & schema migrations**: `data/Database.kt`, `data/Migrations.kt`
- **Colors, typography, glyphs & domain source palette**: `ui/Design.kt` + `res/values(-night)/colors.xml` (verified identical by `ThemeTest`)

## Non-Negotiable Contracts

1. **Upgrade safety**: Keep `applicationId = "cn.linkvault"`, release signing fingerprint (`SIGNING-CERT.txt`), Room schema compatibility (`v1..v5` in `app/schemas/cn.linkvault.VaultDb/`), and monotonically increasing `versionCode` when releasing.
2. **Backup & crypto compatibility**: Preserve JSON backup `v1`/`v2` reader compatibility, `.lvault` (`LVSECURE` v1) and note cipher (`LVNOTE` v1) binary layouts, and `Updater` fixed GitHub Release asset names (`latest.json`, `lian-cang-debug.apk`).
3. **Privacy & security**:
   - Never send network traffic unless triggered by an explicit user action or an enabled opt-in setting (`fetch`, `aiOn`, `analysisAuto`, `autoCheck`).
   - Enforce `https://` on all remote fetches; restrict authenticated AI `POST` redirects to the exact origin host; redact API keys from all surfaced error strings.
   - Never include secret notes (`Note.secret == true`) in plaintext exports or AI prompts; clear `KeySession` `CharArray` on `onStop` and keep `FLAG_SECURE` active while unlocked.
   - Keep `AndroidManifest.xml` permissions limited to `INTERNET` and `REQUEST_INSTALL_PACKAGES`, `allowBackup="false"`, and `FileProvider` scoped strictly to `cache/updates/`.

## Build & Verification Commands

Inside the builder container (`link-vault-dev` or `link-vault-arch-dev`, `ANDROID_HOME=/opt/android-sdk`, `/opt/gradle-8.9/bin/gradle`):

- Targeted fast test: `gradle --console=plain testDebugUnitTest --tests "cn.linkvault.ArchitectureContractTest"`
- Full verification gate: `gradle --no-daemon --console=plain testDebugUnitTest lintDebug assembleRelease`

Detailed rationale and module boundaries: see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
