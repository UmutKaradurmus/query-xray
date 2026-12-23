package dev.karadurmus.queryxray.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The hard limit on the body; {@code xray.max-sql-length} may lower it. */
public record AnalysisRequest(@NotBlank @Size(max = 100_000) String sql) {
}
