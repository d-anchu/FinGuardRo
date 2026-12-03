package com.finguard.compliance.core;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns OCR lines of an Indian identity document into structured fields.
 * Pure function: no I/O, no framework. Anything it cannot find is returned as null so the
 * document is routed to a human reviewer rather than guessed.
 */
public final class IdentityFieldExtractor {

    public record Extracted(String fullName, LocalDate dateOfBirth, String documentNumber,
                            LocalDate expiryDate, String address, Map<String, Double> fieldConfidence) {}

    private record Hit<T>(T value, int line) {}

    private static final Pattern DATE_NUM = Pattern.compile("(?<!\\d)(\\d{1,2})[/\\-. ](\\d{1,2})[/\\-. ](\\d{4})(?!\\d)");
    private static final Pattern DATE_ISO = Pattern.compile("(?<!\\d)(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})(?!\\d)");
    private static final Pattern DATE_TXT = Pattern.compile(
        "(?<!\\d)(\\d{1,2})[ \\-/.]*(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)[A-Z]*[ \\-/.,]*(\\d{4})(?!\\d)",
        Pattern.CASE_INSENSITIVE);
    private static final List<String> MONTHS =
        List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");

    private static final Pattern DOB_LABEL = Pattern.compile("(?i)(date\\s*of\\s*birth|birth\\s*date|\\bd\\s*\\.?\\s*o\\s*\\.?\\s*b\\b)");
    private static final Pattern EXP_LABEL = Pattern.compile(
        "(?i)(date\\s*of\\s*expiry|expiry|expires|valid\\s*(?:up\\s*to|upto|till|until|thru)|validity)");
    private static final Pattern ANY_DATE_LABEL = Pattern.compile(
        "(?i)(date\\s*of\\s*birth|birth\\s*date|\\bd\\s*\\.?\\s*o\\s*\\.?\\s*b\\b|date\\s*of\\s*expiry|expiry|valid|date\\s*of\\s*issue|issue)");

    private static final Pattern NAME_LABEL = Pattern.compile("(?i)^\\W*(?:full\\s+)?name\\b\\s*[:\\-]?\\s*(.*)$");
    private static final Pattern SURNAME_LABEL = Pattern.compile("(?i)^\\W*surname\\b\\s*[:\\-]?\\s*(.*)$");
    private static final Pattern GIVEN_LABEL = Pattern.compile("(?i)^\\W*given\\s*name(?:\\(s\\)|s)?\\s*[:\\-]?\\s*(.*)$");
    private static final Pattern ADDRESS_LABEL = Pattern.compile("(?i)^\\W*(?:address|addr)\\b\\s*[:\\-]?\\s*(.*)$");
    private static final Pattern PIN = Pattern.compile("(?<!\\d)[1-9]\\d{5}(?!\\d)");
    private static final Pattern LABEL_LIKE = Pattern.compile("^[A-Za-z' /().]{2,30}\\s*:");

    private static final java.util.Set<String> NOT_A_NAME = java.util.Set.of(
        "GOVERNMENT", "INDIA", "UNIQUE", "AUTHORITY", "IDENTIFICATION", "INCOME", "TAX", "DEPARTMENT",
        "ELECTION", "COMMISSION", "FATHER", "MOTHER", "HUSBAND", "MALE", "FEMALE", "ADDRESS", "PASSPORT",
        "REPUBLIC", "LICENCE", "LICENSE", "CARD", "SIGNATURE", "DOB", "YEAR", "BIRTH", "PERMANENT",
        "ACCOUNT", "NUMBER", "ISSUE", "VALID", "EXPIRY", "NATIONALITY", "PLACE", "TRANSPORT");

