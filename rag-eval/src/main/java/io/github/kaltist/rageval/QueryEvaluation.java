package io.github.kaltist.rageval;

/**
 * Metrics for a single query. All ratios are in [0, 1].
 */
public record QueryEvaluation(
        String queryId,
        String query,
        int topK,
        int retrievedCount,
        int relevantCount,
        boolean hit,
        double recall,
        double precision,
        double reciprocalRank,
        double averagePrecision,
        double topScore,
        boolean lowConfidence) {

    public boolean fallbackTriggered() {
        return lowConfidence;
    }
}
