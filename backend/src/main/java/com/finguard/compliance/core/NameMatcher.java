package com.finguard.compliance.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Fuzzy person-name comparison (Jaro-Winkler on order-insensitive tokens). */
public final class NameMatcher {

    private static final Set<String> TITLES = Set.of(
        "mr", "mrs", "ms", "miss", "dr", "shri", "shree", "smt", "sri", "kumari", "late", "md", "sh", "prof");

    private NameMatcher() {}

    public static List<String> tokens(String name) {
        if (name == null) return List.of();
        String n = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
        List<String> out = new ArrayList<>();
        for (String t : n.split(" ")) if (!t.isEmpty() && !TITLES.contains(t)) out.add(t);
        return out;
    }

    /**
     * Similarity 0..1. Word order is ignored ("Sharma Rahul" == "Rahul Sharma").
     * With allowInitials a single letter matches any word starting with it ("R Sharma" ~ "Rahul Sharma") -
     * useful when comparing a customer's own documents, never when screening watchlists.
     */
    public static double similarity(String a, String b, boolean allowInitials) {
        List<String> ta = tokens(a), tb = tokens(b);
        if (ta.isEmpty() || tb.isEmpty()) return 0;
        List<String> small = ta.size() <= tb.size() ? ta : tb;
        List<String> large = ta.size() <= tb.size() ? tb : ta;

        boolean[] used = new boolean[large.size()];
        double sum = 0;
        for (String s : small) {
            double best = 0;
            int bi = -1;
            for (int i = 0; i < large.size(); i++) {
                if (used[i]) continue;
                double sc = tokenScore(s, large.get(i), allowInitials);
                if (sc > best) { best = sc; bi = i; }
            }
            if (bi >= 0) used[bi] = true;
            sum += best;
        }
        double base = sum / small.size();
        if (small.size() == 1 && large.size() > 1) return Math.min(base, 0.6);   // lone word never a strong match
        double penalty = Math.max(0.7, 1.0 - 0.1 * (large.size() - small.size()));
        return base * penalty;
    }

    private static double tokenScore(String x, String y, boolean allowInitials) {
        if (allowInitials && (x.length() == 1 || y.length() == 1)) {
            return x.charAt(0) == y.charAt(0) ? 0.85 : 0;
        }
        return jaroWinkler(x, y);
    }

    static double jaroWinkler(String a, String b) {
        double j = jaro(a, b);
        if (j < 0.7) return j;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(a.length(), b.length())); i++) {
            if (a.charAt(i) == b.charAt(i)) prefix++; else break;
        }
        return j + prefix * 0.1 * (1 - j);
    }

    static double jaro(String a, String b) {
        if (a.equals(b)) return 1.0;
        int la = a.length(), lb = b.length();
        if (la == 0 || lb == 0) return 0;
        int range = Math.max(0, Math.max(la, lb) / 2 - 1);
        boolean[] ma = new boolean[la], mb = new boolean[lb];
        int matches = 0;
        for (int i = 0; i < la; i++) {
            int from = Math.max(0, i - range), to = Math.min(lb - 1, i + range);
            for (int k = from; k <= to; k++) {
                if (!mb[k] && a.charAt(i) == b.charAt(k)) { ma[i] = mb[k] = true; matches++; break; }
            }
        }
        if (matches == 0) return 0;
        int t = 0, k = 0;
        for (int i = 0; i < la; i++) {
            if (!ma[i]) continue;
            while (!mb[k]) k++;
            if (a.charAt(i) != b.charAt(k)) t++;
            k++;
        }
        double m = matches;
        return (m / la + m / lb + (m - t / 2.0) / m) / 3.0;
    }
}