    private static final Map<DocType, Pattern> NUMBER_PATTERNS = Map.of(
        DocType.AADHAAR, Pattern.compile("(?<!\\d)(?<!\\d\\s)[2-9]\\d{3}\\s?\\d{4}\\s?\\d{4}(?!\\s?\\d)"),
        DocType.PAN, Pattern.compile("\\b[A-Z]{5}\\d{4}[A-Z]\\b"),
        DocType.PASSPORT, Pattern.compile("\\b[A-Z]\\d{7}\\b"),
        DocType.DRIVING_LICENCE, Pattern.compile("\\b[A-Z]{2}[\\s\\-]?\\d{2}[\\s\\-]?(?:19|20)\\d{2}[\\s\\-]?\\d{7}\\b"),
        DocType.VOTER_ID, Pattern.compile("\\b[A-Z]{3}\\d{7}\\b"));

    private IdentityFieldExtractor() {}

    public static Extracted extract(List<OcrLine> lines, DocType type, LocalDate today) {
        Map<String, Double> conf = new HashMap<>();

        Hit<LocalDate> dob = labelledDate(lines, DOB_LABEL);
        if (dob == null && type != DocType.PASSPORT && type != DocType.DRIVING_LICENCE) {
            dob = earliestDate(lines, today);          // Aadhaar / PAN / Voter: DOB is the only date
        }
        Hit<LocalDate> expiry = type.hasExpiry() ? labelledDate(lines, EXP_LABEL) : null;
        Hit<String> number = findNumber(lines, type);
        Hit<String> name = findName(lines, type, dob == null ? -1 : dob.line());
        Hit<String> address = findAddress(lines);

        put(conf, "fullName", name, lines);
        put(conf, "dateOfBirth", dob, lines);
        put(conf, "documentNumber", number, lines);
        put(conf, "expiryDate", expiry, lines);
        put(conf, "address", address, lines);

        return new Extracted(
            name == null ? null : name.value(),
            dob == null ? null : dob.value(),
            number == null ? null : number.value(),
            expiry == null ? null : expiry.value(),
            address == null ? null : address.value(),
            conf);
    }

    // ------------------------------------------------------------------ dates

    static LocalDate firstDate(String s) {
        int bestPos = Integer.MAX_VALUE;
        LocalDate best = null;
        Matcher m = DATE_NUM.matcher(s);
        while (m.find()) {
            LocalDate d = date(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            if (d == null) d = date(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
            if (d != null && m.start() < bestPos) { bestPos = m.start(); best = d; }
        }
        m = DATE_ISO.matcher(s);
        while (m.find()) {
            LocalDate d = date(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            if (d != null && m.start() < bestPos) { bestPos = m.start(); best = d; }
        }
        m = DATE_TXT.matcher(s);
        while (m.find()) {
            int month = MONTHS.indexOf(m.group(2).toUpperCase(Locale.ROOT)) + 1;
            LocalDate d = date(Integer.parseInt(m.group(3)), month, Integer.parseInt(m.group(1)));
            if (d != null && m.start() < bestPos) { bestPos = m.start(); best = d; }
        }
        return best;
    }

    private static LocalDate date(int y, int m, int d) {
        if (y < 1900 || y > 2100) return null;
        try { return LocalDate.of(y, m, d); } catch (DateTimeException e) { return null; }
    }

    private static Hit<LocalDate> labelledDate(List<OcrLine> lines, Pattern label) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = label.matcher(lines.get(i).text());
            if (!m.find()) continue;
            LocalDate d = firstDate(lines.get(i).text().substring(m.end()));
            if (d != null) return new Hit<>(d, i);
            if (i + 1 < lines.size() && !ANY_DATE_LABEL.matcher(lines.get(i + 1).text()).find()) {
                d = firstDate(lines.get(i + 1).text());
                if (d != null) return new Hit<>(d, i + 1);
            }
        }
        return null;
    }

    private static Hit<LocalDate> earliestDate(List<OcrLine> lines, LocalDate today) {
        Hit<LocalDate> best = null;
        for (int i = 0; i < lines.size(); i++) {
            LocalDate d = firstDate(lines.get(i).text());
            if (d != null && d.isBefore(today) && (best == null || d.isBefore(best.value()))) best = new Hit<>(d, i);
        }
        return best;
    }

    // ------------------------------------------------------------------ number

    private static Hit<String> findNumber(List<OcrLine> lines, DocType type) {
        Pattern p = NUMBER_PATTERNS.get(type);
        Hit<String> firstInvalid = null;
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = p.matcher(lines.get(i).text().toUpperCase(Locale.ROOT));
            while (m.find()) {
                String cand = DocumentNumbers.normalize(m.group());
                if (DocumentNumbers.isValid(type, cand)) return new Hit<>(cand, i);
                if (firstInvalid == null) firstInvalid = new Hit<>(cand, i);
            }
        }
        return firstInvalid;     // looks like a number but fails checksum/format -> reviewer corrects it
    }

