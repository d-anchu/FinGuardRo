package com.finguard.compliance.core;

/** One recognised text line and Tesseract's confidence for it (0-100). */
public record OcrLine(String text, double confidence) {}
