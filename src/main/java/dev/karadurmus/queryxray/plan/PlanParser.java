package dev.karadurmus.queryxray.plan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Turns the output of {@code EXPLAIN (FORMAT JSON)} into the plan model. */
public final class PlanParser {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PlanParser() {
    }

    public static Plan parse(String explainJson) {
        JsonNode statement = JSON.readTree(explainJson).path(0);
        if (!statement.has("Plan")) {
            throw new IllegalArgumentException("Not an EXPLAIN (FORMAT JSON) result");
        }
        Map<String, String> settings = new LinkedHashMap<>();
        statement.path("Settings").properties().forEach(e -> settings.put(e.getKey(), e.getValue().asString()));
        return new Plan(node(statement.path("Plan"), new int[1]), statement.path("Planning Time").asDouble(0),
                statement.path("Execution Time").asDouble(0), settings);
    }

    private static PlanNode node(JsonNode json, int[] nextId) {
        int id = nextId[0]++;
        List<PlanNode> children = new ArrayList<>();
        for (JsonNode child : json.path("Plans")) {
            children.add(node(child, nextId));
        }
        return new PlanNode(id, text(json, "Node Type"), relationship(text(json, "Parent Relationship")),
                text(json, "Subplan Name"), json.path("Parallel Aware").asBoolean(false), operation(json),
                new Estimate(number(json, "Startup Cost"), number(json, "Total Cost"), number(json, "Plan Rows"),
                        (int) number(json, "Plan Width")),
                new Actual(number(json, "Actual Startup Time"), number(json, "Actual Total Time"),
                        number(json, "Actual Rows"), number(json, "Actual Loops")),
                new Buffers(count(json, "Shared Hit Blocks"), count(json, "Shared Read Blocks"),
                        count(json, "Temp Read Blocks"), count(json, "Temp Written Blocks")),
                new Conditions(text(json, "Filter"), text(json, "Index Cond"), text(json, "Recheck Cond"),
                        text(json, "Hash Cond"), text(json, "Merge Cond"), text(json, "Join Filter")),
                new RowsRemoved(number(json, "Rows Removed by Filter"), number(json, "Rows Removed by Join Filter"),
                        number(json, "Rows Removed by Index Recheck")),
                strings(json, "Output"), List.copyOf(children));
    }

    private static Operation operation(JsonNode json) {
        String type = json.path("Node Type").asString("");
        return switch (type) {
            case "Seq Scan" -> scan(json, Operation.ScanKind.SEQ);
            case "Index Scan" -> scan(json, Operation.ScanKind.INDEX);
            case "Index Only Scan" -> scan(json, Operation.ScanKind.INDEX_ONLY);
            case "Bitmap Heap Scan" -> scan(json, Operation.ScanKind.BITMAP_HEAP);
            case "Bitmap Index Scan" -> scan(json, Operation.ScanKind.BITMAP_INDEX);
            case "CTE Scan" -> scan(json, Operation.ScanKind.CTE);
            case "Subquery Scan" -> scan(json, Operation.ScanKind.SUBQUERY);
            case "Function Scan", "Values Scan", "WorkTable Scan", "Tid Scan", "Tid Range Scan", "Sample Scan",
                    "Table Function Scan" -> scan(json, Operation.ScanKind.OTHER);
            case "Nested Loop" -> join(json, Operation.JoinKind.NESTED_LOOP);
            case "Hash Join" -> join(json, Operation.JoinKind.HASH);
            case "Merge Join" -> join(json, Operation.JoinKind.MERGE);
            case "Sort", "Incremental Sort" -> new Operation.Sort(strings(json, "Sort Key"), text(json, "Sort Method"),
                    onDisk(json), (long) number(json, "Sort Space Used"));
            case "Hash" -> new Operation.Hash((int) number(json, "Hash Batches"), count(json, "Peak Memory Usage"));
            case "Aggregate" -> new Operation.Aggregate(text(json, "Strategy"), strings(json, "Group Key"),
                    (int) number(json, "HashAgg Batches"), count(json, "Disk Usage"));
            case "Gather", "Gather Merge" -> new Operation.Gather((int) number(json, "Workers Planned"),
                    (int) number(json, "Workers Launched"));
            case "Limit" -> new Operation.Limit();
            default -> new Operation.Other();
        };
    }

    private static Operation.Scan scan(JsonNode json, Operation.ScanKind kind) {
        return new Operation.Scan(kind, text(json, "Schema"), text(json, "Relation Name"), text(json, "Alias"),
                text(json, "Index Name"), text(json, "CTE Name"),
                "Backward".equals(text(json, "Scan Direction")), count(json, "Heap Fetches"),
                count(json, "Lossy Heap Blocks"), count(json, "Exact Heap Blocks"));
    }

    private static Operation.Join join(JsonNode json, Operation.JoinKind kind) {
        return new Operation.Join(kind, text(json, "Join Type"));
    }

    /** A parallel sort reports the leader on the node and each worker separately; any of them may spill. */
    private static boolean onDisk(JsonNode json) {
        if ("Disk".equals(text(json, "Sort Space Type"))) {
            return true;
        }
        for (JsonNode worker : json.path("Workers")) {
            if ("Disk".equals(text(worker, "Sort Space Type"))) {
                return true;
            }
        }
        return false;
    }

    private static Relationship relationship(String name) {
        return switch (name) {
            case null -> Relationship.ROOT;
            case "Outer" -> Relationship.OUTER;
            case "Inner" -> Relationship.INNER;
            case "Member" -> Relationship.MEMBER;
            case "Subquery" -> Relationship.SUBQUERY;
            case "SubPlan" -> Relationship.SUBPLAN;
            case "InitPlan" -> Relationship.INIT_PLAN;
            default -> Relationship.OUTER;
        };
    }

    private static String text(JsonNode json, String field) {
        JsonNode value = json.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    private static double number(JsonNode json, String field) {
        return json.path(field).asDouble(0);
    }

    private static long count(JsonNode json, String field) {
        return json.path(field).asLong(0);
    }

    private static List<String> strings(JsonNode json, String field) {
        List<String> values = new ArrayList<>();
        json.path(field).forEach(v -> values.add(v.asString()));
        return List.copyOf(values);
    }
}
