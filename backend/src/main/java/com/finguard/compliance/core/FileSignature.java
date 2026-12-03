package com.finguard.compliance.core;

/** Detects the real file type from magic bytes - the client-supplied Content-Type is never trusted. */
public enum FileSignature {
    PDF("application/pdf"), JPEG("image/jpeg"), PNG("image/png"), UNKNOWN(null);

    private final String mime;

    FileSignature(String mime) { this.mime = mime; }

    public String mime() { return mime; }

    public static FileSignature detect(byte[] b) {
        if (b == null || b.length < 8) return UNKNOWN;
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return PDF;
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return JPEG;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
            && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) return PNG;
        return UNKNOWN;
    }
}
