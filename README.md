# Media Search

A standalone Android app that turns your library into a semantic search index — entirely
on-device. Type words, pick a similar photo, or point your camera at something, and Media Search
finds matching photos, videos, audio, and documents.

This app is extracted and adapted from the **Smart Album** feature of
[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (Apache License 2.0). The
original implementation lives under
`Android/src/app/src/main/java/com/google/ai/edge/gallery/customtasks/smartalbum` in that
repository; reused files in this project keep their original license headers.

## Features

- **Text search** — describe what you're looking for ("beach at sunset", "receipt", "my dog").
- **Search by photo** — pick any image and find visually similar items in your library.
- **Live camera search** — point the camera around and watch matches appear in real time.
- **Photos and videos** — photos are embedded directly; videos use 3-14 sampled keyframes, denser
  near the start and end of the clip.
- **Audio files** — embedded from 16 kHz PCM windows sampled across the track, so they show up in
  text search and find-similar alongside photos and videos, and play in the built-in viewer.
  Soundtracks inside videos are never indexed.
- **Documents** — PDF, DOCX, XLSX, TXT, Markdown, and JSON feed the same index, so documents appear
  in text search and obey the file-type filters. PDFs use the first ten pages (scanned pages are
  indexed as page images, without OCR). TXT/Markdown/JSON open in an immersive in-app preview with
  selection, find-similar, share, open-with, and file details; other documents keep the system
  chooser.
- **One folder browser** — the Media sources page lists every folder that holds indexable content
  as a tile. Turn folders On or Off, stage the changes, then Apply. New folders start Off; tiles
  count direct children only and cover up to six levels below each volume, skipping `Android/data`,
  `Android/obb`, dot-directories, `LOST.DIR`, and app caches. Missing media is scanned into
  MediaStore automatically.
- **Index page** — a hero card for the active index, other saved indexes you can switch to,
  Import/Export, and a single destructive "Rebuild from scratch" (light error-container tint) that
  wipes vectors, baselines, the couldn't-read list, and parked embeddings before re-indexing.
- **Cached embeddings** — turning a folder Off parks its vector rows instead of deleting them.
  Turning it back On restores them instantly with no re-embedding. A three-dot action can prune the
  sidecar after a warning.
- **On-device indexing** — a resumable background job embeds the whole library with EmbeddingGemma 2
  (740M) via LiteRT-LM + MediaPipe `tasks-retrieval`, and stores vectors in a local SQLite vector
  store. Progress is per item and shared by the notification and the app UI.
- **Works while indexing** — search results stream in as more of the library gets embedded;
  indexing politely pauses while you scroll and resumes automatically. A background-indexing toggle
  decides whether it keeps running when you leave the app.
- **Expressive interface** — Material 3 Expressive throughout: a navigation drawer, combinable
  file-type filters (All / Photos / Videos / Audio / Documents) that stick across launches,
  slide-to-select, find-similar from a document selection, and predictive back.
- **One-time model download** — the model (~462 MB) is fetched from HuggingFace on first launch
  with a resumable download and stored in the app's storage. No runtime network use after that.

## Requirements

- Android 12 (API 31) or newer.
- **All files access** (`MANAGE_EXTERNAL_STORAGE`). It is the single storage permission: without it
  the app cannot list folders or index anything. No `READ_MEDIA_*` permissions are requested.
- ~500 MB free storage for the model, plus space for the index (a few MB per 1,000 items).
- A GPU is used when available; GPUs known to be flaky with long vision kernels (certain Mali
  chips) automatically fall back to CPU.

## How it works

| Piece | Location |
| --- | --- |
| Model file management + resumable HF download | `app/src/main/java/com/sohamw03/mediasearch/data/ModelStore.kt` |
| Embedder (512-token signatures, 70 vision tokens, split-and-merge fallback, audio encoder) | `.../embedding/OnDeviceEmbedder.kt` |
| Embedder + vector service registry | `.../retrieval/ModelProvider.kt` |
| Vector store + retrieval (SQLite via MediaPipe, cosine similarity) | `.../retrieval/SemanticRetrievalService.kt` |
| Parked rows for folders turned off | `.../retrieval/ParkedRecordStore.kt` |
| Unified folder discovery and On/Off state | `.../sources/FolderSourceService.kt` |
| MediaStore access (files table, thumbnails, video keyframes) | `.../photolibrary/PhotoLibraryService.kt` |
| Document walk, stable IDs, extraction, code-point-safe chunking | `.../documents/DocumentLibraryService.kt`, `DocumentTextExtractor.kt` |
| Background indexing (WorkManager foreground worker) | `.../indexing/MediaIndexingWorker.kt` |
| Compose UI (grid, search, camera, media viewer, text preview, Index, Media sources) | `.../ui/` |

Embeddings are 768-dimensional float vectors, L2-normalized, stored as MediaPipe records
(`VF32` blob format) in `files/index/media_search_vectors.db`. Folder-specific parked rows live in
`files/index/parked_records.db`.

## Building

The primary build path is the `media-search` Codespace through `scripts/Build-Apk.ps1` when the
owner's Codespace quota allows it. When the monthly quota is exhausted, the local Arch Linux
container through WSLc takes over. Neither needs an Android SDK on Windows; the APK lands in
`dist/`:

```powershell
.\scripts\Build-Apk.ps1
.\scripts\Build-Apk.ps1 -Task ":app:assembleRelease" -Label "media-search-release"
```

```powershell
.\scripts\Build-Apk-Wslc.ps1
.\scripts\Build-Apk-Wslc.ps1 -Task ":app:assembleRelease" -Label "media-search-release"
```

The first WSLc run creates a reusable builder image with JDK 21 and Android SDK 37; later runs reuse
it and a named Gradle cache volume. Pass `-RebuildImage` after changing the scripted image. Release
builds run R8 with code and resource shrinking, optimization, and obfuscation; debug builds stay
unminified. Normal APKs are ARM-only (`arm64-v8a`, `armeabi-v7a`); add `-IncludeEmulatorAbis` for an
x86/x86_64 emulator build. Release APKs are delivered through Taildrop and replace the GitHub
`v0.1.0` release asset.

For local emulator testing, `scripts\Launch-Emulator.ps1` runs the native Windows
`media_native_api35` AVD on port 5556 (WHPX, windowed, data in `D:\Android\avd`). The Windows
Android SDK exists only for that emulator; builds still run in the Codespace or WSLc.

## The model

The embedded model is pinned to a specific HuggingFace revision:

- Repo: `litert-community/embeddinggemma-2-740m-litert-lm`
- Revision: `86b903a293f96d042bb92e1b7af333d94114458f`
- File: `embeddinggemma-2-740m.litertlm` (484,622,336 bytes)

## License

Apache License 2.0. Portions of this codebase are derived from Google AI Edge Gallery
(Copyright 2025–2026 Google LLC) and retain the original license headers. See [LICENSE](LICENSE).
