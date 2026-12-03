package com.finguard.compliance.aml;

import com.finguard.compliance.core.ListType;
import com.finguard.compliance.core.WatchlistMatcher.Entry;
import com.finguard.compliance.infra.ComplianceException;
import com.finguard.compliance.infra.ComplianceService;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Sanctions / PEP / adverse-media entries. Cached in memory (fine for tens of thousands of rows; use pg_trgm beyond that). */
@ComplianceService
public class WatchlistService {

    private final JdbcClient jdbc;
    private volatile List<Entry> cache;

    public WatchlistService(JdbcClient jdbc) { this.jdbc = jdbc; }

    public List<Entry> active() {
        List<Entry> c = cache;
        return c != null ? c : reload();
    }

    public synchronized List<Entry> reload() {
        List<Entry> list = jdbc.sql("""
            SELECT id, list_type, name, aliases, date_of_birth, country, source, category, detail
            FROM watchlist_entries WHERE active = TRUE""")
            .query((rs, i) -> new Entry(rs.getObject("id", UUID.class), ListType.valueOf(rs.getString("list_type")),
                rs.getString("name"), aliases(rs.getString("aliases")), rs.getObject("date_of_birth", LocalDate.class),
                rs.getString("country") == null ? null : rs.getString("country").trim(),
                rs.getString("source"), rs.getString("category"), rs.getString("detail")))
            .list();
        cache = List.copyOf(list);
        return cache;
    }

    public long count() {
        return jdbc.sql("SELECT COUNT(*) FROM watchlist_entries WHERE active = TRUE").query(Long.class).single();
    }

    public UUID add(ListType type, String name, List<String> aliases, LocalDate dob, String country,
                    String source, String category, String detail) {
        if (name == null || name.isBlank()) throw ComplianceException.bad("INVALID_ENTRY", "name is required");
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO watchlist_entries (id, list_type, name, aliases, date_of_birth, country, source, category, detail)
            VALUES (:id, :t, :n, :al, :dob, :c, :s, :cat, :d)""")
            .param("id", id).param("t", type.name()).param("n", name.trim())
            .param("al", aliases == null ? "" : String.join("|", aliases))
            .param("dob", dob).param("c", country == null || country.isBlank() ? null : country.trim().toUpperCase())
            .param("s", source == null || source.isBlank() ? "MANUAL" : source)
            .param("cat", category).param("d", detail).update();
        reload();
        return id;
    }

    public void deactivate(UUID id) {
        jdbc.sql("UPDATE watchlist_entries SET active = FALSE WHERE id = :id").param("id", id).update();
        reload();
    }

    /** CSV header: list_type,name,aliases(|-separated),date_of_birth,country,source,category,detail */
    public int importCsv(InputStream in, String defaultSource) {
        int n = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line = r.readLine();                                   // header
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> f = splitCsv(line);
                if (f.size() < 2) continue;
                ListType type = ListType.valueOf(f.get(0).trim().toUpperCase());
                LocalDate dob = null;
                String dobText = col(f, 3);
                if (dobText != null) {
                    try { dob = LocalDate.parse(dobText); }
                    catch (DateTimeParseException e) { throw ComplianceException.bad("INVALID_CSV", "Bad date: " + dobText); }
                }
                List<String> al = col(f, 2) == null ? List.of() : Arrays.asList(col(f, 2).split("\\|"));
                String src = col(f, 5) != null ? col(f, 5) : defaultSource;
                insertNoReload(type, f.get(1).trim(), al, dob, col(f, 4), src, col(f, 6), col(f, 7));
                n++;
            }
        } catch (IOException | IllegalArgumentException e) {
            throw ComplianceException.bad("INVALID_CSV", "Could not read CSV: " + e.getMessage());
        }
        reload();
        return n;
    }

    private void insertNoReload(ListType t, String name, List<String> aliases, LocalDate dob, String country,
                                String source, String category, String detail) {
        jdbc.sql("""
            INSERT INTO watchlist_entries (id, list_type, name, aliases, date_of_birth, country, source, category, detail)
            VALUES (:id, :t, :n, :al, :dob, :c, :s, :cat, :d)""")
            .param("id", UUID.randomUUID()).param("t", t.name()).param("n", name).param("al", String.join("|", aliases))
            .param("dob", dob).param("c", country == null ? null : country.toUpperCase())
            .param("s", source == null ? "IMPORT" : source).param("cat", category).param("d", detail).update();
    }

    private static List<String> aliases(String s) {
        if (s == null || s.isBlank()) return List.of();
        return Arrays.stream(s.split("\\|")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static String col(List<String> f, int i) {
        return i < f.size() && !f.get(i).isBlank() ? f.get(i).trim() : null;
    }

    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') { sb.append('"'); i++; }
                else if (ch == '"') quoted = false;
                else sb.append(ch);
            } else if (ch == '"') quoted = true;
            else if (ch == ',') { out.add(sb.toString()); sb.setLength(0); }
            else sb.append(ch);
        }
        out.add(sb.toString());
        return out;
    }
}
