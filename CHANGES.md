# New Changes: PDF Timetable Import & Home Screen

## Overview
Added support for importing timetable `.pdf` files (via the file picker or Android Share) and converting them into the app's validated `Timetable` JSON format, along with a dedicated home screen.

---

## 1. PDF-to-JSON Import & Conversion
- **Picker & Share Support**
  - Updated [`LocalPickerScreen.kt`](app/src/main/java/town/amrita/timetable/ui/picker/LocalPickerScreen.kt) (`OpenDocument`) to accept both `application/json` and `application/pdf`.
  - Updated [`TimetableShareActivity.kt`](app/src/main/java/town/amrita/timetable/activity/TimetableShareActivity.kt), [`TimetableShareScreen.kt`](app/src/main/java/town/amrita/timetable/ui/picker/TimetableShareScreen.kt), and [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml) to handle shared PDFs via `ACTION_SEND` (using `IntentCompat.getParcelableExtra` for API 29+ compatibility).
- **Format Detection & Storage ([`FileUtils.kt`](app/src/main/java/town/amrita/timetable/utils/FileUtils.kt))**
  - Detects PDFs via `%PDF-` magic bytes (`hasPdfSignature`) or MIME/extension hint.
  - Strips optional UTF-8 BOM (`\uFEFF`) when decoding JSON files.
  - Serializes converted PDFs to `<filename>.json` in internal storage (`saveLocalTimetable`) so the app and `TimetableAppWidget` treat them identically to JSON timetables.

### Extraction & Parsing Pipeline
- **Geometry & Vector Extraction ([`PdfGeometryExtractor.kt`](app/src/main/java/town/amrita/timetable/pdf/PdfGeometryExtractor.kt), [`PdfModels.kt`](app/src/main/java/town/amrita/timetable/pdf/PdfModels.kt))**
  - Uses `pdfbox-android` (`2.0.27.0`) to extract rotation-aware text spans (`0°/90°/180°/270°`), vector lines, and cell rectangles without merging text across cell borders.
- **Offline OCR Fallback ([`PdfOcrExtractor.kt`](app/src/main/java/town/amrita/timetable/pdf/PdfOcrExtractor.kt))**
  - When a page has fewer than 10 embedded text spans (scanned or image-only PDFs), renders the page using Android's `PdfRenderer` and runs offline ML Kit Text Recognition (`com.google.mlkit:text-recognition:16.0.1`), mapping recognized line bounding boxes back to PDF coordinates.
- **Grid, Course & Elective Parsing ([`PdfTimetableParser.kt`](app/src/main/java/town/amrita/timetable/pdf/PdfTimetableParser.kt))**
  - Supports **standard** (weekdays as rows) and **transposed** (weekdays as columns) timetable grids.
  - Supports **multi-section PDFs** (across multiple pages or stacked on the same page), surfacing a `FilterChip` section selector in the UI when multiple sections are detected.
  - Extracts `Slot N` headers, custom `slotTimes` (`Timetable.kt`, `TimetableDisplay.kt`), breaks, and merged multi-slot labs/activities.
  - Parses the course legend table (including wrapped 2-line headers) for course codes, names, and faculty/assisting faculty.
  - Maps labs to `${code}_LAB`, splits multi-elective/batch cells into `ConfigOption` + `Slot` entries for `ConfigPickerScreen`, and validates the output with `Timetable.validate()`.

---

## 2. Home Screen & UI Updates
- Added [`HomeScreen.kt`](app/src/main/java/town/amrita/timetable/ui/HomeScreen.kt) and set `Route.HomeRoute` as the default start route in [`RootScreen.kt`](app/src/main/java/town/amrita/timetable/ui/RootScreen.kt) and [`MainActivity.kt`](app/src/main/java/town/amrita/timetable/activity/MainActivity.kt).
- Displays cards for **Add home screen widget**, expandable **Your Timetable** (`TimetablePreview`), **Upload PDF / JSON**, **Browse more timetables**, **Timetable updates**, and **About**.
- Added [`TimetableInspector.kt`](app/src/main/java/town/amrita/timetable/ui/components/TimetableInspector.kt) to display parser warnings (if any) alongside `TimetablePreview`.

---

## 3. Tests Added
- [`PdfTimetableParserTest.kt`](app/src/test/java/town/amrita/timetable/pdf/PdfTimetableParserTest.kt): End-to-end test against `Master TT_CSE(QC)_II SEM.pdf`.
- [`PdfTimetableParserEdgeCasesTest.kt`](app/src/test/java/town/amrita/timetable/pdf/PdfTimetableParserEdgeCasesTest.kt): Tests for rotated/cropped PDFs, transposed grids, multi-section PDFs, OCR fallback, wrapped headers, `_LAB`/`(LAB)` cells, and elective cells.
- [`TimetableDisplayAndFileUtilsTest.kt`](app/src/test/java/town/amrita/timetable/TimetableDisplayAndFileUtilsTest.kt): Tests for custom `slotTimes`, BOM JSON, PDF magic bytes, and `Locale.FRENCH` `DayOfWeekSerializer` round-trip.
