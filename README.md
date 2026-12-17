<p align="center">
  <img src="docs/banner.svg" alt="Frscan banner" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/Venomasa/Frscan/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%2011.38%20MB-1E40AF?style=flat-square&logo=android&logoColor=white" alt="Download APK" />
  </a>
  <img src="https://img.shields.io/badge/Version-2.0.0-0F172A?style=flat-square" alt="Version 2.0.0" />
  <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-334155?style=flat-square" alt="MIT License" />
  </a>
</p>

Frscan is a lightweight Android document scanner built in Kotlin and Jetpack Compose for fast, offline-first scanning without ads, accounts, trackers, or watermarks. All documents stay strictly on your device and are excluded from cloud backups; the only network request is an optional check against GitHub Releases for app updates.

---

## Features

<table>
  <tr>
    <td width="270"><img src="docs/icons/scan.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Document Scanning &amp; Direct Camera</strong></td>
    <td>Uses Google ML Kit Document Scanner with an automatic fallback and a portrait-locked Direct Camera mode that prevents accidental 180-degree flips on flat desks.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/orientation.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Upside-Down Page Auto-Fix</strong></td>
    <td>Detects smart-scanner pages that arrive upside down (common with Arabic text), confirms each one on-device with bundled Arabic and English Tesseract OCR models, and turns it upright non-destructively with a one-tap Undo.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/text.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Offline Full-Text Search &amp; Searchable PDF</strong></td>
    <td>Read Arabic and English text on-device, copy detected tables as TSV, search across indexed pages offline with forgiving Arabic normalization (jumping straight to the matching page), or export searchable PDFs with an invisible BiDi text layer.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/tags.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Color Tags &amp; Multi-Select</strong></td>
    <td>Organize documents with color-coded tags and folders, long-press to pin, move, merge, or trash multiple documents at once, and drag-and-drop pages in the overview grid to reorder them.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/auto-clean.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Auto-Clean or As-Is Photo Import</strong></td>
    <td>Choose per import (or remember once) whether photos are auto-cropped and enhanced or kept exactly as they are. Auto-cleaned pages keep the original photo, so Undo auto-clean restores it in one tap. A step-by-step processing animation shows edge detection, straightening, and enhancement as they happen.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/crop.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Edge Detection &amp; 4-Corner Crop</strong></td>
    <td>Detects document boundaries using median border sampling, Sobel edges, and Convex Hull 4-corner fitting, with an interactive perspective cropper featuring a live magnifier loupe.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/id-card.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>ID Card &amp; Passport A4 Mode</strong></td>
    <td>Captures front and back sides with per-side rotation and composes them onto a print-ready A4 sheet in Large A4, actual 1:1 physical ISO/IEC 7810 ID-1, or Passport ID-3 proportions.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/compress.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Flexible PDF, PNG &amp; ZIP Export</strong></td>
    <td>Streams pages through a pure-Kotlin PDF writer (<code>/DCTDecode</code> JPEG pass-through) supporting A4, Auto, Letter, Legal, and A5 sizes, margins, 2-up printing, lossless PNG, ZIP image bundles, and exact KB targets (under 500 KB, 1 MB, 2 MB, or custom).</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/watermark.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Protective Diagonal Watermarks</strong></td>
    <td>Tiles customizable diagonal text across sensitive scans (such as ID cards) using native Android HarfBuzz text shaping for full Arabic and Latin support.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/pdf-import.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Import Existing PDFs</strong></td>
    <td>Opens existing PDFs locally to reorder, merge, compress, watermark, or remove pages without external tools. Untouched pages are exported as the original PDF pages, so text and vector drawings (including SVG artwork) stay sharp. Password-protected PDFs open after entering the password once, and imports handle up to 200 pages with a free-storage guard. Open PDFs straight from a file manager too.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/share-in.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>System Share Target</strong></td>
    <td>Share images or PDFs directly into Frscan from WhatsApp, Telegram, or Gallery to crop, compress, redact, or watermark immediately.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/attach.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Scan for Other Apps</strong></td>
    <td>When another app asks for a file, such as a mail attachment or a web upload, Frscan appears in the list: scan a page or pick a document and it comes back as a PDF or image.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/redact.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Permanent Redact &amp; Blur</strong></td>
    <td>Draw solid blackout or mosaic pixelation boxes over sensitive numbers or addresses, permanently baked into exported images and PDFs.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/book-split.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Book Spread Split (RTL / LTR)</strong></td>
    <td>Split a two-page book photo into two separate pages: the divider starts on the detected page fold and can be dragged, with pages ordered right-to-left (Arabic) or left-to-right (English).</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/flatten.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Flatten Curved Book Pages</strong></td>
    <td>Follows the text lines of a curved book page and straightens them, with a before and after preview, all on the device.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/eraser.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Page Eraser</strong></td>
    <td>Paint over stains, fingers, holes or stray marks and they are filled with the paper around them.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/whiteboard.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Whiteboard Filter</strong></td>
    <td>Clears glare and shadows from photos of whiteboards and keeps marker colours bright.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/merge.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Merge, Split &amp; Selective Export</strong></td>
    <td>Combine documents, export just the current page from the viewer, select specific pages in grid view to export or extract into a new document, and organize with folders.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/signature.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Sign &amp; Mark Up Pages</strong></td>
    <td>Draw your signature once and place or move it on any page, or add text, highlights, arrows and pen notes with pinch-to-zoom and undo/redo. Changes are baked cleanly into the page image.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/pdf-lock.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Password-Protected PDF Export</strong></td>
    <td>Lock exported or shared PDFs with a password using standard AES-256 PDF encryption that opens in any PDF reader. The password is never stored.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/backup.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Encrypted Backup &amp; Restore</strong></td>
    <td>Save every document, folder, tag, OCR index, and signature into one ZIP archive with optional AES-256-GCM password encryption, verified before restoring next to existing documents.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/folder.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Save Folder &amp; Scheduled Auto-Backup</strong></td>
    <td>Send exports to any folder you choose, such as a memory card or a folder another app syncs, and schedule automatic daily, weekly, or monthly backups via Android <code>JobScheduler</code>, keeping the 3 newest.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/name.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Smart Document Names</strong></td>
    <td>Name new documents from your own pattern, such as Receipt {date} or Contract {n}, or let Frscan suggest a name from the page's heading.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/trash.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Trash with 30-Day Restore</strong></td>
    <td>Deleted documents move to a trash screen with an undo snackbar and can be restored for 30 days before they are removed for good.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/widget.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Home Screen Widget</strong></td>
    <td>Scan or capture an ID card in one tap and open the three most recent documents. Titles stay hidden while the app lock is on.</td>
  </tr>
  <tr>
    <td width="270"><img src="docs/icons/pin.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>Pin &amp; Sort Documents</strong></td>
    <td>Pin important documents to the top and sort the list by last modified, name, size or oldest first.</td>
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
    <td width="270"><img src="docs/icons/update.svg" width="20" height="20" align="absmiddle" alt="" />&nbsp;&nbsp;<strong>In-App Updates &amp; Release History</strong></td>
    <td>Includes an offline bilingual Release History inside Settings alongside an optional HTTPS + SHA-256 verified GitHub Release updater with structured release notes.</td>
  </tr>
