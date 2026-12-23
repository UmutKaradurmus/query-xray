package dev.karadurmus.queryxray.advisor;

import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.BLOCK_RANGE;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.COVERING;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.EQUALITY;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.EXPRESSION;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.JOIN;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.ORDER;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.PARTIAL;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.PREFIX;
import static dev.karadurmus.queryxray.advisor.IndexCandidate.Reason.RANGE;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.catalog.Column;
import dev.karadurmus.queryxray.catalog.Table;
import dev.karadurmus.queryxray.plan.PlanNode;

/**
 * Derives B-tree (and BRIN) candidates from what a plan filters, joins and sorts.
 * <p>
 * Key order follows the way a B-tree is walked: columns compared with "=" first, because each of them narrows the
 * scan to one contiguous part; then either one range column or the ORDER BY columns. A column after a range column
 * can still be checked in the index, but no longer narrows the range or delivers order.
 */
public final class CandidateGenerator {

    /** Below this an index is rarely worth its upkeep. */
    private static final long MIN_TABLE_ROWS = 10_000;
    private static final int MAX_CANDIDATES = 12;
    private static final int MAX_INCLUDED = 3;
    /** A column with this few values is a candidate for the WHERE of a partial index. */
    private static final int FEW_VALUES = 20;

    private final Catalog catalog;

    public CandidateGenerator(Catalog catalog) {
        this.catalog = catalog;
    }

    public List<IndexCandidate> candidates(PlanNode root) {
        Map<String, IndexCandidate> found = new LinkedHashMap<>();
        for (TableUse use : PlanReader.read(root, catalog)) {
            Table table = catalog.table(use.table()).orElseThrow();
            if (table.rows() >= MIN_TABLE_ROWS) {
                forTable(table, use).stream()
                        .filter(c -> !exists(table, c))
                        .forEach(c -> found.putIfAbsent(c.ddl(), c));
            }
        }
        return found.values().stream().limit(MAX_CANDIDATES).toList();
    }

    private List<IndexCandidate> forTable(Table table, TableUse use) {
        List<IndexCandidate> candidates = new ArrayList<>();
        // Among equality columns the order does not matter for this query; the most selective first is a
        // convention that helps other queries which use only the first column.
        // Constant conditions lead, so the index also serves the query when the table is not on the inner side
        // of a join; among columns of the same kind the most selective goes first.
        Comparator<Predicate> mostDistinct = Comparator.comparingDouble(
                (Predicate p) -> table.column(p.column()).map(Column::distinct).orElse(0.0)).reversed();
        List<Predicate> constant = use.predicates().stream()
                .filter(p -> p.kind() == Predicate.Kind.EQUALITY).sorted(mostDistinct).toList();
        List<Predicate> joined = use.predicates().stream()
                .filter(p -> p.kind() == Predicate.Kind.JOIN).sorted(mostDistinct).toList();
        List<IndexCandidate.Key> constantKeys = keys(constant);
        List<IndexCandidate.Key> equalKeys = constantKeys;
        for (IndexCandidate.Key join : keys(joined)) {
            equalKeys = append(equalKeys, join);
        }

        Predicate range = first(use, Predicate.Kind.RANGE);
        List<IndexCandidate.Key> orderKeys = use.order().stream()
                .filter(o -> constantKeys.stream().noneMatch(k -> k.column().equals(o.column())))
                .map(o -> key(o.column(), o.descending()))
                .toList();

        if (!constantKeys.isEmpty()) {
            candidates.add(btree(table, constantKeys, null, EnumSet.of(EQUALITY)));
        }
        if (!joined.isEmpty()) {
            candidates.add(btree(table, equalKeys, null,
                    constant.isEmpty() ? EnumSet.of(JOIN) : EnumSet.of(EQUALITY, JOIN)));
        }
        Set<IndexCandidate.Reason> equality = constant.isEmpty()
                ? EnumSet.noneOf(IndexCandidate.Reason.class) : EnumSet.of(EQUALITY);
        if (range != null) {
            candidates.add(btree(table, append(constantKeys, key(range.column(), false)), null,
                    with(equality, RANGE)));
            boolean followsRowOrder = table.column(range.column())
                    .map(c -> Math.abs(c.correlation()) > 0.95).orElse(false);
            if (followsRowOrder && !table.hasIndexLeadingWith(range.column())) {
                candidates.add(new IndexCandidate(table.schema(), table.name(), "brin",
                        List.of(key(range.column(), false)), List.of(), null, EnumSet.of(BLOCK_RANGE)));
            }
        }
        if (!orderKeys.isEmpty()) {
            List<IndexCandidate.Key> keys = new ArrayList<>(constantKeys);
            keys.addAll(orderKeys);
            candidates.add(btree(table, keys, null, with(equality, ORDER)));
        }
        partial(table, constant, range, orderKeys, candidates);
        expressionsAndPrefixes(table, use, constantKeys, candidates);
        covering(table, use, candidates);
        return candidates;
    }

