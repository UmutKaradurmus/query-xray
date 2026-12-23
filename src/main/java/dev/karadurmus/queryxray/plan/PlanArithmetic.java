package dev.karadurmus.queryxray.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Derives per-node figures from EXPLAIN ANALYZE output. The rules that matter:
 * <ul>
 * <li>Times and row counts are averages per loop, so they are multiplied by the loop count.</li>
 * <li>Below a Gather, "loops" also counts the processes that ran the node side by side. Dividing the summed time
 * by that number gives wall-clock time again.</li>
 * <li>Buffer counts are already totals.</li>
 * <li>A CTE or InitPlan hangs below the node that declares it, but runs when some node first asks for its
 * result. Its cost is inside that reader's figures, so it is taken off the reader, not off the declaring node.</li>
 * </ul>
 */
public final class PlanArithmetic {

    private final PlanNode root;
    private final Map<Integer, PlanNode> parents = new HashMap<>();
    private final Map<Integer, Integer> processes = new HashMap<>();
    private final Map<Integer, Double> gatherExecutions = new HashMap<>();
    private final Map<Integer, Boolean> partial = new HashMap<>();
    private final Map<Integer, Boolean> stoppedEarly = new HashMap<>();
    private final Map<Integer, Integer> plannedWorkers = new HashMap<>();

    private PlanArithmetic(PlanNode root) {
        this.root = root;
    }

    /** Metrics of every node, by node id. */
    public static Map<Integer, NodeMetrics> of(PlanNode root) {
        return new PlanArithmetic(root).compute();
    }

    private Map<Integer, NodeMetrics> compute() {
        place(root, 1, 0, 1);
        markPartial(root);
        markStoppedEarly(root, false);

        Map<Integer, Double> selfMs = exclusive(this::wallMs);
        Map<Integer, Double> sharedHit = exclusive(n -> n.buffers().sharedHit());
        Map<Integer, Double> sharedRead = exclusive(n -> n.buffers().sharedRead());
        Map<Integer, Double> tempRead = exclusive(n -> n.buffers().tempRead());
        Map<Integer, Double> tempWritten = exclusive(n -> n.buffers().tempWritten());

        Map<Integer, NodeMetrics> metrics = new HashMap<>();
        root.stream().forEach(node -> {
            int id = node.id();
            Actual actual = node.actual();
            double estimated = node.estimate().rows();
            double produced = actual.rows();
            if (partial.get(id)) {
                // The planner splits a partial node's rows by its "parallel divisor"; undo that, and count the
                // actual rows of all processes of one execution.
                estimated *= parallelDivisor(plannedWorkers.get(id));
                produced = actual.rows() * actual.loops() / gatherExecutions.get(id);
            }
            double est = Math.max(estimated, 1);
            double act = Math.max(produced, 1);
            boolean never = actual.loops() == 0;
            metrics.put(id, new NodeMetrics(wallMs(node), selfMs.get(id), processes.get(id), actual.loops(),
                    actual.rows() * actual.loops(), estimated, produced,
                    never ? 1 : Math.max(est / act, act / est), act > est, stoppedEarly.get(id), never,
                    new Buffers(Math.round(sharedHit.get(id)), Math.round(sharedRead.get(id)),
                            Math.round(tempRead.get(id)), Math.round(tempWritten.get(id))),
                    (node.removed().byFilter() + node.removed().byJoinFilter() + node.removed().byRecheck())
                            * actual.loops()));
        });
        return metrics;
    }

    private void place(PlanNode node, int sharedBy, int workers, double executions) {
        processes.put(node.id(), sharedBy);
        plannedWorkers.put(node.id(), workers);
        gatherExecutions.put(node.id(), executions);
        for (PlanNode child : node.children()) {
            parents.put(child.id(), node);
            if (node.operation() instanceof Operation.Gather gather && child.relationship() == Relationship.OUTER) {
                double runs = Math.max(node.actual().loops(), 1);
                int participants = (int) Math.max(1, Math.round(child.actual().loops() / runs));
                place(child, participants, gather.workersPlanned(), runs);
            } else {
                place(child, sharedBy, workers, executions);
            }
        }
    }

    /** A node is partial if each process produces only a share of its rows: the path from a parallel scan upwards. */
    private boolean markPartial(PlanNode node) {
        boolean fromBelow = false;
        for (PlanNode child : node.children()) {
            boolean childPartial = markPartial(child);
            if (child.relationship() == Relationship.OUTER || child.relationship() == Relationship.MEMBER
                    || child.relationship() == Relationship.SUBQUERY) {
                fromBelow |= childPartial;
            }
        }
        // A partial aggregate is the exception: the planner estimates the groups one process emits, so its rows,
        // and those above it, compare per loop.
        boolean result = plannedWorkers.get(node.id()) > 0
                && !(node.operation() instanceof Operation.Gather || node.operation() instanceof Operation.Aggregate)
                && (node.parallelAware() || fromBelow);
        partial.put(node.id(), result);
        return result;
    }

