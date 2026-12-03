package com.finguard.compliance.infra;

import com.finguard.compliance.core.FileSignature;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.HttpStatus;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Integrity checks on uploads and PDF -> image conversion for OCR. */
public final class DocumentImages {

    public static final int MAX_PDF_PAGES = 5;
    public static final int OCR_PAGES = 3;
    private static final long MAX_PIXELS = 40_000_000L;     // decompression-bomb guard
    private static final int MIN_SIDE = 300;

    private DocumentImages() {}

    /** Throws ComplianceException if the bytes are not a readable, reasonable PDF/JPEG/PNG. */
    public static void assertIntact(byte[] bytes, FileSignature sig) {
        try {
            if (sig == FileSignature.PDF) {
                try (PDDocument doc = Loader.loadPDF(bytes)) {
                    if (doc.isEncrypted()) throw bad("PDF is password-protected");
                    int pages = doc.getNumberOfPages();
                    if (pages < 1 || pages > MAX_PDF_PAGES) throw bad("PDF must have between 1 and " + MAX_PDF_PAGES + " pages");
                }
            } else {
                try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                    Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
                    if (!readers.hasNext()) throw bad("Image cannot be decoded");
                    ImageReader r = readers.next();
                    try {
                        r.setInput(in);
                        int w = r.getWidth(0), h = r.getHeight(0);
                        if ((long) w * h > MAX_PIXELS) throw bad("Image dimensions are too large");
                        if (Math.min(w, h) < MIN_SIDE) throw bad("Image resolution is too low (min " + MIN_SIDE + "px)");
                        r.read(0);                                   // full decode proves the file is not truncated/corrupt
                    } finally { r.dispose(); }
                }
            }
        } catch (ComplianceException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw bad("File is corrupt or unreadable");
        }
    }

    /** One image per page (PDF rendered at 300 DPI, max OCR_PAGES pages). */
    public static List<BufferedImage> toImages(byte[] bytes, FileSignature sig) throws IOException {
        List<BufferedImage> out = new ArrayList<>();
        if (sig == FileSignature.PDF) {
            try (PDDocument doc = Loader.loadPDF(bytes)) {
                PDFRenderer renderer = new PDFRenderer(doc);
                int n = Math.min(doc.getNumberOfPages(), OCR_PAGES);
                for (int i = 0; i < n; i++) out.add(renderer.renderImageWithDPI(i, 300, ImageType.GRAY));
            }
        } else {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) throw new IOException("Unreadable image");
            out.add(img);
        }
        return out;
    }

    private static ComplianceException bad(String msg) {
        return new ComplianceException(HttpStatus.BAD_REQUEST, "INVALID_FILE", msg);
    }
}
