# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

Docker-based OCR service that turns scanned PDFs into searchable PDFs (page image plus an invisible text layer) using **AWS Textract**. It is a Java 25 / Maven CLI, packaged into an Alpine container that watches a directory and processes PDFs as they arrive.

## Commands

- Build and package: `mvn clean package`. This produces `target/searchable-pdf-1.0.jar`, with its runtime dependencies in `target/lib/`; the jar manifest puts `lib/` on the classpath.
- Full build as CI runs it: `mvn --batch-mode --update-snapshots verify`
- Run one test class or method: `mvn test -Dtest=OcrTextextractorTest` / `mvn test -Dtest=OcrTextextractorTest#extractText_shouldFilterOutNonLineBlocks`
- Run on one file locally: `java -jar target/searchable-pdf-1.0.jar <in.pdf> <out.pdf>`, or `./runitLocal.sh <in.pdf> <out.pdf>`, which builds first.
- Docker image: `./build.sh` or `docker build -f Dockerfile -t searchablepdf:latest .`. The Dockerfile build runs `-DskipTests`.

Java 25+ is required; `maven-enforcer-plugin` checks it. Any real run needs AWS credentials in the environment (`AWS_REGION`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`), which the default `TextractClient.builder()` chain picks up.

### Tests
- JUnit 5 and Mockito. `OcrTextextractorTest` mocks the **static** `TextractClient.builder()` with `mockStatic`, because `OcrTextextractor` builds (and closes) a new client on every `extractText` call. If you change how the client is created, these tests need to change with it.
- Tests that call live AWS (`OcrPdfFromLocalPdfTest`) are `@Disabled("Only for manual testing")`. Keep AWS-dependent tests opt-in so CI never calls Textract. The fixture is `src/test/resources/ocr-test.pdf`.

## Architecture: the processing pipeline

The flow runs through shell scripts and Java:

1. `ocr-scripts/watch-files.sh` is the container `ENTRYPOINT`. It runs `inotifywait -m` on `/ocr-input` (`close_write`, `moved_to`) and calls `ocr-file-aws.sh` for each file.
2. `ocr-scripts/ocr-file-aws.sh` skips directories and anything that is not `application/pdf` (checked with `file --mime-type`). It builds the output path by replacing `ocr-input` with `ocr-output` in the input's directory and appending `aws/<file-creation-date>/`. It then runs `java -jar /app/app.jar <in> <out>`. `process_file.sh` is an unused stub.
3. `OcrRunner` is in the **default package** and is the jar's `mainClass`. It validates arguments and the input file, then calls `OcrPdfFromLocalPdf`. It reports through stdout/stderr and `System.exit(1)` on any failure. Keep this CLI contract, because bash calls it.
4. `de.fherling.ocr.OcrPdfFromLocalPdf` is the orchestrator. It loads the PDF with PDFBox and renders each page to a 300-DPI RGB image. It encodes the image as JPEG bytes, sends them to Textract one page per call, and passes the result to `PDFDocument.addPage`.
5. `de.fherling.ocr.OcrTextextractor` calls `detectDocumentText` (synchronous, with the image bytes, so no S3). It maps `BlockType.LINE` blocks to `TextLine` records.
6. `com.amazon.textract.pdf.PDFDocument` builds the output. For each page it creates a new page at the **original size in points** (image pixels × 72 / DPI) and scales the image to fill it. It then overlays each line in Courier with `RenderingMode.NEITHER`, so the text is invisible. The 3-argument `addPage` overload still sizes the page to the image's pixels.

`com.amazon.textract.pdf` holds helpers derived from AWS Textract sample code (`PDFDocument`, `TextLine`, `FontInfo`, `ImageType`). `de.fherling.ocr` holds this project's own logic.

### Things to know when changing the PDF/OCR code
- Textract bounding boxes are **normalized (0–1)**. Multiply them by the page width and height. The PDF y-axis starts at the bottom, so placement uses `height - height*top - textHeight`.
- The overlay font is a Standard-14 Type1 font, which only supports WinAnsi encoding, and `showText` throws on anything else. `toEncodableText` turns whitespace into a plain space and every other unsupported character into `?`. Blank lines are skipped. Text outside Latin-1, such as CJK, therefore isn't searchable; fixing that would mean embedding a Unicode TTF.
- `calculateFontSize` computes the size directly so the text width matches the box width, clamped to 1–500 pt. `FontInfo.fontSize` is a `float`.
- `PDFDocumentTest` covers page sizing, text extraction, unencodable characters, and empty or zero-sized lines. It builds PDFs in memory, so it needs no AWS access.

## Code style

Use modern Java idioms to match the existing code: `var`, `record`s (`TextLine`, `FontInfo`), switch expressions (`PDFDocument.addPage`), and streams over Textract blocks.

## Container, CI, security

- Multi-stage Dockerfile: the `maven:3.9-eclipse-temurin-26-alpine` builder feeds an `eclipse-temurin:25-jre-alpine` runtime. The builder JDK can be newer than the runtime because `pom.xml` compiles with `<release>25</release>`; raise that only together with the runtime image. The runtime only adds `bash`, `inotify-tools` and `file`; keep it minimal. The Dockerfile is the source of truth for the image versions.
- The container runs as non-root `ocruser` (UID 1039, group `ocrgroup` GID 65538). Only `/app`, `/ocr-scripts`, `/ocr-input` and `/ocr-output` belong to it. Don't add runtime steps that need root.
- CI (`.github/workflows/BuildAppAndPublishDockerImage.yml`) runs `mvn verify` and builds `linux/amd64` and `linux/arm64/v8`. On non-PR events it pushes to `ghcr.io/fherling/searchablepdf` and signs with cosign. Dependabot keeps dependencies up to date.
- `.github/copilot-instructions.md` and `.github/instructions/security.instructions.md` apply here too. The security rules are mandatory when you touch file handling, paths, subprocesses or the Dockerfile:
  - Treat every input PDF as malicious. Enforce type, size and dimension limits, and never execute active content (JavaScript, `/AA` actions, embedded files).
  - Normalize paths and confirm they stay inside the input/output directories. Reject absolute paths and `..`.
  - Run subprocesses with argument arrays, never a shell string, and always set a timeout.
  - Never hardcode secrets. Keep secrets and PII out of logs.
  - Fail closed: if a check is uncertain, reject the input.
