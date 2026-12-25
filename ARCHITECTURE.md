# LosslessCut Architecture & Technical Reference

System architecture, module layout, workflows, storage lifecycle, and format compatibility for LosslessCut (Android). Domain terminology and interface contracts live in [GLOSSARY.md](GLOSSARY.md).

---

## 1. System Architecture

MVVM + Clean Architecture with Kotlin Coroutines/Flows and native Android media processing.

```
                          ┌───────────────────────────────────────────┐
                          │                   :app                    │
                          │   (UI, Fragments, Jetpack ViewModels)     │
                          └──────┬─────────────────────────────┬──────┘
                                 │                             │
                      runtimeOnly│                             │
                                 ▼                             ▼
                          ┌──────────────┐             ┌──────────────┐
                          │   :engine    │             │  :core:data  │
                          │(Media Engine)│             │(Repositories)│
                          └──────┬───────┘             └──────┬───────┘
                                 │                            │
                                 └──────────────┬─────────────┘
                                                │
                                                ▼
                          ┌───────────────────────────────────────────┐
                          │               :core:domain                │
                          │ (Pure JVM Library: Use Cases & Models)    │
                          └───────────────────────────────────────────┘
```

### Technology Stack
- **Languages**: Kotlin 2.2+, Gradle Kotlin DSL (`.gradle.kts`)
- **Media Processing**: Native `MediaExtractor`, `MediaMuxer` (`:engine`); Media3 / ExoPlayer (playback UI in `:app`)
- **DI / Boundaries**: Domain interfaces (`ILosslessEngine`, `IVideoEditingRepository`, `IMediaFinalizer`, `IAnalysisCache`) bound via Hilt
- **SDK Targets**: Min SDK 29 (Android 10), Target SDK 36 (Android 16 / "Baklava")
- **Build System**: See `gradle/libs.versions.toml` and `CONTRIBUTING.md` (`Build Tooling Notes`)

---

## 2. Guardrails & Behavioral Invariants

Import/module boundaries (pure JVM `:core:domain`, `:app` `runtimeOnly(:engine)`, `java.io.File` banned in `:core:domain` and `:app/src/main/`, Compose confinement, engine→data isolation, use-case package/naming) are enforced automatically by Konsist in [ArchitectureTest.kt](app/src/test/java/com/tazztone/losslesscut/ArchitectureTest.kt).

Behavioral invariants not checked by Konsist:
- **Single-threaded native engine**: Serialize all `MediaExtractor`, `MediaCodec`, and `MediaMuxer` calls on the dedicated single-threaded engine dispatcher.
- **Cooperative cancellation**: Call `ensureActive()` inside native decode/extract loops and rethrow `CancellationException` before generic catches so resources release immediately.
- **Finalization order**: Stop/release `MediaMuxer` and close the output descriptor before calling `IMediaFinalizer` (`IS_PENDING = 0`); remove incomplete outputs on failure where providers allow it.

---

## 3. Project Structure

- **`:app`** — Android UI & presentation (`com.tazztone.losslesscut`):
  - `ui/`: Dashboard/editor activities and fragments (`MainActivity`, `VideoEditingActivity`, `EditorFragment`), playback (`PlayerManager`), orientation (`RotationManager`), and keyboard shortcuts (`ShortcutHandler`).
  - `ui/editor/`: Editor delegates, export dialog presenter, and Smart Cut overlay controllers.
  - `ui/compose/`: Isolated Compose screens/sheets (`dashboard/`, `export/`, `loading/`, `settings/`, `theme/`).
  - `customviews/`: Modular timeline view (`CustomVideoSeeker`, renderer, ghost renderer, touch handler, accessibility helper).
  - `viewmodel/`: `VideoEditingViewModel`, `SettingsViewModel`, `ExportController`, `WaveformController`, and UI state mappers.
  - `util/`: `:app`-level `UiText` and view extensions.
- **`:core:domain`** — Pure JVM library (`com.tazztone.losslesscut.domain`):
  - `session/`: `EditingSession` aggregate root.
  - `model/`: Immutable domain models and utilities (`MediaClip`, `TrimSegment`, `FrameAnalysis`, `VisualDetectionConfig`, `WaveformResult`, `DetectionUtils`, `UiText`).
  - `usecase/`: Application workflows (`ExportUseCase`, `SilenceDetectionUseCase`, `SegmentDetectorUseCase`, `ClipManagementUseCase`, `SessionUseCase`, `ExtractSnapshotUseCase`, `VisualSegmentFilter`).
  - `engine/`, `repository/`, `cache/`, `di/`: Boundary interfaces (`ILosslessEngine`, `IVideoEditingRepository`, `IMediaFinalizer`, `IAnalysisCache`, `AudioDecoder`) and dispatcher qualifiers.
- **`:engine`** — Native Android media engine (`com.tazztone.losslesscut.engine`):
  - `muxing/`: `MuxingPipeline`, `ExtractorSampleCopier`, `MuxerWriter`, `MergeValidator`, `SegmentGapCalculator`, `TrackInspector`, `SampleTimeMapper`, `MediaDataSource`.
  - Top-level: `LosslessEngineImpl`, `LosslessEngineHelper`, `VisualAlgorithms`, `VisualSegmentDetectorImpl`, `AudioWaveformExtractor`, `AudioDecoderImpl`, `EngineModule`.
