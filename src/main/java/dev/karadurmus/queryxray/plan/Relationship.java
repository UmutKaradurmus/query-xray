package dev.karadurmus.queryxray.plan;

/** How a node hangs below its parent. */
public enum Relationship {
    ROOT, OUTER, INNER, MEMBER, SUBQUERY, SUBPLAN, INIT_PLAN
}
