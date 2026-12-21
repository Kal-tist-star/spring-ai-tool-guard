package io.github.kaltist.rageval;

/**
 * Dataset-level summary. Score quantiles use the nearest-rank method.
 */
public record AggregateMetrics(
        int queries,
        double hitRate,
        double recall,
        double precision,
        double mrr,
        double map,
        double avgTopScore,
        double minTopScore,
        double p50TopScore,
        double p90TopScore,
        double p95TopScore,
        double maxTopScore,
        double lowConfidenceRate) {
}
