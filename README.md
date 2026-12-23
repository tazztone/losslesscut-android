# LosslessCut (MP4)

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![API](https://img.shields.io/badge/API-29%2B-brightgreen.svg?style=flat)](https://android-arsenal.com/api?level=29)

**LosslessCut (MP4)** is an open-source Android app for **instant, lossless media trimming and merging**. It remuxes compatible codecs (**H.264, H.265, AAC**) into `.mp4` and `.m4a` containers directly without re-encoding.

<p align="center">
  <img src=".github/images/ic_banner.webp" width="400" alt="LosslessCut Banner">
</p>

## Key Features

### Zero-Loss Direct Bitstream Engine
- **Direct Muxing**: Trims and merges video (`.mp4`) and audio (`.m4a`) via native `MediaExtractor` and `MediaMuxer` with zero transcoding.
- **Batch Export & Merge**: Export multiple `KEEP` segments separately or merged in one pass.
- **Direct Media Sharing**: Share or open exported clips directly from the post-export sheet.
- **Smart Audio Extraction**: Routes audio-only exports to lossless `.m4a` files in `Music`.
- **Rotation Metadata**: Adjust orientation flags without re-encoding.

### Unified Editor Workflow
- **One Entry Point**: Load video or audio from the dashboard into one editor for trim, split, rotate, Smart Cut, and export.
- **Recent Sessions**: Resume dirty sessions from the dashboard while SAF source access remains valid.
- **Export Surface**: Combined/separate output, rotation metadata, and track selection in one modal.

### NLE Timeline & Ergonomics
- **Precision Timeline**: Up to 20x zoom with keyframe snapping and haptic feedback.
- **Frame-by-Frame Transport**: Drift-free single-frame step controls (`◄ 1f`, `1f ►`) and shortcuts (`,`, `.`, `Shift + Arrow`).
- **Multi-Track Audio Waveform**: Switch playback routing and waveforms via `[A1 ▾]` on multi-track media.
- **Anchored Actions**: Long-press inside a segment to split or delete at touch position; non-destructive Undo/Redo.
- **Adaptive & Accessible**: Responsive landscape sidebar, floating player overlay, and `ExploreByTouchHelper` support.

### Smart Cut Automated Detection
- **Silence Cut**: Detects quiet sections with ghost preview ranges and step sliders.
- **Visual Detection (Beta)**: pHash, SAD luminance delta, and contrast-normalized Laplacian variance for Scene, Black, Freeze, and Blur detection. Results are experimental.
- **Match Jumpers & Invert**: Prev/Next match navigation and instant Keep/Discard inversion.

### Privacy, SAF & Performance Cache
- **Scoped Storage**: SAF tree output and MediaStore integration with minimal permissions.
- **Analysis Cache**: App-private LRU cache for waveforms and visual analysis with configurable size and retention.
- **100% Offline**: Zero analytics, zero data collection, zero network permissions.

## Screenshots

### Editor & Timeline
<p align="center">
  <img src=".github/images/screenshot_landscape.webp" width="64%" alt="Main Editor Landscape">
  <img src=".github/images/screenshot_portrait.webp" width="28%" alt="Portrait Mode">
</p>

### Smart Cut & Automation
<p align="center">
  <img src=".github/images/screenshot_smart_cut_silence.webp" width="46%" alt="Silence Detection">
  <img src=".github/images/screenshot_smart_cut_visual.webp" width="46%" alt="Visual Detection">
</p>

### Dashboard & Settings
<p align="center">
  <img src=".github/images/screenshot_dashboard.webp" width="46%" alt="Dashboard Screen">
  <img src=".github/images/screenshot_settings.webp" width="46%" alt="Settings Screen">
</p>

## How It Works

1. **Probe**: Reads container bitstreams to extract stream metadata, tracks, and sync keyframes.
2. **Visualize**: Renders a zoomable timeline where keyframes act as snapping boundaries.
3. **Mux**: Copies original encoded samples directly to the output container.

## Getting Started

### Using the app
1. Tap **Load media** and select one or more compatible video or audio files.
2. Edit using trim, split, rotate, Smart Cut, and undo/redo.
3. Tap **Export** to choose combined/separate output, rotation metadata, and tracks.
4. Share, preview, or return home from the post-export sheet.
5. Leave the editor with unsaved changes to keep a recent session card; completed exports and discards clear it.

### Downloads

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%7B%22id%22%3A%22com.tazztone.losslesscut%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftazztone%2Flosslesscut-android%22%2C%22author%22%3A%22tazztone%22%2C%22name%22%3A%22LosslessCut%22%2C%22additionalSettings%22%3A%22%7B%7D%22%7D"><img src=".github/images/badge_obtainium.png" alt="Get it on Obtainium" height="48"></a>

1. **Obtainium (auto-updates):** New to Obtainium? [Install Obtainium first](https://obtainium.imranr.dev/) (free, open-source). Then tap the badge above on Android, confirm the import prompt, and tap **Install**. *(Manual fallback: add `https://github.com/tazztone/losslesscut-android` in Obtainium.)*
2. **Direct APK:** Prebuilt APK and AAB artifacts are published on [GitHub Releases](https://github.com/tazztone/losslesscut-android/releases/latest).

*If switching from an install signed with a different key (e.g. a Play Store build), uninstall first.*

### Development & Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md) for prerequisites, build commands, dev scripts, Konsist guardrails, CI verification gates, and release signing.

## Security Policy

Report vulnerabilities privately via [GitHub security advisories](https://github.com/tazztone/losslesscut-android/security/advisories/new). See [SECURITY.md](SECURITY.md).

## Roadmap

- [ ] **Smart Cut (Visual Detection)**: Refine Beta accuracy and performance.
- [ ] **Advanced Tags**: Title, artist, and creation-date metadata editing.
- [x] **Architectural Enforcement**: Konsist tests safeguarding module boundaries.
- [x] **Domain Purification**: Pure JVM `:core:domain` module.
- [x] **Modern Build**: Gradle Kotlin DSL and AGP 9.0.

## Documentation

- [Architecture & Technical Reference](ARCHITECTURE.md) — module layout, workflows, storage lifecycle, format matrix.
- [Domain Model & Glossary](GLOSSARY.md) — ubiquitous domain language and interface contracts.
- [Contributing Guide](CONTRIBUTING.md) — setup, dev scripts, CI gates, build tooling notes, release secrets.
- [Privacy Policy](docs/privacy.html) — SAF privacy model.

## License

Licensed under the **Apache License 2.0**. See [LICENSE](LICENSE) for details.