</table>

---

## Architecture

- **UI:** Kotlin `2.0.21`, Jetpack Compose (Material 3), Navigation Compose, Coil
- **Storage:** Room (SQLite v5 with `@Fts4` full-text search &amp; Tags) + Jetpack DataStore Preferences + deduplicated internal storage (`filesDir/scans/`) + chunked AES-256-GCM encrypted backups (`BackupCrypto`) + `JobScheduler` periodic auto-backup
- **Image & PDF Engines (pure Kotlin / Android framework):**
  - `MinimalPdfWriter`: pure-Kotlin streaming PDF writer (`/DCTDecode` JPEG pass-through, exact byte-offset `xref`) that can mix in vector pages
  - `PdfDocumentReader` &amp; `PdfPageCopier`: pure-Kotlin PDF parser (xref tables and streams, object streams, broken-xref repair) that copies imported pages verbatim into exported PDFs
  - `PageSegmenter`: a small convolutional network (about 285 thousand int8 weights, 0.3 MB) run in pure Kotlin that marks the sheet in a photo, trained on openly licensed document photos plus synthetic page composites
  - `AutoDocumentDetector`: straight-edge Hough search on the learned sheet mask, four-line sheet scoring, then snapping each side onto the photo's real paper edge, with a second zoomed-in look at sheets that fill only a small part of the photo
  - `PerspectiveCropEngine`: 4-point warp via `android.graphics.Matrix.setPolyToPoly`
  - `RedactEngine` &amp; `BookSplitEngine`: irreversible blackout/mosaic redaction and RTL/LTR spread splitting
  - `ImageFilterEngine`: non-destructive `ColorMatrix` filters (Original, Enhanced, B&W Crisp, Grayscale) plus `WhiteboardEnhancer`, which divides out the background light
  - `PageDewarper`: follows text lines across vertical strips and straightens curved book pages with a smooth vertical shift field
  - `PageEraser`: fills painted marks from the paper around them
  - `PdfTextLayer`: invisible searchable text layer with a tiny embedded glyphless font and a ToUnicode map, Arabic included
  - `PdfImportEngine`: local page previews via `android.graphics.pdf.PdfRenderer`, keeping the source PDF for vector export
  - `TextOrientationDetector`: deskewed baseline-asymmetry voting that settles upright and text-free pages in milliseconds
  - `UpdateChecker` &amp; `ReleaseNotesParser`: dynamic SemVer + Markdown release notes parser for GitHub Releases
