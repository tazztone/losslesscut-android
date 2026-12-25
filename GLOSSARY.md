# LosslessCut Domain Model & Glossary

Ubiquitous domain terms, interfaces, and module seams. For architecture, workflows, and storage lifecycle, see [ARCHITECTURE.md](ARCHITECTURE.md).

## Core Editing Domain (`:core:domain`)

- **`EditingSession` (Aggregate Root)**: Manages active workspace state for one or more clips via `StateFlow<EditingSessionState>`.
  - Key mutations: `splitSegmentAt`, `updateSegmentBounds`, `finishSegmentBoundsEdit`, `toggleSegmentDiscard`, `resetClipSegments`, `addSegment`, `applySegments`, `reorderClips`, `undo`, `redo`.
  - Invariants: `MIN_SEGMENT_DURATION_MS = 100L`, `DEFAULT_HISTORY_LIMIT = 30`, single-clip discard guard, dirty tracking.
  - Persistence lives in `VideoEditingRepositoryImpl` (`:core:data`), outside this aggregate.
- **`MediaClip` & `TrimSegment`**: `MediaClip` represents an open media file (URI, duration, stream tracks, sync keyframes). `TrimSegment` is a `startMs..endMs` interval tagged `SegmentAction` (`KEEP` vs `DISCARD`).

## Smart Cut & Analysis Entities

- **`DetectionUtils.SilenceDetectionConfig`**: Parameters for silence detection (amplitude threshold, minimum silence duration, padding).
- **`VisualDetectionConfig`**: Parameters for visual frame analysis (`sampleIntervalFrames`, pHash difference, SAD luminance delta, contrast-normalized Laplacian variance thresholds).
- **`FrameAnalysis`**: Single-pass frame quality metrics (perceptual hash, luminance delta/sec, contrast-normalized Laplacian blur score with edge-density gating).
- **`WaveformResult`**: Decoded PCM amplitude vector with true RMS energy and perceptual scaling; keyed per audio stream track index.

## Engine & Storage Seams

- **`MuxingPipeline` (`:engine`)**: Internal pipeline encapsulating keyframe seeking, sample copying, PTS shifting, track validation, and `MediaMuxer` lifecycle behind `ILosslessEngine`.
- **`IAnalysisCache` / `AnalysisCacheImpl`**:
  - Domain interface (`:core:domain`): `getWaveform(clip, trackId)` / `saveWaveform`, `getFrameAnalysis(clip, sampleIntervalFrames)` / `saveFrameAnalysis`, `getCacheUsageBytes`, `clearCache`, `updateCachePolicy`.
  - Android implementation (`:core:data`): binary files in `noBackupFilesDir/analysis_cache` — waveforms at `_t${trackId ?: 0}_v3.bin` (`WAVEFORM_PAYLOAD_VERSION = 3`), visual frame analyses at `_${sampleIntervalFrames}f_v2.bin` (`VISUAL_PAYLOAD_VERSION = 2`) — with LRU byte cap and age expiry.
- **`IMediaFinalizer` / `MediaFinalizerImpl` / `StorageUtils`**:
  - `IMediaFinalizer`: Domain interface (`finalizeVideo(uri)`, `finalizeAudio(uri)`) decoupling `:engine` from MediaStore `IS_PENDING = 0` finalization and SAF handling.
  - `MediaFinalizerImpl` (`:core:data`): Hilt binding delegating `IMediaFinalizer` calls to `StorageUtils`.
  - `StorageUtils` (`:core:data`): SAF `DocumentFile` tree creation and MediaStore collection operations.

## UI Geometry (`:app/customviews`)

- **Timeline geometry (`CustomVideoSeeker` internals)**: View-coupled timestamp↔pixel mapping, zoom clamping (`1x..20x`), pan offsets, and hit-testing.
