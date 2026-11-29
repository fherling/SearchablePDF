package com.amazon.textract.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PDFDocumentTest {

    private static final BufferedImage IMAGE = new BufferedImage(2480, 3508, BufferedImage.TYPE_INT_RGB);

    private static byte[] render(BufferedImage image, List<TextLine> lines, float pageWidth, float pageHeight)
            throws IOException {
        var doc = new PDFDocument();
        try {
            doc.addPage(image, ImageType.JPEG, lines, pageWidth, pageHeight);
            var out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        } finally {
            doc.close();
        }
    }

    private static String extractText(byte[] pdf) throws IOException {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    @Test
    void addPage_usesGivenPageSizeInPoints() throws IOException {
        var pdf = render(IMAGE, List.of(), 595.2f, 841.92f);

        try (var doc = Loader.loadPDF(pdf)) {
            var box = doc.getPage(0).getMediaBox();
            assertEquals(595.2f, box.getWidth(), 0.01f);
            assertEquals(841.92f, box.getHeight(), 0.01f);
        }
    }

    @Test
    void addPage_withoutPageSize_keepsImagePixelSize() throws IOException {
        var doc = new PDFDocument();
        var out = new ByteArrayOutputStream();
        try {
            doc.addPage(IMAGE, ImageType.JPEG, List.of());
            doc.save(out);
        } finally {
            doc.close();
        }
        try (var loaded = Loader.loadPDF(out.toByteArray())) {
            assertEquals(2480f, loaded.getPage(0).getMediaBox().getWidth(), 0.01f);
        }
    }

    @Test
    void addPage_writesSearchableText() throws IOException {
        var lines = List.of(new TextLine(0.1, 0.1, 0.5, 0.02, "Hello World"));

        var text = extractText(render(IMAGE, lines, 595.2f, 841.92f));

        assertTrue(text.contains("Hello World"), text);
    }

    @Test
    void addPage_replacesCharactersTheFontCannotEncode() throws IOException {
        var lines = List.of(new TextLine(0.1, 0.1, 0.5, 0.02, "Grüße 日本\tEnde"));

        var text = extractText(render(IMAGE, lines, 595.2f, 841.92f));

        assertTrue(text.contains("Grüße ?? Ende"), text);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void addPage_skipsEmptyAndBlankLinesWithoutHanging() throws IOException {
        var lines = List.of(
                new TextLine(0.1, 0.1, 0.5, 0.02, ""),
                new TextLine(0.1, 0.2, 0.5, 0.02, "   "),
                new TextLine(0.1, 0.3, 0.5, 0.02, null),
                new TextLine(0.1, 0.4, 0.5, 0.02, "Text"));

        var text = extractText(render(IMAGE, lines, 595.2f, 841.92f));

        assertTrue(text.contains("Text"), text);
    }

    @Test
    @Timeout(value = 5, unit = TimeUnit.SECONDS)
    void addPage_handlesZeroSizedBoundingBox() throws IOException {
        var lines = List.of(new TextLine(0.1, 0.1, 0.0, 0.0, "Tiny"));

        assertDoesNotThrow(() -> render(IMAGE, lines, 595.2f, 841.92f));
    }
}
