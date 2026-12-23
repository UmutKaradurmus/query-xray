package dev.karadurmus.queryxray.advisor;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** What one query asks of one table (more exactly, of one alias of it). */
record TableUse(String table, Set<Predicate> predicates, List<SortColumn> order, Set<String> output) {

    static TableUse of(String table) {
        return new TableUse(table, new LinkedHashSet<>(), new java.util.ArrayList<>(), new LinkedHashSet<>());
    }
}
