package dev.karadurmus.queryxray.advisor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.catalog.Table;
import dev.karadurmus.queryxray.condition.ConditionParser;
import dev.karadurmus.queryxray.condition.Expr;
import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.PlanNode;
import dev.karadurmus.queryxray.plan.Relationship;

/** Collects from a plan which columns of which table are filtered, joined, sorted and returned. */
final class PlanReader {

    private static final Set<String> RANGES = Set.of("<", "<=", ">", ">=");
    private static final Pattern SORT_KEY = Pattern.compile(
            "(?<alias>[a-z_][a-z0-9_]*)\\.(?<column>[a-z_][a-z0-9_]*)(?<desc> DESC)?(?: NULLS (?:FIRST|LAST))?");

    private final Catalog catalog;
    private final Map<String, TableUse> uses = new LinkedHashMap<>();

    private PlanReader(Catalog catalog) {
        this.catalog = catalog;
    }

    static List<TableUse> read(PlanNode root, Catalog catalog) {
        PlanReader reader = new PlanReader(catalog);
        root.stream().forEach(reader::registerScan);
        root.stream().forEach(reader::conditions);
        root.stream().forEach(reader::ordering);
        return List.copyOf(reader.uses.values());
    }

    private void registerScan(PlanNode node) {
        if (node.operation() instanceof Operation.Scan scan && catalog.table(scan.relation()).isPresent()) {
            TableUse use = uses.computeIfAbsent(scan.alias(), a -> TableUse.of(scan.relation()));
            String prefix = scan.alias() + ".";
            node.output().stream().filter(o -> o.startsWith(prefix))
                    .map(o -> o.substring(prefix.length()))
                    .filter(c -> table(use).column(c).isPresent())
                    .forEach(use.output()::add);
        }
    }

    private void conditions(PlanNode node) {
        String alias = node.operation() instanceof Operation.Scan scan ? scan.alias() : null;
        var c = node.conditions();
        for (String text : new String[] { c.filter(), c.indexCond(), c.recheckCond(), c.hashCond(), c.mergeCond(),
                c.joinFilter() }) {
            ConditionParser.conjuncts(text).forEach(term -> term(term, alias));
        }
    }

    private void term(Expr term, String scanned) {
        switch (term) {
            case Expr.AnyOf any when any.operator().equals("=") -> add(any.left(), scanned,
                    Predicate.Kind.EQUALITY, null);
            case Expr.Binary b -> comparison(b, scanned);
            case Expr.Column column -> add(column, scanned, Predicate.Kind.EQUALITY, new IndexExpression.Bool(true));
            case Expr.Not not when not.operand() instanceof Expr.Column column ->
                    add(column, scanned, Predicate.Kind.EQUALITY, new IndexExpression.Bool(false));
            default -> {
            }
        }
    }

    private void comparison(Expr.Binary comparison, String scanned) {
        Expr left = uncast(comparison.left());
        Expr right = uncast(comparison.right());
        String operator = comparison.operator();
        if (left instanceof Expr.Column l && right instanceof Expr.Column r) {
            if (operator.equals("=") && !aliasOf(l, scanned).equals(aliasOf(r, scanned))) {
                add(l, scanned, Predicate.Kind.JOIN, null);
                add(r, scanned, Predicate.Kind.JOIN, null);
            }
            return;
        }
        boolean flipped = !hasColumn(left) && hasColumn(right);
        Expr indexed = flipped ? right : left;
        Expr value = flipped ? left : right;
        if (hasColumn(value)) {
            return;
        }
        IndexExpression constant = IndexExpression.constant(flipped ? comparison.left() : comparison.right())
                .orElse(null);
        if (operator.equals("=")) {
            add(indexed, scanned, Predicate.Kind.EQUALITY, constant);
        } else if (RANGES.contains(operator)) {
            add(indexed, scanned, Predicate.Kind.RANGE, constant);
        } else if (operator.equals("~~") && value instanceof Expr.Literal literal
                && !literal.text().startsWith("'%") && !literal.text().startsWith("'_")) {
            add(indexed, scanned, Predicate.Kind.PREFIX, null);
        }
    }

