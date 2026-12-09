package org.mps.server.cucumber;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;

import io.cucumber.datatable.DataTable;

/**
 * Shared row/column table assertion helpers for Cucumber {@link DataTable} checks.
 */
public final class TableAssertions {
    private TableAssertions() {
    }

    public static List<Map<String, String>> rows(DataTable table) {
        return table.asMaps().stream().map(row -> {
            final Map<String, String> cells = new LinkedHashMap<>();
            row.forEach((column, value) -> cells.put(column, Objects.toString(value, "")));
            return Collections.unmodifiableMap(cells);
        }).toList();
    }

    public static <T> void assertMatches(DataTable table, List<T> actual, BiPredicate<T, Map.Entry<String, String>> cellMatches, String label) {
        final List<Map<String, String>> rows = rows(table);
        assertEquals(rows.size(), actual.size(), label + " row count mismatch. Actual: " + actual);
        for (int i = 0; i < rows.size(); i++) {
            final T item = actual.get(i);
            final Map<String, String> row = rows.get(i);
            assertTrue(rowMatches(item, row, cellMatches), label + " row " + i + " mismatch. Expected " + row + " but was " + item);
        }
    }

    public static <T> void assertIncludes(DataTable table, List<T> actual, BiPredicate<T, Map.Entry<String, String>> cellMatches, String label) {
        for (final Map<String, String> row : rows(table)) {
            final boolean found = actual.stream().anyMatch(item -> rowMatches(item, row, cellMatches));
            assertTrue(found, label + " missing expected row " + row + ". Actual: " + actual);
        }
    }

    private static <T> boolean rowMatches(T item, Map<String, String> row, BiPredicate<T, Map.Entry<String, String>> cellMatches) {
        for (final var entry : row.entrySet()) {
            if (!cellMatches.test(item, entry)) {
                return false;
            }
        }
        return true;
    }

    public static boolean cellEquals(String actual, String expected, ScenarioContext context) {
        final String resolved = context.resolvePlaceholders(expected);
        if ("#nonblank".equals(resolved)) {
            return actual != null && !actual.isBlank();
        }
        return Objects.equals(Objects.toString(actual, ""), resolved);
    }
}