- **`:core:data`** — Android data & DI implementations (`com.tazztone.losslesscut`):
  - `data/`: `VideoEditingRepositoryImpl`, `AnalysisCacheImpl`, `AppPreferences` (DataStore).
  - `utils/`: `StorageUtils` (SAF / MediaStore).
  - `di/`: `MediaFinalizerImpl`, `DispatchersModule`, `RepositoryModule`.

---

## 4. Component Blueprint

### Custom Timeline Seeker (`CustomVideoSeeker`)
- **Performance**: `LruCache` waveform bitmap tile caching (2048px tiles) avoids per-frame canvas line rendering during scrubbing.
- **Interactivity**: Multi-touch zoom (up to 20x), top-anchored segment edge drag handles (avoiding system gesture conflicts), auto-panning, split-line preview, and long-press delete/split actions (resolves `KEEP` segments before playhead when overlapping).
- **Accessibility**: Virtual view hierarchy via `ExploreByTouchHelper` (`SeekerAccessibilityHelper`).

### Smart Cut Detection
- **Silence Detection**: Computes RMS energy from raw PCM amplitudes (`AudioWaveformExtractor`).
- **Visual Detection (Beta)**: Frame-step sampling (`sampleIntervalFrames`, `decodedFrameIndex % sampleIntervalFrames == 0`) with Kotlin-native pHash, SAD luminance delta/sec, and contrast-normalized Laplacian variance ($\frac{\text{Laplacian Variance}}{(\text{Mean Luma}/255.0)^2 + 0.05}$) using area-average box downsampling. Flat/textureless frames below `MIN_EDGE_DENSITY_RATIO` (`0.08`) return a baseline variance (`10000.0`) to suppress false blur matches. Freeze ranges backdate start timestamps to $t_{i-1}$. Includes post-EOS timeout protection (`MAX_EOS_TIMEOUTS`). Accuracy and performance remain experimental.
- **Match Navigation**: `btnPrevMatchSilence` / `btnNextMatchSilence` and `btnPrevMatchVisual` / `btnNextMatchVisual` jump the playhead across detected preview ranges.
- **Segment Application**: `SilenceDetectionUseCase.applyDetectionRanges()` intersects newly detected ranges with existing `TrimSegment` bounds to preserve prior trims.

### State Management & Session Lifecycle
- **`VideoEditingViewModel`**: UDF state machine emitting one-shot events via `Channel<VideoEditingEvent>` with undo/redo stacks backed by `EditingSession`.
- **Multi-Track Audio Switching**: `WaveformController` and `VideoEditingViewModel` switch ExoPlayer track routing and reload/cache track-specific waveforms.
- **Frame-by-Frame Stepping**: `PlayerManager.seekToFrame(direction)` computes discrete frame indices ($\text{round}(pos \times fps / 1000) \pm 1$) to prevent millisecond drift.
- **Keyboard Shortcuts (`ShortcutHandler`)**: `SPACE` play/pause, `I`/`O` segment bounds (keyframe-snapped), `S` split, `R` restore, `,` / `.` and `Shift + LEFT/RIGHT` single-frame step, `Alt + LEFT/RIGHT` nudge, `LEFT`/`RIGHT` keyframe seek.
- **Launch & Resume**: `MainActivity` hosts Compose `MainDashboardScreen` (SplashScreen, edge-to-edge, Settings, **Load media**). Opens, shares, and recent-session cards all route to `VideoEditingActivity`. Dirty state persists on stop (up to 5 recent sessions); unavailable, discarded, or exported sessions are removed.
- **Export Flow**: `ExportOptionsDialogPresenter` groups combined/separate output, inline rotation metadata, track selection, and optional post-export trash/deletion. `ExportSuccessBottomSheetDialogFragment` shows preview cards with direct share/open actions.

```mermaid
flowchart TD
    Domain["EditingSession Aggregate (:core:domain)"] -->|Emits EditingSessionState| StateFlow["StateFlow in VideoEditingViewModel"]
    StateFlow -->|Exposes UI State| Fragment["EditorFragment UI Container"]
    Fragment -->|Updates Geometry & Handles| Seeker["CustomVideoSeeker Timeline View"]
    Fragment -->|Controls Playback| Player["PlayerManager (ExoPlayer)"]
```

---

## 5. Storage Architecture & Caches

LosslessCut writes output media directly to destination URIs without full temp copies on shared storage:

```
              [StorageUtils.createMediaOutputUri]
                               │
               ┌───────────────┴───────────────┐
               ▼                               ▼
     [Custom SAF Tree URI]          [MediaStore Collection]
    (DocumentFile.createFile)       (IS_PENDING = 1 API 29+)
               │                               │
               └───────────────┬───────────────┘
                               ▼
                 [MuxingPipeline writes to URI's
                     ParcelFileDescriptor]
                               │
                               ▼
           [IMediaFinalizer -> MediaFinalizerImpl]
                   (Set IS_PENDING = 0)
```

