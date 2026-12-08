package com.finguard.compliance.kyc;

import com.finguard.compliance.infra.ComplianceService;

import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Legacy Tesseract OCR engine replaced by the decoupled Python ocr-service (PaddleOCR + YOLO11 + InsightFace).
 * Kept as a no-op OcrEngine bean so legacy single-document services remain linkable.
 */
@ComplianceService
public class TesseractOcrEngine implements OcrEngine {

    @Override
    public OcrOutput recognise(List<BufferedImage> pages) {
        return new OcrOutput(List.of(), 0.0, "disabled-legacy-tesseract");
    }
}