    /** The planner's estimate of how much of a partial node one process handles (costsize.c, get_parallel_divisor). */
    static double parallelDivisor(int workers) {
        return workers + Math.max(0, 1 - 0.3 * workers);
    }

    private void markStoppedEarly(PlanNode node, boolean mayStop) {
        stoppedEarly.put(node.id(), mayStop);
        for (PlanNode child : node.children()) {
            boolean childMayStop = switch (node.operation()) {
                case Operation.Limit _ -> true;
                // These read their whole input before returning the first row.
                case Operation.Sort _, Operation.Hash _ -> false;
                case Operation.Aggregate a when !"Sorted".equals(a.strategy()) -> false;
                case Operation.Join j when j.kind() == Operation.JoinKind.MERGE -> true;
                case Operation.Join j when child.relationship() == Relationship.INNER
                        && ("Semi".equals(j.joinType()) || "Anti".equals(j.joinType())) -> true;
                default -> mayStop;
            };
            markStoppedEarly(child, childMayStop && child.relationship() != Relationship.INIT_PLAN);
        }
    }

    private double wallMs(PlanNode node) {
        return node.actual().totalMs() * node.actual().loops() / processes.get(node.id());
    }

    /** Splits a cumulative quantity into what each node adds itself. */
    private Map<Integer, Double> exclusive(ToDoubleFunction<PlanNode> inclusive) {
        Map<Integer, Double> own = new HashMap<>();
        root.stream().forEach(node -> own.put(node.id(), inclusive.applyAsDouble(node) - node.children().stream()
                .filter(c -> c.relationship() != Relationship.INIT_PLAN)
                .mapToDouble(inclusive).sum()));

        List<PlanNode> ctes = new ArrayList<>();
        root.stream().forEach(declaring -> {
            for (PlanNode init : declaring.children()) {
                if (init.relationship() != Relationship.INIT_PLAN) {
                    continue;
                }
                if (isCte(init)) {
                    ctes.add(init);
                } else {
                    PlanNode payer = payer(declaring, init);
                    own.merge(payer.id(), -inclusive.applyAsDouble(init), Double::sum);
                }
            }
        });
        // After the other InitPlans, so that a reader's own figure no longer contains them.
        for (PlanNode cte : ctes) {
            chargeReaders(cte, inclusive.applyAsDouble(cte), own);
        }
        own.replaceAll((id, value) -> Math.max(value, 0));
        return own;
    }

    private static boolean isCte(PlanNode init) {
        return init.subplanName() != null && init.subplanName().startsWith("CTE ");
    }

    /**
     * The node whose figures contain an InitPlan: the deepest one that reads its result. Under a Gather the
     * Gather itself evaluates it before starting the workers.
     */
    private PlanNode payer(PlanNode declaring, PlanNode init) {
        if (init.subplanName() == null) {
            return declaring;
        }
        String reference = "(" + init.subplanName() + ")";
        List<PlanNode> readers = declaring.stream()
                .filter(n -> n.id() != init.id() && mentions(n, reference))
                .filter(n -> init.stream().noneMatch(inside -> inside.id() == n.id()))
                .toList();
        if (readers.isEmpty()) {
            return declaring;
        }
        PlanNode reader = readers.stream().max(Comparator.comparingInt(this::depth)).orElseThrow();
        for (PlanNode up = reader; up != null; up = parents.get(up.id())) {
            if (up.operation() instanceof Operation.Gather) {
                return up;
            }
            if (up.id() == declaring.id()) {
                break;
            }
        }
        return reader;
    }

    /**
     * A CTE is produced row by row on demand and stored for later readers. Which reader paid is not reported, so
     * the CTE is taken off the readers with the most time of their own, never more than each one has.
     */
    private void chargeReaders(PlanNode cte, double cost, Map<Integer, Double> own) {
        String name = cte.subplanName().substring("CTE ".length());
        List<PlanNode> readers = parents.get(cte.id()).stream()
                .filter(n -> n.operation() instanceof Operation.Scan s && name.equals(s.cteName()))
                .sorted(Comparator.comparingDouble((PlanNode n) -> own.get(n.id())).reversed())
                .toList();
        double left = cost;
        for (PlanNode reader : readers) {
            double share = Math.min(left, Math.max(own.get(reader.id()), 0));
            own.merge(reader.id(), -share, Double::sum);
            left -= share;
        }
        if (left > 0) {
            own.merge(parents.get(cte.id()).id(), -left, Double::sum);
        }
    }

    private static boolean mentions(PlanNode node, String reference) {
        Conditions c = node.conditions();
        return contains(c.filter(), reference) || contains(c.indexCond(), reference)
                || contains(c.recheckCond(), reference) || contains(c.hashCond(), reference)
                || contains(c.mergeCond(), reference) || contains(c.joinFilter(), reference)
                || node.output().stream().anyMatch(o -> o.contains(reference));
    }

    private static boolean contains(String text, String part) {
        return text != null && text.contains(part);
    }

    private int depth(PlanNode node) {
        int depth = 0;
        for (PlanNode up = parents.get(node.id()); up != null; up = parents.get(up.id())) {
            depth++;
        }
        return depth;
    }
}
