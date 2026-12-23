package dev.karadurmus.queryxray.catalog;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public record Table(String schema, String name, long rows, Map<String, Column> columns, List<Index> indexes) {

    public Optional<Column> column(String column) {
        return Optional.ofNullable(columns.get(column));
    }

    public boolean hasIndexLeadingWith(String column) {
        return indexes.stream().anyMatch(i -> !i.partial() && i.keys().getFirst().equals(column));
    }
}