    /** Drops casts that do not change the value an index stores (varchar to text). */
    private Expr uncast(Expr expression) {
        if (expression instanceof Expr.Cast cast) {
            if (cast.operand() instanceof Expr.Literal) {
                return cast.operand();
            }
            if (cast.type().equals("text") && cast.operand() instanceof Expr.Column) {
                return cast.operand();
            }
        }
        return expression;
    }

    private void add(Expr indexed, String scanned, Predicate.Kind kind, IndexExpression constant) {
        indexed = uncast(indexed);
        Expr.Column column = firstColumn(indexed);
        if (column == null) {
            return;
        }
        TableUse use = uses.get(aliasOf(column, scanned));
        if (use == null || table(use).column(column.name()).isEmpty()) {
            return;
        }
        if (indexed instanceof Expr.Column) {
            use.predicates().add(new Predicate(kind, column.name(), null, constant));
        } else if (kind == Predicate.Kind.EQUALITY || kind == Predicate.Kind.RANGE) {
            // Every column of the expression has to be a column of this one table.
            IndexExpression.from(indexed, reference -> uses.get(aliasOf(reference, scanned)) == use
                            ? table(use).column(reference.name()).map(c -> c.name())
                            : Optional.empty())
                    .ifPresent(checked -> use.predicates()
                            .add(new Predicate(Predicate.Kind.EXPRESSION, checked.sql(), checked, constant)));
        }
    }

    private static String aliasOf(Expr.Column column, String scanned) {
        return column.alias() != null ? column.alias() : String.valueOf(scanned);
    }

    private static boolean hasColumn(Expr expression) {
        return firstColumn(expression) != null;
    }

    private static Expr.Column firstColumn(Expr expression) {
        return switch (expression) {
            case Expr.Column column -> column;
            case Expr.Cast cast -> firstColumn(cast.operand());
            case Expr.Extract extract -> firstColumn(extract.source());
            case Expr.Call call -> call.arguments().stream().map(PlanReader::firstColumn).filter(c -> c != null)
                    .findFirst().orElse(null);
            case Expr.Binary b -> {
                Expr.Column left = firstColumn(b.left());
                yield left != null ? left : firstColumn(b.right());
            }
            default -> null;
        };
    }

    /** The order the query wants, from a Sort node or, under a Limit, from the index that was walked for it. */
    private void ordering(PlanNode node) {
        if (node.operation() instanceof Operation.Sort sort) {
            sortKeys(sort.keys());
        }
        if (node.operation() instanceof Operation.Limit) {
            node.children().stream().filter(c -> c.relationship() == Relationship.OUTER).findFirst()
                    .ifPresent(this::indexOrder);
        }
    }

    private void sortKeys(List<String> keys) {
        List<SortColumn> order = new ArrayList<>();
        String alias = null;
        for (String key : keys) {
            Matcher matcher = SORT_KEY.matcher(key);
            if (!matcher.matches() || (alias != null && !alias.equals(matcher.group("alias")))) {
                break;
            }
            alias = matcher.group("alias");
            order.add(new SortColumn(matcher.group("column"), matcher.group("desc") != null));
        }
        TableUse use = alias == null ? null : uses.get(alias);
        if (use != null && use.order().isEmpty()
                && order.stream().allMatch(o -> table(use).column(o.column()).isPresent())) {
            use.order().addAll(order);
        }
    }

    private void indexOrder(PlanNode child) {
        if (child.operation() instanceof Operation.Scan scan && scan.index() != null) {
            TableUse use = uses.get(scan.alias());
            if (use == null || !use.order().isEmpty()) {
                return;
            }
            table(use).indexes().stream().filter(i -> i.name().equals(scan.index())).findFirst()
                    .ifPresent(index -> index.keys().stream()
                            .filter(k -> table(use).column(k).isPresent())
                            .filter(k -> use.predicates().stream().noneMatch(p -> p.column().equals(k)))
                            .forEach(k -> use.order().add(new SortColumn(k, scan.backward()))));
        }
    }

    private Table table(TableUse use) {
        return catalog.table(use.table()).orElseThrow();
    }
}