- **On-device OCR (the only native code):** Tesseract `5.5.1` via Tesseract4Android with `tessdata_fast` Arabic + English models, used by `PageOrientationCorrector` to confirm upside-down pages before flipping them and by `PageTextReader` for copying text and searchable PDFs (`arm64-v8a` and `armeabi-v7a`)
- **Build:** AGP `8.5.2`, `compileSdk 34`, `minSdk 24`, R8 code + resource shrinking

---

## Build from Source

Requires JDK 17, Android SDK 34, and Gradle 8.7 (the repository does not ship a Gradle wrapper).

```bash
git clone https://github.com/Venomasa/Frscan.git
cd Frscan
# 1. Set sdk.dir in local.properties
# 2. Optional: point the release build at your own keystore in local.properties
#    frscan.signing.storeFile=/path/to/release.keystore
#    frscan.signing.storePassword=...
#    frscan.signing.keyAlias=...
#    frscan.signing.keyPassword=...
gradle testDebugUnitTest lintDebug assembleRelease
```

Without the `frscan.signing.*` keys, the release build is signed with the local debug keystore (`~/.android/debug.keystore`). The release APK is generated at `app/build/outputs/apk/release/app-release.apk`.

---

## Third-Party Components

Frscan's own code is MIT licensed. The release APK also bundles these open-source components, listed in-app under Settings, Open-source licenses:

| Component | Version | License |
| --- | --- | --- |
| [Tesseract OCR](https://github.com/tesseract-ocr/tesseract) | 5.5.1 | Apache 2.0 |
| [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) | 4.9.0 | Apache 2.0 |
| [tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast) (`ara`, `eng`) | main | Apache 2.0 |
| [Leptonica](http://www.leptonica.org/) | 1.85.0 | BSD 2-Clause |
| libjpeg (IJG) | bundled with Tesseract4Android | IJG License |
| libpng | bundled with Tesseract4Android | PNG Reference Library License |
| Page detection training data: [DocCornerDataset](https://huggingface.co/datasets/mapo80/DocCornerDataset) (COCO and Roboflow Universe subsets) | used to train `pagenet.bin` | CC BY 4.0 |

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