    /** A constant condition on a column with few values moves out of the key into the index's WHERE clause. */
    private void partial(Table table, List<Predicate> equal, Predicate range, List<IndexCandidate.Key> orderKeys,
            List<IndexCandidate> candidates) {
        equal.stream()
                .filter(p -> p.constant() != null
                        && table.column(p.column()).map(c -> c.distinct() <= FEW_VALUES).orElse(false))
                .findFirst()
                .ifPresent(fixed -> {
                    List<IndexCandidate.Key> keys = new ArrayList<>(equal.stream()
                            .filter(p -> !p.column().equals(fixed.column()))
                            .map(p -> key(p.column(), false)).toList());
                    if (!orderKeys.isEmpty()) {
                        keys.addAll(orderKeys);
                    } else if (range != null) {
                        keys.add(key(range.column(), false));
                    }
                    if (!keys.isEmpty()) {
                        var where = new IndexCandidate.Condition(fixed.column(), fixed.constant());
                        candidates.add(new IndexCandidate(table.schema(), table.name(), "btree", keys, List.of(), where,
                                EnumSet.of(PARTIAL)));
                    }
                });
    }

    private void expressionsAndPrefixes(Table table, TableUse use, List<IndexCandidate.Key> equalKeys,
            List<IndexCandidate> candidates) {
        for (Predicate p : use.predicates()) {
            if (p.kind() == Predicate.Kind.EXPRESSION) {
                candidates.add(btree(table, append(equalKeys, IndexCandidate.Key.of(p.expression())),
                        null, EnumSet.of(EXPRESSION)));
            } else if (p.kind() == Predicate.Kind.PREFIX) {
                // Outside the C collation, LIKE 'abc%' needs the pattern operator class.
                String operators = table.column(p.column()).map(c -> c.type().startsWith("character")
                        ? "varchar_pattern_ops" : "text_pattern_ops").orElseThrow();
                candidates.add(btree(table,
                        append(equalKeys, new IndexCandidate.Key(p.column(), null, false, operators)), null,
                        EnumSet.of(PREFIX)));
            }
        }
    }

    /** The most complete key once more, carrying the returned columns so the table need not be visited. */
    private void covering(Table table, TableUse use, List<IndexCandidate> candidates) {
        candidates.stream()
                .filter(c -> c.method().equals("btree") && c.where() == null && !c.hasExpression())
                .max(Comparator.comparingInt(c -> c.keys().size()))
                .ifPresent(best -> {
                    List<String> missing = use.output().stream()
                            .filter(o -> best.keys().stream().noneMatch(k -> k.column().equals(o)))
                            .toList();
                    if (!missing.isEmpty() && missing.size() <= MAX_INCLUDED) {
                        candidates.add(new IndexCandidate(best.schema(), best.table(), best.method(), best.keys(),
                                missing, null, with(best.reasons(), COVERING)));
                    }
                });
    }

    /** True if an index with the same leading columns is already there. */
    private boolean exists(Table table, IndexCandidate candidate) {
        if (!candidate.include().isEmpty() || candidate.where() != null || !candidate.method().equals("btree")) {
            return false;
        }
        List<String> wanted = candidate.keys().stream()
                .map(k -> k.isExpression() || k.operatorClass() != null ? null : k.column())
                .toList();
        return wanted.stream().noneMatch(Objects::isNull) && table.indexes().stream()
                .anyMatch(i -> !i.partial() && i.keys().size() >= wanted.size()
                        && i.keys().subList(0, wanted.size()).equals(wanted));
    }

    private static List<IndexCandidate.Key> keys(List<Predicate> predicates) {
        return predicates.stream().map(p -> key(p.column(), false)).distinct().toList();
    }

    private static Predicate first(TableUse use, Predicate.Kind kind) {
        return use.predicates().stream().filter(p -> p.kind() == kind).findFirst().orElse(null);
    }

    private static IndexCandidate.Key key(String column, boolean descending) {
        return new IndexCandidate.Key(column, null, descending, null);
    }

    private static List<IndexCandidate.Key> append(List<IndexCandidate.Key> keys, IndexCandidate.Key last) {
        List<IndexCandidate.Key> all = new ArrayList<>(keys);
        if (all.stream().noneMatch(k -> k.column().equals(last.column()))) {
            all.add(last);
        }
        return all;
    }

    private static Set<IndexCandidate.Reason> with(Set<IndexCandidate.Reason> reasons, IndexCandidate.Reason more) {
        Set<IndexCandidate.Reason> all = EnumSet.of(more);
        all.addAll(reasons);
        return all;
    }

    private static IndexCandidate btree(Table table, List<IndexCandidate.Key> keys, IndexCandidate.Condition where,
            Set<IndexCandidate.Reason> reasons) {
        return new IndexCandidate(table.schema(), table.name(), "btree", List.copyOf(keys), List.of(), where, reasons);
    }
}
