package dev.karadurmus.queryxray.plan;

import java.util.List;
import java.util.stream.Stream;

/**
 * One node of an executed (or merely planned) query.
 *
 * @param id          position in a pre-order walk, stable for one plan
 * @param type        PostgreSQL's node type, for example {@code Hash Join}
 * @param subplanName {@code CTE x}, {@code InitPlan 1} or {@code SubPlan 2}; otherwise {@code null}
 */
public record PlanNode(int id, String type, Relationship relationship, String subplanName, boolean parallelAware,
        Operation operation, Estimate estimate, Actual actual, Buffers buffers, Conditions conditions,
        RowsRemoved removed, List<String> output, List<PlanNode> children) {

    /** This node and everything below it, parents first. */
    public Stream<PlanNode> stream() {
        return Stream.concat(Stream.of(this), children.stream().flatMap(PlanNode::stream));
    }
}
