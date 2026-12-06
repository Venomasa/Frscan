<p align="center">
  <img src="docs/banner.svg" alt="Frscan banner" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/Venomasa/Frscan/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%202.90%20MB-1E40AF?style=flat-square&logo=android&logoColor=white" alt="Download APK" />
  </a>
  <img src="https://img.shields.io/badge/Version-1.2.1-0F172A?style=flat-square" alt="Version 1.2.1" />
  <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-334155?style=flat-square" alt="MIT License" />
  </a>
</p>

Frscan is a lightweight Android document scanner built in Kotlin and Jetpack Compose for fast, offline-first scanning without ads, accounts, trackers, or watermarks. All documents stay strictly on your device; the only network request is an optional check against GitHub Releases for app updates.

---

## Features

<table>
  <tr>
    <td width="270"><img src="docs/icons/scan.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Document Scanning &amp; Direct Camera</strong></td>
    <td>Uses Google ML Kit Document Scanner with an automatic fallback and a portrait-locked Direct Camera mode that prevents accidental 180-degree flips on flat desks.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/compress.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Edge Detection &amp; 4-Corner Crop</strong></td>
    <td>Detects document boundaries on gallery imports and camera captures using Sobel edge + background contrast detection, opening an interactive 4-corner perspective cropper.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/id-card.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>ID Card A4 Mode</strong></td>
    <td>Captures front and back sides and composes them onto a single print-ready A4 sheet preserving standard ISO/IEC 7810 ID-1 proportions.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/pdf.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Exact Target-Size PDF Compression</strong></td>
    <td>Streams pages through a custom pure-Kotlin PDF 1.4 <code>/DCTDecode</code> writer with stepped presets for under 500 KB, 1 MB, 2 MB, or a custom KB budget.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/watermark.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Protective Diagonal Watermarks</strong></td>
    <td>Tiles customizable diagonal text across sensitive scans (such as ID cards) using native Android HarfBuzz text shaping for full Arabic and Latin support.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/pdf.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Import Existing PDFs</strong></td>
    <td>Renders existing PDF files locally via <code>PdfRenderer</code> so you can compress large PDFs, apply watermarks, reorder, or remove pages without external tools.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/share-in.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>System Share Target</strong></td>
    <td>Share images or PDFs directly into Frscan from WhatsApp, Telegram, or Gallery to crop, compress, redact, or watermark immediately.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/redact.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Permanent Redact &amp; Blur</strong></td>
    <td>Draw solid blackout or mosaic pixelation boxes over sensitive numbers or addresses, permanently baked into exported images and PDFs.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/book-split.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Book Spread Split (RTL / LTR)</strong></td>
    <td>Split a two-page book photo along a draggable divider into two separate pages ordered right-to-left (Arabic) or left-to-right (English).</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/merge.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Merge, Split &amp; Selective Export</strong></td>
    <td>Combine documents, export just the current page from the viewer, select specific pages in grid view to export or extract into a new document, and organize with folders.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/lock.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Biometric App Lock</strong></td>
    <td>Optional fingerprint, face, or device PIN protection via AndroidX Biometric with automatic re-lock after leaving the app.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/shortcut.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>App Shortcuts</strong></td>
    <td>Long-press the launcher icon to jump directly into scanning a document or capturing an ID card.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/globe.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Bilingual RTL / LTR &amp; Dark Theme</strong></td>
    <td>Full Arabic (RTL) and English (LTR) localization with live switching and light/dark/system themes.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/update.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>In-App GitHub Release Updates</strong></td>
    <td>Optional check against GitHub Releases displays a full-screen update page with structured release notes and direct APK installation when a newer version is available.</td>
  </tr>
</table>

---

## Architecture

- **UI:** Kotlin `2.0.21`, Jetpack Compose (Material 3), Navigation Compose, Coil
- **Storage:** Room (SQLite) + Jetpack DataStore Preferences + scoped internal file storage (`filesDir/scans/`)
- **Image & PDF Engines (Zero Native Blobs):**
  - `MinimalPdfWriter`: pure-Kotlin PDF 1.4 JPEG pass-through writer (`/DCTDecode`, exact byte-offset `xref`)
  - `AutoDocumentDetector`: Sobel gradient + background-contrast corner estimator
  - `PerspectiveCropEngine`: 4-point warp via `android.graphics.Matrix.setPolyToPoly`
  - `RedactEngine` &amp; `BookSplitEngine`: irreversible blackout/mosaic redaction and RTL/LTR spread splitting
  - `ImageFilterEngine`: non-destructive `ColorMatrix` filters (Original, Enhanced, B&W Crisp, Grayscale)
  - `PdfImportEngine`: local page rendering via `android.graphics.pdf.PdfRenderer`
  - `UpdateChecker` &amp; `ReleaseNotesParser`: dynamic SemVer + Markdown release notes parser for GitHub Releases
- **Build:** AGP `8.5.2`, `compileSdk 34`, `minSdk 24`, R8 code + resource shrinking

---

## Build from Source

Requires JDK 17 and Android SDK 34.

```bash
git clone https://github.com/Venomasa/Frscan.git
cd Frscan
# Set sdk.dir in local.properties, then build:
gradle testDebugUnitTest assembleRelease
```

The release APK is generated at `app/build/outputs/apk/release/app-release.apk`.

---

## Author & License

Built by **Ahmed Saleh**.

<p>
  <a href="https://venomasa.github.io/">
    <img src="https://img.shields.io/badge/Website-venomasa.github.io-0F172A?style=flat-square&logo=googlechrome&logoColor=white" alt="Website" />
  </a>
  <a href="https://github.com/Venomasa">
    <img src="https://img.shields.io/badge/GitHub-Venomasa-181717?style=flat-square&logo=github&logoColor=white" alt="GitHub" />
  </a>
  <a href="https://www.linkedin.com/in/ahmedsalehaau/">
    <img src="https://img.shields.io/badge/LinkedIn-ahmedsalehaau-0A66C2?style=flat-square&logo=linkedin&logoColor=white" alt="LinkedIn" />
  </a>
</p>

Licensed under the [MIT License](LICENSE).