    // ------------------------------------------------------------------ name

    private static Hit<String> findName(List<OcrLine> lines, DocType type, int dobLine) {
        if (type == DocType.PASSPORT) {
            Hit<String> sur = labelValue(lines, SURNAME_LABEL);
            Hit<String> giv = labelValue(lines, GIVEN_LABEL);
            if (sur != null && giv != null) return new Hit<>(display(giv.value() + " " + sur.value()), Math.min(sur.line(), giv.line()));
        }
        Hit<String> labelled = labelValue(lines, NAME_LABEL);
        if (labelled != null) return new Hit<>(display(labelled.value()), labelled.line());

        if (dobLine >= 0) {                       // Aadhaar layout: the name sits just above the DOB line
            for (int i = dobLine - 1; i >= Math.max(0, dobLine - 2); i--) {
                String c = cleanName(lines.get(i).text());
                if (looksLikeName(c)) return new Hit<>(display(c), i);
            }
        }
        return null;
    }

    private static Hit<String> labelValue(List<OcrLine> lines, Pattern label) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = label.matcher(lines.get(i).text());
            if (!m.find()) continue;
            String v = cleanName(m.group(1));
            if (looksLikeName(v)) return new Hit<>(v, i);
            if (i + 1 < lines.size() && !LABEL_LIKE.matcher(lines.get(i + 1).text()).find()) {
                String next = cleanName(lines.get(i + 1).text());
                if (looksLikeName(next)) return new Hit<>(next, i + 1);
            }
        }
        return null;
    }

    private static String cleanName(String s) {
        if (s == null) return "";
        String letters = s.replaceAll("[^\\p{L} .'\\-]", " ").replaceAll("\\s+", " ").trim();
        return letters.replaceAll("^[ .'\\-]+|[ .'\\-]+$", "");
    }

    private static boolean looksLikeName(String c) {
        if (c == null || c.length() < 2) return false;
        for (String w : c.toUpperCase(Locale.ROOT).split("[ .'\\-]+")) {   // whole words: "Kamaleshwar" is fine
            if (NOT_A_NAME.contains(w)) return false;
        }
        return true;
    }

    /** ALL CAPS OCR output -> Title Case so reviewers read it comfortably. */
    private static String display(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        if (!t.equals(t.toUpperCase(Locale.ROOT))) return t;
        StringBuilder sb = new StringBuilder();
        for (String w : t.toLowerCase(Locale.ROOT).split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ address

    private static Hit<String> findAddress(List<OcrLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = ADDRESS_LABEL.matcher(lines.get(i).text());
            if (!m.find()) continue;
            List<String> parts = new ArrayList<>();
            String first = m.group(1).trim();
            if (!first.isEmpty()) parts.add(first);
            boolean done = PIN.matcher(first).find();
            for (int j = i + 1; j < lines.size() && parts.size() < 4 && !done; j++) {
                String t = lines.get(j).text().trim();
                if (t.isEmpty()) continue;
                if (LABEL_LIKE.matcher(t).find()) break;
                parts.add(t);
                done = PIN.matcher(t).find();
            }
            if (!parts.isEmpty()) {
                String joined = Normalizer.normalize(String.join(", ", parts), Normalizer.Form.NFC)
                    .replaceAll("\\s+", " ").replaceAll("[|]", "").trim();
                return joined.length() >= 8 ? new Hit<>(joined, i) : null;
            }
        }
        return null;
    }

    private static void put(Map<String, Double> conf, String key, Hit<?> h, List<OcrLine> lines) {
        if (h != null) conf.put(key, lines.get(h.line()).confidence());
    }
}
