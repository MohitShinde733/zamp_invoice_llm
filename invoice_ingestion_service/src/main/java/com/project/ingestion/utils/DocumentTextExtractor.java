package com.project.ingestion.utils;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Component
@Slf4j
public class DocumentTextExtractor {
    @org.springframework.beans.factory.annotation.Value("${app.ocr.dpi:150}")
    private int ocrDpi;
    public String extract(String storageUri, String filename) {
        long t0 = System.currentTimeMillis();
        try {
            String lower = filename == null ? "" : filename.toLowerCase();
            Path path = Path.of(storageUri);
            String result;
            if (lower.endsWith(".txt")) {
                result = Files.readString(path);
            } else if (lower.endsWith(".pdf")) {
                result = extractPdf(storageUri);
            } else if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
                log.info("ocr.image.start filename={}", filename);
                result = ocrImage(path);
            } else {
                result = "[UNSUPPORTED_TEXT_EXTRACTION] filename=" + filename;
            }
            log.info("text.extract.done filename={} chars={} tookMs={}", filename, result == null ? 0 : result.length(), (System.currentTimeMillis()-t0));
            return result;
        } catch (Exception e) {
            log.error("text.extract.error filename={} tookMs={} msg={}", filename, (System.currentTimeMillis()-t0), e.getMessage(), e);
            return "[EXTRACTION_ERROR] " + e.getMessage();
        }
    }

    private String extractPdf(String storageUri) throws Exception {
        long t0 = System.currentTimeMillis();
        try (PDDocument doc = Loader.loadPDF(new File(storageUri))) {
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(doc);
            if (text != null && text.trim().length() > 30) {
                log.info("pdf.text_layer.found pages={} chars={} tookMs={}", doc.getNumberOfPages(), text.length(), (System.currentTimeMillis()-t0));
                return text;
            }
            log.info("pdf.text_layer.empty pages={} falling_back_to_ocr tookMs={}", doc.getNumberOfPages(), (System.currentTimeMillis()-t0));
            return ocrPdf(doc);
        }
    }

    private String ocrPdf(PDDocument doc) throws Exception {
        long t0 = System.currentTimeMillis();
        PDFRenderer renderer = new PDFRenderer(doc);
        List<String> pages = new ArrayList<>();
        for (int i = 0; i < doc.getNumberOfPages(); i++) {
            long tp = System.currentTimeMillis();
            BufferedImage image = renderer.renderImageWithDPI(i, ocrDpi);
            Path temp = Files.createTempFile("invoice-page-" + i + "-", ".png");
            try {
                ImageIO.write(image, "png", temp.toFile());
                String pageText = ocrImage(temp);
                pages.add(pageText);
                log.info("ocr.page.done page={} chars={} tookMs={}", i+1, pageText == null ? 0 : pageText.length(), (System.currentTimeMillis()-tp));
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        String joined = pages.stream().filter(s -> s != null && !s.isBlank()).collect(Collectors.joining("\n\n---PAGE---\n\n"));
        log.info("ocr.pdf.done pages={} totalChars={} tookMs={}", doc.getNumberOfPages(), joined.length(), (System.currentTimeMillis()-t0));
        return joined.isBlank() ? "[SCANNED_PDF_NO_TEXT_LAYER]" : joined;
    }

    private String ocrImage(Path imagePath) throws Exception {
        ProcessBuilder pb = new ProcessBuilder("tesseract", imagePath.toString(), "stdout", "-l", "eng");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            output = br.lines().collect(Collectors.joining("\n"));
        }
        boolean ok = p.waitFor(60, TimeUnit.SECONDS);
        if (!ok) {
            p.destroyForcibly();
            return "[OCR_TIMEOUT]";
        }
        if (p.exitValue() != 0) {
            return "[OCR_ERROR] " + output;
        }
        return output == null ? "" : output.trim();
    }
}
