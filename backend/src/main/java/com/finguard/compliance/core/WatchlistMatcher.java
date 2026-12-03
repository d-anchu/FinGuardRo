package com.finguard.compliance.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Screens one person against watchlist entries (sanctions, PEP, adverse media). */
public final class WatchlistMatcher {

    public record Subject(String name, LocalDate dateOfBirth) {}

    public record Entry(UUID id, ListType type, String name, List<String> aliases, LocalDate dateOfBirth,
                        String country, String source, String category, String detail) {}

    public record Match(Entry entry, double score, String matchedName, String dobRelation, boolean strong) {}

    private WatchlistMatcher() {}

    public static List<Match> screen(Subject subject, List<Entry> entries, double potentialThreshold, double strongThreshold) {
        List<Match> out = new ArrayList<>();
        for (Entry e : entries) {
            String bestName = e.name();
            double best = NameMatcher.similarity(subject.name(), e.name(), false);
            for (String alias : e.aliases()) {
                double s = NameMatcher.similarity(subject.name(), alias, false);
                if (s > best) { best = s; bestName = alias; }
            }
            if (best < 0.7) continue;                       // cannot reach the threshold after adjustment

            String rel = dobRelation(subject.dateOfBirth(), e.dateOfBirth());
            double adjusted = switch (rel) {
                case "MATCH" -> Math.min(1.0, best + 0.05);
                case "CONFLICT" -> best * 0.8;
                default -> best;
            };
            if (adjusted >= potentialThreshold) {
                out.add(new Match(e, round(adjusted), bestName, rel, adjusted >= strongThreshold));
            }
        }
        out.sort(Comparator.comparingDouble(Match::score).reversed());
        return out;
    }

    static String dobRelation(LocalDate a, LocalDate b) {
        if (a == null || b == null) return "UNKNOWN";
        if (a.equals(b)) return "MATCH";
        if (a.getYear() == b.getYear()) return "YEAR_MATCH";
        return "CONFLICT";
    }

    private static double round(double v) { return Math.round(v * 1000.0) / 1000.0; }
}
