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
- **Photos and videos** — videos are indexed from their first and last keyframes.
- **Audio files** — embedded from decoded audio (16 kHz PCM windows sampled across the track), so
  they show up in text search and find-similar alongside photos and videos, and play in the
  built-in viewer. Soundtracks inside videos are never indexed.
- **Documents** — PDF, DOCX, XLSX, TXT, Markdown, and JSON sources feed the same index, so
  documents appear in text search and obey the file-type filters. PDFs use the first ten pages
  (scanned pages are indexed as page images, without OCR), and documents open in your device's
  viewer.
- **Importable index** — the app doesn't ship an index. If you already have a vector database
  generated with this exact model (e.g. moved over from another install), import it from the
  overflow menu or the Index history screen and those items are searchable immediately with no
  re-embedding. Anything not covered simply indexes incrementally in the background.
- **On-device indexing** — a resumable background job embeds the whole library with
  EmbeddingGemma 2 (740M) via LiteRT-LM + MediaPipe `tasks-retrieval`, and stores vectors in a
  local SQLite vector store.
- **Works while indexing** — search results stream in as more of the library gets embedded;
  indexing politely pauses while you scroll and resumes automatically. An "Index in background"
  toggle decides whether it keeps running when you leave the app.
- **Expressive interface** — Material 3 Expressive throughout: a navigation drawer with a Home
  action, file-type filters (All / Photos / Videos / Audio) that stick across launches,
  folder-level include/exclude with Select all, and slide-to-select in the grids.
- **One-time model download** — the model (~462 MB) is fetched from HuggingFace on first launch
  with a resumable download and stored in the app's storage. No runtime network use after that.

## Requirements

- Android 12 (API 31) or newer.
- ~500 MB free storage for the model, plus space for the index (a few MB per 1,000 items).
- A GPU is used when available; GPUs known to be flaky with long vision kernels (certain Mali
  chips) automatically fall back to CPU.

## How it works

| Piece | Location |
| --- | --- |
| Model file management + resumable HF download | `app/src/main/java/com/sohamw03/mediasearch/data/ModelStore.kt` |
| Embedder (MediaPipe UniversalEmbedder, L2-normalized, 70 vision tokens, 256 ctx, audio via the model's audio encoder) | `.../embedding/OnDeviceEmbedder.kt` |
| Embedder + vector service registry | `.../retrieval/ModelProvider.kt` |
| Vector store + retrieval (SQLite via MediaPipe, cosine similarity) | `.../retrieval/SemanticRetrievalService.kt` |
| Device photo library access (MediaStore, thumbnails, video keyframes) | `.../photolibrary/PhotoLibraryService.kt` |
| Audio decoding (16 kHz mono PCM windows for embedding) | `.../photolibrary/AudioFileExtractor.kt` |
| Background indexing (WorkManager foreground worker) | `.../indexing/MediaIndexingWorker.kt` |
| Compose UI (library grid, search results, camera search, media viewer, index history, media sources) | `.../ui/` |

Embeddings are 768-dimensional float vectors, L2-normalized, stored as MediaPipe records
(`VF32` blob format) in `files/index/media_search_vectors.db`.

## Building

The app builds like a regular Gradle project (JDK 21, Android SDK with platform 37):

```bash
./gradlew :app:assembleDebug
```

This repository is also set up for building in a GitHub Codespace used purely as a build server
(no local Android SDK required). `scripts/Build-Apk.ps1` wipe-syncs the tree to the `media-search`
codespace over `gh codespace ssh`, runs Gradle there, and pulls the APK back to `dist/`:

```powershell
.\scripts\Build-Apk.ps1                 # debug APK
.\scripts\Build-Apk.ps1 -Task ":app:assembleRelease" -Label "media-search-release"
.\scripts\Build-Apk.ps1 -IncludeEmulatorAbis -Label "media-search-debug-x86"   # x86 emulator
```

Debug builds stay unminified for fast iteration. Release builds run R8 with code and resource
shrinking, optimization, and obfuscation. Normal debug and release APKs are ARM-only
(`arm64-v8a`, `armeabi-v7a`), which keeps them about 81 MB smaller. Add `-IncludeEmulatorAbis`
(wrapping `-PmediaSearchIncludeEmulatorAbis=true`) to include `x86`/`x86_64` for an emulator demo.

For a local Linux build without a Codespace, `scripts/Build-Apk-Wslc.ps1` builds in an Arch Linux
container through WSLc. The first run creates a reusable builder image; later runs reuse it and a
named Gradle cache volume, and the APK lands in `dist/` under the same labels:

```powershell
.\scripts\Build-Apk-Wslc.ps1
.\scripts\Build-Apk-Wslc.ps1 -Task ":app:assembleRelease" -Label "media-search-release"
```

## The model

The embedded model is pinned to a specific HuggingFace revision:

- Repo: `litert-community/embeddinggemma-2-740m-litert-lm`
- Revision: `86b903a293f96d042bb92e1b7af333d94114458f`
- File: `embeddinggemma-2-740m.litertlm` (484,622,336 bytes)

## License

Apache License 2.0. Portions of this codebase are derived from Google AI Edge Gallery
(Copyright 2025–2026 Google LLC) and retain the original license headers. See [LICENSE](LICENSE).
