package net.taptech.jcrawler.utils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal RFC 4180 CSV writer, the equivalent of Crawlee's {@code csv-stringify} usage in
 * {@code packages/core/src/storages/dataset.ts}.
 *
 * <p>Fields are quoted only when they contain a comma, a double quote, a carriage return or a line feed;
 * records are separated by {@code \n}. The header comes from the keys of the first item, or from the union of
 * all keys (in first-seen order) when {@code collectAllKeys} is set.
 */
public final class CsvWriter {

    private CsvWriter() {
    }

    public static String write(List<? extends Map<String, ?>> items) {
        return write(items, false);
    }

    public static String write(List<? extends Map<String, ?>> items, boolean collectAllKeys) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        Set<String> header = new LinkedHashSet<>();
        if (collectAllKeys) {
            for (Map<String, ?> item : items) {
                header.addAll(item.keySet());
            }
        } else {
            header.addAll(items.get(0).keySet());
        }
        List<String> columns = new ArrayList<>(header);
        StringBuilder sb = new StringBuilder();
        appendRecord(sb, columns);
        for (Map<String, ?> item : items) {
            List<String> values = new ArrayList<>(columns.size());
            for (String column : columns) {
                values.add(stringify(item.get(column)));
            }
            appendRecord(sb, values);
        }
        return sb.toString();
    }

    private static void appendRecord(StringBuilder sb, List<String> fields) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(quoteIfNeeded(fields.get(i)));
        }
        sb.append('\n');
    }

    private static String stringify(Object value) {
        if (value == null) {
            return "";
        }
        return String.valueOf(value);
    }

    static String quoteIfNeeded(String field) {
        boolean needsQuote = field.indexOf(',') >= 0 || field.indexOf('"') >= 0
                || field.indexOf('\r') >= 0 || field.indexOf('\n') >= 0;
        if (!needsQuote) {
            return field;
        }
        return '"' + field.replace("\"", "\"\"") + '"';
    }
}
