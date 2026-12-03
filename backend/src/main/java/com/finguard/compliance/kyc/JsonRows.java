package com.finguard.compliance.kyc;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Helper: JdbcClient rows come back as Map<String,Object>; columns selected "::text AS x_json" become real JSON. */
final class JsonRows {
    private JsonRows() {}

    static List<Map<String, Object>> expandAll(List<Map<String, Object>> rows, ObjectMapper mapper, String... jsonColumns) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        for (Map<String, Object> r : rows) out.add(expand(r, mapper, jsonColumns));
        return out;
    }

    static Map<String, Object> expand(Map<String, Object> row, ObjectMapper mapper, String... jsonColumns) {
        Map<String, Object> out = new LinkedHashMap<>(row);
        for (String col : jsonColumns) {
            Object v = out.get(col);
            if (v instanceof String s) {
                try { out.put(col, mapper.readTree(s)); } catch (Exception ignored) { /* leave text */ }
            }
        }
        return out;
    }
}
