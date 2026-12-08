# PDF Hindi Translator

Android app (Kotlin, Jetpack Compose, Material 3, MVVM, Room, Coroutines, WorkManager) that converts English PDFs into a **new, properly typeset Hindi PDF** and appends an automatic Hindi summary page titled **“संपूर्ण PDF का सारांश”** at the end.

Package: `com.harsh.pdfhinditranslator` · minSdk 29 (Android 10) · targetSdk 34 · built for Galaxy A16 5G (6 GB).

## Build (GitHub Actions)

1. Push this folder to a GitHub repo (branch `main`).
2. Open **Actions → Build Debug APK**. When it finishes, download the artifact **PDFHindiTranslator-debug-apk**.
3. The Noto Sans Devanagari fonts (Regular + Bold, SIL OFL) are already in `app/src/main/assets/fonts/`. Without a Devanagari font the app refuses to translate with a clear message instead of printing boxes.

No Gradle wrapper jar is committed; the workflow installs Gradle 8.7 itself. For Android Studio, open the folder and let it sync (or run `gradle wrapper` once).

## How it works

| Stage | Implementation |
|---|---|
| Import | Storage Access Framework, multi-select, copy into app storage (`Original/`), thumbnail, page count, size, text-vs-scanned detection |
| Text extraction | pdfbox-android, one page at a time; headings by font size/bold, lists, paragraph merging, simple table detection |
| OCR | ML Kit Text Recognition (bundled Latin model) on pages with almost no text; two-column ordering heuristic; optional **OCR review/edit screen** before translation |
| Translation | ML Kit on-device English→Hindi (free; the Hindi model is fetched once through Google Play services, then works offline). URLs, e-mails and formula-like text are kept untranslated. Quality = chunk size (fast / balanced / sentence-by-sentence). Optional online provider (`LibreTranslate`-compatible, https only, off by default, explicit consent) behind the `TranslationProvider` interface |
| Hindi PDF | Android `PdfDocument` + `StaticLayout` (HarfBuzz shaping) + embedded Noto Sans Devanagari. A4 / A3 / Letter, or original page sizes; margins, wrapping, page numbers, headings, lists, tables, optional English text under each paragraph, font size setting |
| Summary | On-device **extractive** summarizer: picks real sentences spread over the whole document (main topic, concepts, key points, facts/figures, definitions, formulas, conclusions, simple explanation), then translates them. Page references are source-PDF pages. Always appended after the translated pages and also saved separately in `Summary/` |
| Jobs | WorkManager foreground job, per-page checkpoints (`work/<id>`), cancel and resume, progress % / page / ETA |
| Files | `Original/`, `Translated/`, `Summary/`; rename, share, export to any folder, delete; originals are never deleted automatically |

## Failure handling (nothing is skipped silently)

* A page that fails to translate/OCR is written into the PDF with a red warning plus the original English text, listed on the result screen, and can be retried (“Retry failed pages”).
* Empty pages get an explicit “no text found” note.
* Password-protected, corrupted, non-PDF files, full storage, missing font and model-download failures show a specific message with Retry.

## Known limitations (be aware)

* **Not yet compiled or run on a device by the author.** First GitHub build may need small fixes; send me the Actions log.
* Images/figures are **not** copied into the Hindi PDF (text-only rebuild). Scanned pages become OCR text.
* Table detection is heuristic (works for simple aligned tables); OCR does not reconstruct tables.
* Multi-column text PDFs can be read in the wrong order.
* Formulas are kept as text; complex typeset equations (images) are lost.
* The summary is extractive: faithful but not as fluent as an LLM. Machine translation quality is that of ML Kit.
* Search inside generated Hindi PDFs depends on text extraction from the generated file.
* Liquid Glass look is approximated with translucent surfaces, gradient borders and blurred background orbs (real blur needs Android 12+).
* Background processing relies on a foreground service; Samsung battery optimisation may still interrupt very long jobs — the job resumes from the last finished page.

## Tests

`app/src/test` has unit tests for page ranges, formula/URL protection and summary faithfulness (`gradle testDebugUnitTest`). Device tests listed in the spec (500-page PDF, scans, tables, password-protected, mixed Hindi/English) still have to be run manually on the phone.

## Structure

`core` · `data` · `pdf_import` · `ocr_engine` · `translation_engine` · `summary_engine` · `pdf_generator` · `domain` · `worker` · `pdf_reader` · `ui` (single Gradle module, package-level separation).

## Hindi model download (ModelRepository)

* One `ModelRepository` (app-scoped) owns the whole lifecycle. `RemoteModelManager.isModelDownloaded` is the only source of truth for "downloaded".
* States: Checking → Missing / Downloading (preparing, verifying) / Ready / Interrupted / Cancelled / Failed(kind). Manual download, Settings, Home and the translation pipeline all use the same repository and the same single download job.
* **No fake progress.** ML Kit exposes no byte progress, so the bar is indeterminate and no percentage/size is shown.
* **Cancel only stops waiting.** ML Kit has no cancel API; the UI says Google Play services may still finish the download. The status is re-checked on app start, on returning to the app, and before every retry.
* Timeouts (6 min/attempt) and retries (max 3, exponential backoff) apply only to transient errors (download failed, timeout). Missing/outdated Play services, no internet and low storage fail immediately.
* Errors keep the full exception chain in `ModelError.technical` and in logcat (`ModelRepo`).
* Tests: `ModelRepositoryTest` (fake backend, virtual time).

## IndicTrans2 engine (optional, offline)

Settings → *Translation engine* lets you choose **ML Kit** (default) or **IndicTrans2** (AI4Bharat distilled 200M, English→Hindi, INT8 ONNX, run with ONNX Runtime).

* The model files are fetched **by the app itself** from Hugging Face (`remiai3/TRANSLATION_MODELS`, folder `indictrans2-en-indic-dist-200M-ONNX-int8`). The file list and sizes are read from the repo at download time, so the progress bar (MB / total) is real, **Cancel really stops the transfer**, and partial files resume. Alternatively use *Import from folder* for files you downloaded yourself.
* Tokenizer: built-in SentencePiece reader (unigram/BPE) over `model.SRC`; ids come from `dict.SRC.json` / `dict.TGT.json`.
* Decoding is **greedy without KV cache**: slower (a few seconds per sentence on a phone) but independent of the exact export tensor names. The graph input names are discovered at runtime; if an export uses unsupported inputs the error lists them.
* Not verified on a device by the author. Text pre/post-processing is simpler than the official IndicProcessor (no number/entity masking).
