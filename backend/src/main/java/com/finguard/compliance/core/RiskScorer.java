package com.finguard.compliance.core;

import java.util.List;

/** Customer risk scoring. KYC (data quality) and AML (screening) scores are kept separate, then combined. */
public final class RiskScorer {

    public enum Level { LOW, MEDIUM, HIGH;
        public boolean exceeds(Level other) { return ordinal() > other.ordinal(); } }
    public enum Disposition { OPEN, FALSE_POSITIVE, TRUE_MATCH }
    public enum Jurisdiction { NORMAL, ELEVATED, HIGH }

    public record KycSignals(boolean lowOcrConfidence, boolean nameMismatch, boolean dobMismatch,
                             boolean numberMismatch, boolean formatInvalid) {
        public static KycSignals none() { return new KycSignals(false, false, false, false, false); }
    }
    public record AmlSignal(ListType type, double score, Disposition disposition) {}
    public record Assessment(int kycScore, int amlScore, int overallScore, Level level) {}

    private RiskScorer() {}

    public static int kycScore(KycSignals s) {
        int p = 0;
        if (s.lowOcrConfidence()) p += 10;
        if (s.nameMismatch()) p += 25;
        if (s.dobMismatch()) p += 30;
        if (s.numberMismatch()) p += 30;
        if (s.formatInvalid()) p += 20;
        return Math.min(100, p);
    }

    /** False positives contribute nothing; open and confirmed hits do. */
    public static int amlScore(List<AmlSignal> signals, Jurisdiction j) {
        int p = switch (j) { case HIGH -> 40; case ELEVATED -> 15; case NORMAL -> 0; };
        int hits = 0;
        for (AmlSignal s : signals) {
            if (s.disposition() == Disposition.FALSE_POSITIVE) continue;
            boolean confirmed = s.disposition() == Disposition.TRUE_MATCH;
            hits = Math.max(hits, switch (s.type()) {
                case SANCTIONS -> confirmed ? 100 : (s.score() >= 0.93 ? 85 : 60);
                case PEP -> confirmed ? 50 : 40;
                case ADVERSE_MEDIA -> confirmed ? 45 : 30;
            });
        }
        return Math.min(100, Math.max(p, hits) + (p > 0 && hits > 0 ? Math.min(p, hits) / 4 : 0));
    }

    public static Assessment assess(KycSignals k, List<AmlSignal> aml, Jurisdiction j) {
        int ks = kycScore(k), as = amlScore(aml, j);
        int overall = Math.min(100, Math.max(ks, as) + Math.min(ks, as) / 4);
        return new Assessment(ks, as, overall, level(overall));
    }

    public static Level level(int score) {
        return score >= 60 ? Level.HIGH : score >= 30 ? Level.MEDIUM : Level.LOW;
    }
}
