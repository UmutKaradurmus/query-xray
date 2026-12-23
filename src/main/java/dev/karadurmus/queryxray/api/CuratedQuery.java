package dev.karadurmus.queryxray.api;

import java.util.Map;

/** A prepared query that teaches one lesson. Texts are keyed by language. */
record CuratedQuery(String id, Map<String, String> title, Map<String, String> lesson, String sql) {
}
