package dev.karadurmus.queryxray.findings;

import static dev.karadurmus.queryxray.findings.Rule.finding;

import java.util.Map;
import java.util.function.Consumer;

import dev.karadurmus.queryxray.catalog.Table;
import dev.karadurmus.queryxray.condition.ConditionParser;
import dev.karadurmus.queryxray.condition.Expr;
import dev.karadurmus.queryxray.plan.NodeMetrics;
import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.PlanNode;

/** Problems of how a table is read. */
final class ScanRules implements Rule {

    private static final double MIN_ROWS = 10_000;

    @Override
    public void check(PlanNode node, PlanView view, Consumer<Finding> report) {
        if (!(node.operation() instanceof Operation.Scan scan) || view.metrics(node).neverExecuted()) {
            return;
        }
        NodeMetrics metrics = view.metrics(node);
        double removed = metrics.rowsRemoved();
        double read = removed + metrics.rows();
        double share = view.share(metrics.selfMs());

        boolean byIndex = scan.kind() == Operation.ScanKind.INDEX || scan.kind() == Operation.ScanKind.INDEX_ONLY
                || scan.kind() == Operation.ScanKind.BITMAP_HEAP;
        double filtered = node.removed().byFilter() * metrics.loops();
        if (byIndex && filtered >= 1000 && filtered >= 4 * metrics.rows()) {
            report.accept(finding(Finding.Code.FILTER_AFTER_INDEX, node, share, Map.of("table", scan.relation(),
                    "removed", Math.round(filtered), "kept", Math.round(metrics.rows()),
                    "filter", node.conditions().filter())));
        }
        if (scan.lossyBlocks() > 0) {
            report.accept(finding(Finding.Code.LOSSY_BITMAP, node, share, Map.of("table", scan.relation(),
                    "lossyBlocks", scan.lossyBlocks(), "exactBlocks", scan.exactBlocks())));
        }
        boolean explained = false;
        Table table = view.catalog().table(scan.relation()).orElse(null);
        if (table != null && read >= MIN_ROWS) {
            for (Expr term : ConditionParser.conjuncts(node.conditions().filter())) {
                explained |= checkTerm(term, node, table, removed >= 0.9 * read, share, report);
            }
        }
        // Only where nothing more specific was said: an index on the column alone would not help those.
        if (!explained && scan.kind() == Operation.ScanKind.SEQ && node.conditions().filter() != null
                && read >= MIN_ROWS && removed >= 0.9 * read) {
            report.accept(finding(Finding.Code.SELECTIVE_SEQ_SCAN, node, share, Map.of("table", scan.relation(),
                    "read", Math.round(read), "kept", Math.round(metrics.rows()), "filter", node.conditions().filter())));
        }
    }

    /** Conditions no ordinary index on the column can answer. */
    private boolean checkTerm(Expr term, PlanNode node, Table table, boolean selective, double share,
            Consumer<Finding> report) {
        if (!(term instanceof Expr.Binary comparison)) {
            return false;
        }
        if (comparison.operator().startsWith("~~") && comparison.right() instanceof Expr.Cast cast
                && cast.operand().sql().startsWith("'%")) {
            report.accept(finding(Finding.Code.LEADING_WILDCARD, node, share,
                    Map.of("table", table.name(), "condition", term.sql())));
            return true;
        }
        Expr side = comparison.left();
        String column = switch (side) {
            case Expr.Call call -> call.arguments().stream().map(ScanRules::columnOf).filter(c -> c != null)
                    .findFirst().orElse(null);
            case Expr.Extract extract -> columnOf(extract.source());
            case Expr.Cast cast when cast.operand() instanceof Expr.Column c && changesValue(table, c, cast.type()) ->
                    c.name();
            default -> null;
        };
        if (column == null || table.column(column).isEmpty()) {
            return false;
        }
        boolean indexed = table.hasIndexLeadingWith(column);
        if (indexed || selective) {
            Finding.Code code = side instanceof Expr.Call || side instanceof Expr.Extract
                    ? Finding.Code.FUNCTION_ON_COLUMN
                    : Finding.Code.CAST_ON_COLUMN;
            report.accept(finding(code, node, share, Map.of("table", table.name(), "column", column,
                    "expression", side.sql(), "indexed", indexed)));
            return true;
        }
        return false;
    }

    private static String columnOf(Expr expression) {
        return switch (expression) {
            case Expr.Column column -> column.name();
            case Expr.Cast cast -> columnOf(cast.operand());
            default -> null;
        };
    }

    /** varchar read as text is free and index-friendly; other casts have to be computed row by row. */
    private static boolean changesValue(Table table, Expr.Column column, String type) {
        return table.column(column.name())
                .map(c -> !c.type().equals(type) && !(type.equals("text") && c.type().startsWith("character")))
                .orElse(false);
    }
}
