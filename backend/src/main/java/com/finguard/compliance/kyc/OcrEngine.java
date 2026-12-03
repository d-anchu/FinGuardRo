package com.finguard.compliance.kyc;

import com.finguard.compliance.core.OcrLine;

import java.awt.image.BufferedImage;
import java.util.List;

/** Abstraction over the OCR backend so it can be swapped (e.g. for a cloud OCR) or faked in tests. */
public interface OcrEngine {

    record OcrOutput(List<OcrLine> lines, double meanConfidence, String engine) {}

    /** Thrown when the engine cannot run at all (native library / language data missing). */
    class OcrUnavailableException extends RuntimeException {
        public OcrUnavailableException(String msg, Throwable cause) { super(msg, cause); }
    }

    OcrOutput recognise(List<BufferedImage> pages);
}