- **SAF Fallback**: Custom directory preferences create output files via `DocumentFile.fromTreeUri()`.
- **MediaStore Lifecycle**: Public collections set `IS_PENDING = 1` during writes and `0` on completion.
- **Non-MediaStore URIs**: `MediaFinalizerImpl` catches `UnsupportedOperationException` when setting `IS_PENDING = 0` on SAF/FileProvider URIs.

### Analysis Cache (`noBackupFilesDir/analysis_cache`)
Versioned binary payloads (see [GLOSSARY.md](GLOSSARY.md) for file names/versions) written atomically:
- Keys include source URI, media metadata, and analysis parameters so changed clips/configs never reuse stale data.
- Reads refresh access time; expired entries are evicted by age, then LRU down to the configured byte cap.
- Settings persist max size (50–1024 MiB / 1 GiB) and retention (1–90 days); clearing never affects source media or editing sessions.

### Editing Session Persistence (`noBackupFilesDir/editing_sessions`)
`VideoEditingRepositoryImpl` stores serialized clip state and a recency index (capped at 5 sessions) under app-private storage. Source files remain user-owned SAF/`ContentResolver` URIs. Sessions are removed on discard, completed export, or unreadable source URI.

---

## 6. Key Media Workflows

### Lossless Cut / Export Flow
```mermaid
sequenceDiagram
    autonumber
    participant UI as EditorFragment / ViewModel
    participant UC as ExportUseCase
    participant Repo as IVideoEditingRepository
    participant Store as StorageUtils
    participant Engine as LosslessEngineImpl / MuxingPipeline
    participant Fin as IMediaFinalizer
    participant Share as ExportSuccessBottomSheet

    UI->>UC: execute(params)
    UC->>Repo: createMediaOutputUri(fileName, isAudio)
    Repo->>Store: SAF tree doc or MediaStore (IS_PENDING = 1)
    Store-->>UC: outputUri
    UC->>Repo: executeLosslessCut(inputUri, outputUri, startMs, endMs, ...)
    Repo->>Engine: executeLosslessCut(...)
    Engine->>Engine: Seek SEEK_TO_NEXT_SYNC, copy samples (startMs <= PTS <= endMs)
    Engine->>Engine: Close MediaMuxer & output descriptor
    Engine->>Fin: finalizeVideo(outputUri) / finalizeAudio(outputUri)
    Fin-->>Engine: Done (IS_PENDING = 0 where supported)
    Engine-->>UC: Cut outcome (cleanupOutputs on failure/cancel)
    UC-->>UI: Result (output URIs)
    UI->>Share: Present Share / Open Sheet
```

### Multi-Clip Merging Flow
```mermaid
sequenceDiagram
    autonumber
    participant Engine as LosslessEngineImpl / MuxingPipeline
    participant Val as MergeValidator
    participant Calc as SegmentGapCalculator
    participant Muxer as MuxerWriter
    participant Fin as IMediaFinalizer

    Engine->>Val: validateCodec / validateTrack(inputClips)
    Val-->>Engine: Stream & codec parameters match
    Engine->>Calc: calculateGapUs(...)
    loop Each Media Segment
        Engine->>Muxer: Write samples with shifted PTS
    end
    Engine->>Muxer: Close MediaMuxer & output descriptor
    Engine->>Fin: finalizeVideo(outputUri) / finalizeAudio(outputUri)
```

---

## 7. Format Compatibility Matrix

LosslessCut operates strictly at the **container & bitstream level** via Android `MediaMuxer`:

| Category | Lossless Direct Support | Notes |
| :--- | :--- | :--- |
| **Output Containers** | `.mp4`, `.m4a` (audio-only) | Transcoding formats (MP3, FLAC, VP9) excluded for zero loss. |
| **Video Codecs** | **H.264 (AVC)**, **H.265 (HEVC)** | H.263, MPEG-4 Visual where container allows. |
| **Audio Codecs** | **AAC (LC, HE)** | AMR-NB, AMR-WB supported natively. |
| **Input Containers** | `.mp4`, `.m4a`, `.mov`, `.mkv`* | \*Remuxable to MP4 without re-encoding if codecs match. |

Rotation metadata is supported inline during export. Generic title/artist/creation-date tag editing is not implemented yet.

---

## 8. Verification Scope & Risk Tiers

Commands, Konsist rules, CI/coverage gates, and device-test caveats live in [CONTRIBUTING.md](CONTRIBUTING.md) and [AGENTS.md](AGENTS.md).

| Risk Tier | Scope | Required Verification |
| :--- | :--- | :--- |
| **Low** | Docs, comments, formatting | Link/reference check; skip Gradle unless requested. |
| **Medium** | UI, Smart Cut algorithms, `EditingSession`, ViewModel logic | Targeted module tests via `gradle-test.sh` + `./scripts/dev-scripts/project-verify.sh`. |
| **High** | `:engine` muxing pipeline, `StorageUtils`, remuxing, MediaStore finalization | Full `project-verify.sh`, `:engine:connectedDebugAndroidTest` SAF write check, single-thread `MediaMuxer` check. |
