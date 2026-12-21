## Context Pointers

- Architecture, threading, storage lifecycle, format matrix: `ARCHITECTURE.md`
- Domain terms & interface contracts: `GLOSSARY.md`
- Dev setup, scripts, CI gates, build tooling notes: `CONTRIBUTING.md`
- Module/import/Compose/`File` guardrails (enforced by Konsist): `app/src/test/java/com/tazztone/losslesscut/ArchitectureTest.kt`

## Verification

- Verify code changes with `./scripts/dev-scripts/project-verify.sh` or `./scripts/dev-scripts/gradle-test.sh <module> "*"` (keep quoted wildcard; `:core:domain` uses `:test`, Android modules use `:testDebugUnitTest`).
- Read-only reviews inspect the diff without running Gradle unless asked.
- Scripts use `~/.gradle` (or `GRADLE_USER_HOME` if set). In sandboxed runs, `~/.gradle` is mounted read-only (`.lck` errors); rerun Gradle commands with approved escalation.

## Unwritten Rules & Gotchas

- **Storage**: Konsist bans `java.io.File` in `:core:domain` and `:app/src/main/`; use SAF/`ContentResolver` for user media and app-private storage (`noBackupFilesDir`/`cacheDir`) in `:core:data` and `:engine`.
- **Native engine**: Serialize `MediaExtractor`/`MediaCodec`/`MediaMuxer` work on the single-threaded engine dispatcher; call `ensureActive()` in loops and rethrow `CancellationException` before generic catches.
- **Engine instrumented tests**: Place under `:engine/src/androidTest`; catch `UnsupportedOperationException` when finalizing `IS_PENDING=0` on SAF/FileProvider URIs.
- **UI/screenshot tests**: Wake device (`KEYCODE_WAKEUP` / `wm dismiss-keyguard`), keep screen active (`stay_on_while_plugged_in 7`), capture via `screencap -p` to `/sdcard/Download/`.
- **`UiAutomation.executeShellCommand()`**: Invokes `execvp` directly without a shell; wrap compound operators or pipes with `sh -c "..."`.
- **Localization**: Mirror every added/edited key in `values/strings.xml` inside `values-de/strings.xml` to avoid Android Lint `MissingTranslation` failures.
- **Stale bytecode cache**: On synthetic constructor `NoSuchMethodError` after data class signature changes, or phantom release-only `Unresolved reference` errors, run `./scripts/dev-scripts/project-clean.sh --all`.
- **Docs screenshots**: Use `./scripts/dev-scripts/generate-screenshots.sh`; it restores packages AGP uninstalls after tests.
- **Git & paths**: Check paths under `com/tazztone/losslesscut` before editing; inspect `git status` before staging; rerun `git add`/`git commit` with approved escalation if `.git/index.lock` is read-only.
- **Git exclusions**: `.gitignore` and `app/.gitignore` are intentionally absent (auto-deleted by external sync); rely on global `core.excludesfile` or `.git/info/exclude` and do not recreate them.
