# Contributing to LosslessCut (MP4)

Local setup, developer scripts, verification gates, build tooling notes, and release secrets for LosslessCut (Android). For architecture and domain terms, see [ARCHITECTURE.md](ARCHITECTURE.md) and [GLOSSARY.md](GLOSSARY.md).

---

## Quick Start

### Prerequisites
- **JDK 17 or 21**
- **Android SDK 36** (Target) / **29** (Min)
- **AGP 9.0+ / Gradle 9.2+** (exact versions in `gradle/libs.versions.toml` and `gradle/wrapper/gradle-wrapper.properties`)
- **ADB** (in system `PATH`)

### Building & Running
```bash
git clone https://github.com/tazztone/losslesscut-android.git
cd losslesscut-android

# Build debug APK
./gradlew assembleDebug

# Deploy & launch on connected device/emulator
./scripts/dev-scripts/adb-run-app.sh
```

---

## Developer Scripts (`./scripts/dev-scripts/`)

| Script | Command | Purpose |
| :--- | :--- | :--- |
| **Verification Gate** | `./scripts/dev-scripts/project-verify.sh` | Runs Detekt, unit tests, Lint, Kover HTML report, domain coverage gate, and release-manifest network-permission check in one Gradle invocation. |
| **Targeted Testing** | `./scripts/dev-scripts/gradle-test.sh <module> "*"` | Runs unit tests for a module (`:core:domain` uses `:test`; Android modules use `:testDebugUnitTest`). |
| **Screenshot Pipeline** | `./scripts/dev-scripts/generate-screenshots.sh [--dry-run \| --verify-only \| --clean]` | Captures, pulls, and converts documentation screenshots to WebP; restores packages uninstalled by AGP. |
| **Launch App** | `./scripts/dev-scripts/adb-run-app.sh` | Builds and launches the debug APK on a connected device. |
| **Smart Reinstall** | `./scripts/dev-scripts/adb-reinstall.sh` | Installs debug APK preserving data, falling back to clean reinstall on signature/version conflict. |
| **Logcat Stream** | `./scripts/dev-scripts/adb-logcat.sh` | Streams filtered logcat for `com.tazztone.losslesscut`. |
| **Clean Caches** | `./scripts/dev-scripts/project-clean.sh [--all]` | Cleans build outputs; `--all` / `--cache` also removes Gradle build/transform/jar caches under `${GRADLE_USER_HOME:-$HOME/.gradle}/caches/`. |

> [!NOTE]
> All scripts use your default Gradle home (`~/.gradle`), or `GRADLE_USER_HOME` if already set.

---

## Architectural Guardrails (Konsist)

Module and code boundaries are enforced automatically in unit tests by [ArchitectureTest.kt](app/src/test/java/com/tazztone/losslesscut/ArchitectureTest.kt) (9 rules):
- `:core:domain` has no `android.*`/`androidx.*` or `dagger.hilt.*` imports.
- `:app/src/main/` does not import `com.tazztone.losslesscut.engine.*` classes directly (`runtimeOnly(:engine)`).
- `:core:domain` and `:app/src/main/` do not import `java.io.File` at all (app-private `File` usage belongs in `:core:data` / `:engine`).
- `:app/customviews/` does not import Compose; Compose imports outside `/ui/compose/` are restricted to `ComposeView` and `ViewCompositionStrategy`.
- `:engine` does not import `StorageUtils` or `com.tazztone.losslesscut.data.*`.
- Production `*UseCase` classes reside in `..domain.usecase..`, and top-level classes there end in `UseCase` (except `VisualSegmentFilter`).

---

## Verification & CI Gates

### Local Verification (`./scripts/dev-scripts/project-verify.sh`)
Enable the pre-commit Detekt hook (runs only when `.kt`/`.kts` files are staged): `git config core.hooksPath .githooks`.

Runs these Gradle tasks in a single `./gradlew` invocation, then inspects the merged release manifest:
1. `detekt`
2. `testDebugUnitTest`
3. `lint`
4. `koverHtmlReport`
5. `:core:domain:koverVerify` (≥80% line coverage)
6. `:app:processReleaseMainManifest` + grep failing if `INTERNET` or `ACCESS_NETWORK_STATE` appears in the merged release manifest

### GitHub Actions CI (`.github/workflows/ci.yml`)
Runs on `main` pushes and PRs (JDK 21, Zulu):
1. Validate Gradle wrapper (`gradle/actions/wrapper-validation`)
2. Guard tracked sensitive/build paths (`git ls-files` rejects `.gradle/`, `*.keystore`, `*.jks`, `keystore.properties`, `local.properties`, `google-services.json`)
3. `./gradlew test koverXmlReport`
4. `./gradlew :core:domain:koverVerify`
5. `./gradlew lintDebug`
6. `./gradlew detekt`

---

## Build Tooling Notes

Exact dependency and SDK versions live in [`gradle/libs.versions.toml`](gradle/libs.versions.toml), Gradle version in [`gradle/wrapper/gradle-wrapper.properties`](gradle/wrapper/gradle-wrapper.properties), and active flags in [`gradle.properties`](gradle.properties).

- **Notable flag rationale**:
  - `android.disallowKotlinSourceSets=true`: enabled for KSP 2.3.5 / AGP 9.0 compatibility.
  - `org.gradle.configuration-cache=true`, `parallel=true`, `caching=true`: verified speed optimizations.
  - `-Xshare:off` (in `org.gradle.jvmargs`): suppresses OpenJDK CDS noise warnings.
- **Known compatibility warnings**:
  - `ReportingExtension.file(String)` deprecation from Detekt 1.23.8 — pending Detekt 2.0 stable.
  - Gradle 10 incompatibility notice from plugin internals — pending AGP 9.1 stable.
- **Open upgrades**:
  - [ ] AGP 9.1 stable
  - [ ] Detekt 2.0 stable

---

## Release Pipeline & Keystore Secrets

Production release tags (`v*`) and manual dispatches run via `.github/workflows/release.yml` using GitHub Repository Secrets. On manual dispatch, `version_name` is optional (defaults to `YYYY.MM.DD-HHMMSS`; when provided, it must match semver). The workflow loads secrets into step `env:` and passes `-PstorePassword`, `-PkeyAlias`, and `-PkeyPassword` to Gradle; `app/build.gradle.kts` reads `-P` properties first and falls back to environment variables.

| Secret Name | Description |
| :--- | :--- |
| **`ANDROID_KEYSTORE_BASE64`** | Base64-encoded release keystore (`base64 -w 0 app/release.keystore`). |
| **`ANDROID_KEYSTORE_PASSWORD`** | Keystore password. |
| **`ANDROID_KEY_ALIAS`** | Key alias inside the keystore. |
| **`ANDROID_KEY_PASSWORD`** | Key alias password. |
| **`GOOGLE_PLAY_SERVICE_ACCOUNT_JSON`** | Service Account JSON for Google Play publishing. |

```bash
base64 -w 0 app/release.keystore | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD -b"YOUR_STORE_PASSWORD"
gh secret set ANDROID_KEY_ALIAS -b"YOUR_KEY_ALIAS"
gh secret set ANDROID_KEY_PASSWORD -b"YOUR_KEY_PASSWORD"
gh secret set GOOGLE_PLAY_SERVICE_ACCOUNT_JSON < /path/to/service_account.json
```
