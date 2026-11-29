package com.amazon.textract.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.List;

/**
 * PDF document wrapper for creating searchable PDFs with OCR text overlay.
 * Modernized with Java 21 features including var keyword and records.
 */
public class PDFDocument {

    private static final Standard14Fonts.FontName FONT_NAME = Standard14Fonts.FontName.COURIER;
    private static final float MIN_FONT_SIZE = 1f;
    private static final float MAX_FONT_SIZE = 500f;
    private static final char REPLACEMENT_CHARACTER = '?';
    private final PDFont font = new PDType1Font(FONT_NAME);
    private final PDDocument document;

    public PDFDocument() {
        this.document = new PDDocument();
    }

    public PDFDocument(String path) throws IOException {
        this.document = Loader.loadPDF(new RandomAccessReadBufferedFile(new File(path)));
    }

    public void addText(int pageIndex, List<TextLine> lines) throws IOException {
        var page = document.getPage(pageIndex);
        var height = page.getMediaBox().getHeight();
        var width = page.getMediaBox().getWidth();

        try (var contentStream = new PDPageContentStream(document, page,
                PDPageContentStream.AppendMode.APPEND, false)) {
            writeTextLayer(contentStream, lines, width, height);
        }
    }

    /**
     * Adds a page whose size equals the image size in pixels (1 pixel = 1 point).
     */
    public void addPage(BufferedImage image, ImageType imageType, List<TextLine> lines) throws IOException {
        addPage(image, imageType, lines, image.getWidth(), image.getHeight());
    }

    /**
     * Adds a page of the given size in points; the image is scaled to fill the page.
     */
    public void addPage(BufferedImage image, ImageType imageType, List<TextLine> lines,
                        float pageWidth, float pageHeight) throws IOException {
        var box = new PDRectangle(pageWidth, pageHeight);
        var page = new PDPage(box);
        page.setMediaBox(box);
        this.document.addPage(page);

        // Create PDF image based on type
        var pdImage = switch (imageType) {
            case JPEG -> JPEGFactory.createFromImage(this.document, image);
            case PNG -> LosslessFactory.createFromImage(this.document, image);
        };

        try (var contentStream = new PDPageContentStream(document, page)) {
            contentStream.drawImage(pdImage, 0, 0, pageWidth, pageHeight);
            writeTextLayer(contentStream, lines, pageWidth, pageHeight);
        }
    }

    /**
     * Writes the lines as invisible text, positioned from Textract's normalized (0-1) bounding boxes.
     */
    private void writeTextLayer(PDPageContentStream contentStream, List<TextLine> lines,
                                float width, float height) throws IOException {
        contentStream.setRenderingMode(RenderingMode.NEITHER);

        for (var textLine : lines) {
            var text = toEncodableText(textLine.text());
            if (text.isBlank()) {
                continue;
            }

            var fontInfo = calculateFontSize(
                text,
                (float) textLine.width() * width,
                (float) textLine.height() * height
            );

            contentStream.beginText();
            contentStream.setFont(this.font, fontInfo.fontSize());
            contentStream.newLineAtOffset(
                (float) textLine.left() * width,
                height - height * (float) textLine.top() - fontInfo.textHeight()
            );
            contentStream.showText(text);
            contentStream.endText();
        }
    }

    /**
     * The Standard-14 font only supports WinAnsi encoding; showText throws on anything else.
     * Whitespace becomes a plain space and every other unsupported character becomes '?'.
     */
    private String toEncodableText(String text) {
        if (text == null) {
            return "";
        }
        var result = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (Character.isWhitespace(codePoint)) {
                result.append(' ');
                return;
            }
            var character = Character.toString(codePoint);
            try {
                font.encode(character);
                result.append(character);
            } catch (IllegalArgumentException | IOException e) {
                result.append(REPLACEMENT_CHARACTER);
            }
        });
        return result.toString();
    }

    /**
     * Picks the font size at which the text width matches the bounding box width,
     * clamped to [MIN_FONT_SIZE, MAX_FONT_SIZE].
     */
    private FontInfo calculateFontSize(String text, float bbWidth, float bbHeight) throws IOException {
        var unitTextWidth = font.getStringWidth(text) / 1000f;
        var unitTextHeight = font.getFontDescriptor().getFontBoundingBox().getHeight() / 1000f;

        var fontSize = unitTextWidth > 0 && bbWidth > 0 ? bbWidth / unitTextWidth : MIN_FONT_SIZE;
        fontSize = Math.clamp(fontSize, MIN_FONT_SIZE, MAX_FONT_SIZE);

        return new FontInfo(fontSize, unitTextHeight * fontSize, unitTextWidth * fontSize);
    }

    public void save(String path) throws IOException {
        this.document.save(new File(path));
    }

    public void save(OutputStream os) throws IOException {
        this.document.save(os);
    }

    public void close() throws IOException {
        this.document.close();
    }
}
