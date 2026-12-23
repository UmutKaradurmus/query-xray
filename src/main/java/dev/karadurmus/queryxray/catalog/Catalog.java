package dev.karadurmus.queryxray.catalog;

import java.util.Map;
import java.util.Optional;

/** The tables of the demo schema, by name. */
public record Catalog(Map<String, Table> tables) {

    public Optional<Table> table(String name) {
        return Optional.ofNullable(name).map(tables::get);
    }
}
