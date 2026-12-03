package com.finguard.compliance.kyc;

import com.finguard.compliance.core.ImagePreprocessor;
import com.finguard.compliance.core.OcrLine;
import com.finguard.compliance.infra.ComplianceService;
import net.sourceforge.tess4j.ITessAPI;
import net.sourceforge.tess4j.Tesseract;
import net.sourceforge.tess4j.Word;
import org.springframework.beans.factory.annotation.Value;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Tesseract via Tess4J. Needs the native Tesseract library plus eng.traineddata:
 *  - Windows: Tess4J bundles the DLLs; set TESSDATA_PATH to a folder containing eng.traineddata
 *  - Linux/Docker: apt-get install tesseract-ocr libtesseract-dev; tessdata is usually /usr/share/tesseract-ocr/5/tessdata
 */
@ComplianceService
public class TesseractOcrEngine implements OcrEngine {

    private static final double RETRY_BELOW = 70.0;

    private final String tessdataPath;
    private final String language;

    public TesseractOcrEngine(@Value("${finguard.compliance.tessdata-path:}") String tessdataPath,
                              @Value("${finguard.compliance.ocr-language:eng}") String language) {
        this.tessdataPath = tessdataPath;
        this.language = language;
    }

    @Override
    public OcrOutput recognise(List<BufferedImage> pages) {
        List<OcrLine> all = new ArrayList<>();
        for (BufferedImage page : pages) {
            BufferedImage enhanced = ImagePreprocessor.enhance(page);
            List<OcrLine> best = run(enhanced);
            if (mean(best) < RETRY_BELOW) {                       // second attempt on a hard-thresholded image
                List<OcrLine> alt = run(ImagePreprocessor.binarize(enhanced));
                if (mean(alt) > mean(best)) best = alt;
            }
            all.addAll(best);
        }
        return new OcrOutput(all, mean(all), "tesseract");
    }

    private List<OcrLine> run(BufferedImage img) {
        try {
            Tesseract t = new Tesseract();                       // Tesseract instances are not thread-safe: one per call
            if (tessdataPath != null && !tessdataPath.isBlank()) t.setDatapath(tessdataPath);
            t.setLanguage(language);
            t.setPageSegMode(6);                                 // single uniform block: best for ID cards
            t.setVariable("user_defined_dpi", "300");
            List<OcrLine> out = new ArrayList<>();
            for (Word w : t.getWords(img, ITessAPI.TessPageIteratorLevel.RIL_TEXTLINE)) {
                String text = w.getText() == null ? "" : w.getText().trim();
                if (!text.isEmpty()) out.add(new OcrLine(text, w.getConfidence()));
            }
            return out;
        } catch (RuntimeException | LinkageError e) {            // LinkageError = native library not found
            throw new OcrUnavailableException("Tesseract is not available: " + e.getMessage(), e);
        }
    }

    private static double mean(List<OcrLine> lines) {
        return lines.isEmpty() ? 0 : lines.stream().mapToDouble(OcrLine::confidence).average().orElse(0);
    }
}
