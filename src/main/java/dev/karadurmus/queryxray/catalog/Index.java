package dev.karadurmus.queryxray.catalog;

import java.util.List;

/** An existing index. {@code keys} are column names, or the expression text for expression indexes. */
public record Index(String name, String method, List<String> keys, boolean partial) {
}
