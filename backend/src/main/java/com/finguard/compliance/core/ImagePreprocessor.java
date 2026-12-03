package com.finguard.compliance.core;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;

/** Image clean-up before OCR: greyscale, upscale small scans, contrast stretch, optional Otsu binarisation. */
public final class ImagePreprocessor {

    public static final int TARGET_WIDTH = 1800;
    public static final int MAX_WIDTH = 4200;

    private ImagePreprocessor() {}

    /** Greyscale + resize into a sensible range + contrast stretch. */
    public static BufferedImage enhance(BufferedImage src) {
        BufferedImage g = toGray(src);
        int w = g.getWidth();
        if (w < TARGET_WIDTH) g = scale(g, (double) TARGET_WIDTH / w);
        else if (w > MAX_WIDTH) g = scale(g, (double) MAX_WIDTH / w);
        stretch(g);
        return g;
    }

    public static BufferedImage binarize(BufferedImage gray) {
        BufferedImage g = toGray(gray);
        byte[] px = ((DataBufferByte) g.getRaster().getDataBuffer()).getData();
        int[] hist = new int[256];
        for (byte b : px) hist[b & 0xFF]++;
        int t = otsu(hist, px.length);
        for (int i = 0; i < px.length; i++) px[i] = (byte) ((px[i] & 0xFF) > t ? 255 : 0);
        return g;
    }

    static BufferedImage toGray(BufferedImage src) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        var g = out.createGraphics();
        g.setColor(java.awt.Color.WHITE);                       // flatten transparency onto white
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    static BufferedImage scale(BufferedImage src, double f) {
        int w = Math.max(1, (int) Math.round(src.getWidth() * f)), h = Math.max(1, (int) Math.round(src.getHeight() * f));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        var g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static void stretch(BufferedImage g) {
        byte[] px = ((DataBufferByte) g.getRaster().getDataBuffer()).getData();
        int[] hist = new int[256];
        for (byte b : px) hist[b & 0xFF]++;
        int lo = percentile(hist, px.length, 0.01), hi = percentile(hist, px.length, 0.99);
        if (hi - lo < 20) return;                                // already flat / nearly blank
        for (int i = 0; i < px.length; i++) {
            int v = ((px[i] & 0xFF) - lo) * 255 / (hi - lo);
            px[i] = (byte) Math.max(0, Math.min(255, v));
        }
    }

    private static int percentile(int[] hist, int total, double p) {
        long target = (long) (total * p), acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= target) return i; }
        return 255;
    }

    private static int otsu(int[] hist, int total) {
        double sum = 0;
        for (int i = 0; i < 256; i++) sum += i * (double) hist[i];
        double sumB = 0, best = -1;
        int wB = 0, thr = 127;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            int wF = total - wB;
            if (wF == 0) break;
            sumB += t * (double) hist[t];
            double d = sumB / wB - (sum - sumB) / wF;
            double v = (double) wB * wF * d * d;
            if (v > best) { best = v; thr = t; }
        }
        return thr;
    }
}
