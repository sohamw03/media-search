# Media Search

[![GitHub Downloads](https://img.shields.io/github/downloads/sohamw03/media-search/total?style=flat-square&logo=github&label=downloads&labelColor=18181b&color=60a5fa)](https://github.com/sohamw03/media-search/releases)

Offline semantic search for Android. Search your local photos, videos, audio, and documents by
meaning using text, voice, similar files, or live camera. After a one-time model download, the app
never uses the network.

<p>
  <a href="https://github.com/sohamw03/media-search/releases/latest/download/media-search-release.apk"><img src="docs/download-apk.svg" alt="Download the latest APK" width="180" height="48"></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.sohamw03.mediasearch%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsohamw03%2Fmedia-search%22%2C%22author%22%3A%22sohamw03%22%2C%22name%22%3A%22Media%20Search%22%7D"><img src="docs/badge_obtainium.png" alt="Get it on Obtainium" height="48"></a>
</p>

## Demo

<p><img src="docs/demo.webp" alt="Offline semantic search demo in Airplane Mode" width="280" /></p>

*Recorded in Airplane Mode: natural-language search across photos and documents, in-app preview, Find Similar, and per-folder indexing controls.*

## Screenshots

| Library | Semantic Search | File Preview | Media Sources |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.webp" alt="Home library grid" width="210" /> | <img src="docs/screenshots/search.webp" alt="Multimodal semantic search results" width="210" /> | <img src="docs/screenshots/file-preview.webp" alt="In-app media file preview" width="210" /> | <img src="docs/screenshots/sources.webp" alt="Unified expandable folder browser" width="210" /> |

## Features

- **Multimodal search:** Query by natural-language text, voice clip, up to 10 mixed photo or
  document seeds, or live camera.
- **Photos, videos, and audio:** Photos embed directly, videos sample 3 to 14 keyframes, and
  standalone audio files index in 8-second windows. Video audio tracks are ignored.
- **Documents:** Supports PDF, DOCX, XLSX, TXT, Markdown, and JSON. PDFs index up to the first 10
  pages; text extraction runs on Android 15+, while Android 12 to 14 and scanned pages index pages
  as images. Image-only `.docx` files fall back to up to 10 embedded images. SVGs are ignored and
  password-protected PDFs are skipped.
- **Built-in viewers:** Full-screen viewer for photos, videos, and audio, plus an in-app text
  preview for TXT, Markdown, and JSON. Other document types open with Android's system chooser.
- **Unified folder browser:** Expandable folder tree with search, long-press branch selection, and
  per-folder toggles. New folders start off; turning a folder off parks its vectors in a local
  sidecar database instead of deleting them, so turning it back on restores them without
  re-embedding.
- **Live background indexing:** Search works immediately against already-indexed items while
  indexing continues. Progress stays in sync across the drawer card and a quiet status-bar
  notification, with Android 16+ Live Updates support.
- **Portable indexes:** Export or import `.db` index files, switch between saved indexes, or
  rebuild from scratch.

## First launch

1. Install the APK and grant **All files access** so the app can browse local folders.
2. Download the EmbeddingGemma 2 model (~462 MiB, resumable and SHA-256 verified).
3. Open **Media sources**, switch on the folders you want indexed, and tap **Apply**.
4. Search as soon as items start indexing.

## Requirements

- Android 12 or newer (API 31+) on 64-bit ARM (`arm64-v8a`). Android 16+ for promoted Live Update
  notifications.
- **All files access** (`MANAGE_EXTERNAL_STORAGE`), the single storage permission used to browse
  folders and index local media and documents.
- ~500 MiB free storage for the model, plus a few MB per 1,000 indexed items.
- Runs on GPU by default on supported devices, switching to CPU on older Exynos and Mali GPUs or on
  delegate failure. Audio encoding runs on CPU.

## Architecture

| Component | Location |
| --- | --- |
| Model download & verification | `app/src/main/java/com/sohamw03/mediasearch/data/ModelStore.kt` |
| On-device embedder (text, vision, audio) | `.../embedding/OnDeviceEmbedder.kt` |
| Vector store, cosine search & disk cache | `.../retrieval/SemanticRetrievalService.kt`, `MemoryIndexCache.kt` |
| Parked vectors & per-index sidecars | `.../retrieval/ParkedRecordStore.kt`, `.../data/IndexSidecars.kt` |
| Index catalog, import & export | `.../data/IndexCatalog.kt`, `IndexImporter.kt`, `IndexExporter.kt` |
| Folder tree & source toggles | `.../sources/FolderSourceService.kt`, `FolderTree.kt` |
| MediaStore access, keyframes & audio windows | `.../photolibrary/PhotoLibraryService.kt`, `AudioFileExtractor.kt`, `MediaWindowPlanner.kt` |
| Document discovery, extraction & chunking | `.../documents/DocumentLibraryService.kt`, `DocumentTextExtractor.kt` |
| Search attachments & voice capture | `.../search/SearchAttachment.kt`, `AudioClipRecorder.kt` |
| Background indexing worker & planner | `.../indexing/MediaIndexingWorker.kt`, `IndexingPlanner.kt` |
| Jetpack Compose UI (Material 3 Expressive) | `.../ui/` |

Embeddings are 768-dimensional L2-normalized float vectors stored in a local SQLite vector store at
`files/index/media_search_vectors.db`, with per-index sidecars under
`files/index/sidecars/<versionId>/` and a flat binary cosine cache in app cache storage.

## Building

Requires JDK 21 and Android SDK 37 (AGP 9.1, Gradle 9.3).

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest
```

Release builds enable R8 minification and resource shrinking, and are signed with the debug
keystore by default. APKs bundle `arm64-v8a` only; pass `-PmediaSearchIncludeEmulatorAbis=true` to
include `x86_64` for local emulator testing.

Container and Codespace build scripts live under `scripts/`.

## The model

Pinned to a fixed HuggingFace revision and verified by SHA-256 on download:

- Repo: `litert-community/embeddinggemma-2-740m-litert-lm`
- Revision: `86b903a293f96d042bb92e1b7af333d94114458f`
- File: `embeddinggemma-2-740m.litertlm` (484,622,336 bytes / ~462 MiB)
- SHA-256: `e7a8a2204b91e0f96e92960e84a09a89212e1633dcb7575a9bf3378b4df77f4c`

## License & acknowledgements

Apache License 2.0. Originally extracted and adapted from the **Smart Album** feature of
[Google AI Edge Gallery](https://github.com/google-ai-edge/gallery) (Copyright 2025–2026 Google
LLC). Reused files retain their original license headers. See [LICENSE](LICENSE).
