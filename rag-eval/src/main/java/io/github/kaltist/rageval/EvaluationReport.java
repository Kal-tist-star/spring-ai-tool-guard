package io.github.kaltist.rageval;

import java.util.List;

/**
 * Full evaluation output for one retrieval configuration.
 */
public record EvaluationReport(
        String label,
        int topK,
        double threshold,
        AggregateMetrics aggregate,
        List<QueryEvaluation> queries) {

    public EvaluationReport {
        queries = queries == null ? List.of() : List.copyOf(queries);
    }
}
