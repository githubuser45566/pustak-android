# Pustak

Native Android reader and catalog app (Kotlin + Jetpack Compose + Material 3 + Room) for discovering, organizing, and listening to free books and comics (`EPUB`, `PDF`, `CBZ`), with dedicated support for Hindi literature and Devanagari OCR/TTS.

## Features

- **Free Direct-Download Catalogs**
  - **Internet Archive** (`archive.org`): Excludes borrow-locked collections (`inlibrary` / `printdisabled`) and lists downloadable `EPUB`, `PDF`, and `CBZ` editions with file sizes.
  - **Project Gutenberg (Gutendex)** (`gutendex.com`): Free EPUB catalog with language and topic filters.
  - **Open Library** (`openlibrary.org`): Filtered to `public_scan_b=true` and `has_fulltext=true` editions backed by Internet Archive downloads.
  - Filter by **Language**, **Category**, **Writer**, **Year range**, **Format**, and **Sort order**.
- **Local Library Organization (`Room v5`)**
  - Import local `.epub`, `.pdf`, and `.cbz` files via SAF or `ACTION_VIEW` intents with SHA-256 duplicate detection.
  - Group books **By Language**, **By Category**, **By Writer**, or **By Year**, with SQL-backed search/filtering, favorites, and metadata editing.
- **Built-in Readers**
  - **EPUB:** Safe ZIP/OPF/NCX unpacking with entry/size limits, `WebViewAssetLoader` isolation (JavaScript disabled, offline-only), Light/Sepia/Dark themes, font size + Devanagari line-spacing controls, TOC drawer, and chapter + scroll position restore.
  - **PDF:** `PdfRenderer` viewer with 90° rotation, inverted night mode, pinch-to-zoom, and saved page progress.
  - **CBZ:** Stream-decoded `RGB_565` comic pages with next-page prefetch, pinch-to-zoom, 90° left/right rotation, and per-comic rotation lock.
- **Hindi & English Text-to-Audio (TTS)**
  - Foreground `MediaSession` service (`TtsPlaybackService`) with lock-screen/notification controls, headset button support, and audio-focus handling.
  - `Auto` (Devanagari detection + `hi-IN` / `en-IN`), `Hindi`, and `English` voice modes, speed control (`0.85x–1.75x`), Hindi text normalization, and auto-advance across PDF pages and EPUB chapters.
  - Hybrid PDF text extraction (`pdfbox-android`) with automatic offline **Google ML Kit Devanagari OCR** fallback for scanned or legacy-font Hindi PDFs, cached in Room with next-page pre-fetching.

## Build & Install (API 36 / AGP 8.9.1 / Gradle 8.11.1)

```bash
./gradlew testDebugUnitTest assembleDebug assembleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
