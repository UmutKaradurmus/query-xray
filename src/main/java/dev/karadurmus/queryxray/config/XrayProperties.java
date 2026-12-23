package dev.karadurmus.queryxray.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * @param ownerUsername  role that owns the demo tables and builds candidate indexes
 * @param queryTimeout   statement_timeout while the visitor's query runs
 * @param buildTimeout   statement_timeout for building an index
 * @param timedRuns      measured executions per side; one warm-up run is added and discarded
 * @param probeRows      rows inserted to measure what an index costs on writes
 */
@Validated
@ConfigurationProperties("xray")
public record XrayProperties(
        @DefaultValue("xray_owner") @NotBlank String ownerUsername,
        @DefaultValue("xray_owner") @NotBlank String ownerPassword,
        @DefaultValue("15s") Duration queryTimeout,
        @DefaultValue("20s") Duration buildTimeout,
        @DefaultValue("5") @Min(3) @Max(25) int timedRuns,
        @DefaultValue("5000") @Min(100) @Max(50_000) int probeRows,
        @DefaultValue("10000") @Min(100) @Max(100_000) int maxSqlLength) {
}
