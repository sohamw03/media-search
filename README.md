# Media Search

A standalone Android app that turns your local library into a semantic search index — entirely
on-device. Search by text, voice, similar photos or documents, or point your camera at something to
find matching photos, videos, audio, and documents.

<p><a href="https://github.com/sohamw03/media-search/releases/latest/download/media-search-release.apk"><img src="docs/download-apk.svg" alt="Download the latest APK" width="180" height="48"></a></p>

This app was initially extracted and adapted from the **Smart Album** feature of
[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (Apache License 2.0). Reused
files retain their original license headers.

## Demo

<p><img src="docs/demo.webp" alt="Offline semantic search demo in Airplane Mode" width="280" /></p>

## Screenshots

| Library | Semantic Search | File Preview | Media Sources |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.webp" alt="Home library grid" width="210" /> | <img src="docs/screenshots/search.webp" alt="Multimodal semantic search results" width="210" /> | <img src="docs/screenshots/file-preview.webp" alt="In-app media file preview" width="210" /> | <img src="docs/screenshots/sources.webp" alt="Unified expandable folder browser" width="210" /> |

## Features

- **Multimodal search** — search with natural-language text ("beach at sunset", "receipt", "my
  dog"), voice input, image/document attachments (up to 8 mixed seeds), or live camera search.
- **Photos, videos, and audio** — photos are embedded directly; videos use 3–14 sampled keyframes
  (denser near the start and end); standalone audio files are embedded from 8-second 16 kHz PCM
  windows and play in the built-in viewer. Audio tracks inside videos are never indexed.
- **Documents** — PDF, DOCX, XLSX, TXT, Markdown, and JSON feed the same semantic index:
  - PDFs index up to the first 10 pages (scanned pages are indexed as page images, no OCR).
  - Image-only Word (`.docx`) files fall back to indexing up to 10 embedded images.
  - SVGs and password-protected PDFs are silently skipped.
  - TXT, Markdown, and JSON open in an immersive in-app preview with text selection, find-similar,
    share, open-with, and file details; other documents open via Android's native handler.
- **Unified folder browser** — an expandable folder tree on the Media sources page with per-folder
  counts, search, branch selection on long-press, a pinned enabled summary, and staged Apply. New
  folders start Off; turning a folder Off parks its vectors in a sidecar database so turning it
  back On restores them instantly without re-embedding.
- **Index management** — view the active index, switch between saved indexes, import/export `.db`
  indexes (importing automatically parks vectors for turned-off folders), or rebuild from scratch.
- **On-device indexing & live progress** — a resumable background worker embeds your library with
  EmbeddingGemma 2 (740M) via LiteRT-LM and MediaPipe `tasks-retrieval`. The drawer progress card
  expands to show the current folder and a live thumbnail strip (photos, videos, audio album art,
  and documents), sharing per-item progress with a non-silent notification (and Android 16+ Live
  Updates support).
- **Works while indexing** — search works immediately against already-indexed items; indexing pauses
  while scrolling and respects a background-indexing toggle.
- **Material 3 Expressive UI** — navigation drawer, persistent file-type filters (All / Photos /
  Videos / Audio / Documents), slide-to-select, predictive back, and find-similar from multi-item
  selections.
- **One-time model download** — fetches the embedding model (~462 MB) from HuggingFace on first
  launch with resumable download support. No network access is used for search or indexing
  afterwards.

## Requirements

- Android 12 (API 31) or newer (Android 16 / API 36+ for promoted Live Update notifications).
- **All files access** (`MANAGE_EXTERNAL_STORAGE`) — the single storage permission used to browse
  folders and index media and documents.
- ~500 MB free storage for the model, plus space for the vector index (a few MB per 1,000 items).
- Uses GPU acceleration when available, automatically falling back to CPU on GPUs with known vision
  kernel issues.

## Architecture

| Component | Location |
| --- | --- |
| Model download & storage | `app/src/main/java/com/sohamw03/mediasearch/data/ModelStore.kt` |
| On-device embedder (512-token text, vision, audio) | `.../embedding/OnDeviceEmbedder.kt` |
| Vector store & cosine retrieval | `.../retrieval/SemanticRetrievalService.kt` |
| Per-version parked vectors & sidecars | `.../retrieval/ParkedRecordStore.kt`, `.../data/IndexSidecars.kt` |
| Unified folder tree & On/Off state | `.../sources/FolderSourceService.kt`, `FolderTree.kt` |
| MediaStore access, keyframes & audio windows | `.../photolibrary/PhotoLibraryService.kt` |
| Document discovery, extraction & chunking | `.../documents/DocumentLibraryService.kt`, `DocumentTextExtractor.kt` |
| Background indexing worker & planner | `.../indexing/MediaIndexingWorker.kt`, `IndexingPlanner.kt` |
| Jetpack Compose UI (Material 3 Expressive) | `.../ui/` |

Embeddings are 768-dimensional L2-normalized float vectors stored in a local SQLite vector store
(`files/index/media_search_vectors.db`), with per-index sidecars (parked vectors, fingerprints,
document metadata, and unreadable item logs) under `files/index/sidecars/<versionId>/`.

## Building

Requires **JDK 21** and **Android SDK 37** (Android Gradle Plugin 9.1, Gradle 9.3).

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest
```

Release builds run R8 code shrinking, optimization, obfuscation, and resource shrinking. By default,
APKs bundle ARM ABIs (`arm64-v8a`, `armeabi-v7a`); pass `-PincludeEmulatorAbis=true` to include
`x86`/`x86_64` for local emulator testing.

Optional helper scripts for containerized / Codespaces builds live under `scripts/`.

## The model

The embedding model is pinned to a specific HuggingFace revision:

- Repo: `litert-community/embeddinggemma-2-740m-litert-lm`
- Revision: `86b903a293f96d042bb92e1b7af333d94114458f`
- File: `embeddinggemma-2-740m.litertlm` (484,622,336 bytes)

## License

Apache License 2.0. Portions of this codebase are derived from Google AI Edge Gallery
(Copyright 2025–2026 Google LLC) and retain their original license headers. See [LICENSE](LICENSE).
