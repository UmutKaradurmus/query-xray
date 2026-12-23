package dev.karadurmus.queryxray.plan;

import java.util.List;

/** What a node does, with the properties only that kind of node has. */
public sealed interface Operation {

    enum ScanKind {
        SEQ, INDEX, INDEX_ONLY, BITMAP_HEAP, BITMAP_INDEX, CTE, SUBQUERY, OTHER
    }

    enum JoinKind {
        NESTED_LOOP, HASH, MERGE
    }

    record Scan(ScanKind kind, String schema, String relation, String alias, String index, String cteName,
            boolean backward, long heapFetches, long lossyBlocks, long exactBlocks) implements Operation {
    }

    record Join(JoinKind kind, String joinType) implements Operation {
    }

    record Sort(List<String> keys, String method, boolean onDisk, long spaceKb) implements Operation {
    }

    record Hash(int batches, long peakKb) implements Operation {
    }

    record Aggregate(String strategy, List<String> groupKeys, int batches, long diskKb) implements Operation {
    }

    record Gather(int workersPlanned, int workersLaunched) implements Operation {
    }

    record Limit() implements Operation {
    }

    record Other() implements Operation {
    }
}
