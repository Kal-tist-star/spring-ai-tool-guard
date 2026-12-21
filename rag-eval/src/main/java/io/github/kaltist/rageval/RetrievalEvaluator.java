package io.github.kaltist.rageval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Computes per-query and aggregate retrieval metrics.
 *
 * <p>Definitions:
 * <ul>
 *   <li>Hit@k: at least one relevant chunk among the top-k results</li>
 *   <li>Recall@k: relevant chunks retrieved / all relevant chunks</li>
 *   <li>Precision@k: relevant chunks retrieved / top-k retrieved</li>
 *   <li>MRR: 1 / rank of the first relevant chunk</li>
 *   <li>MAP@k: mean of precision@i over every rank i where a relevant chunk appeared,
 *       divided by min(relevant chunks, k)</li>
 * </ul>
 * A query with no judged relevant chunk yields 0 for recall and average precision.
 */
public final class RetrievalEvaluator {

    public static final int DEFAULT_TOP_K = 3;
    public static final double DEFAULT_THRESHOLD = 0.45;

    public QueryEvaluation evaluate(RetrievalSample sample, int topK, double threshold) {
        int k = topK <= 0 ? Integer.MAX_VALUE : topK;
        List<ScoredDocument> top = new ArrayList<>(sample.retrieved());
        top.sort(Comparator.comparingDouble(ScoredDocument::score).reversed());
        if (top.size() > k) {
            top = top.subList(0, k);
        }
        Set<String> relevant = sample.relevantIds();

        int hits = 0;
        int firstRelevantRank = 0;
        double sumPrecisionAtHit = 0;
        for (int i = 0; i < top.size(); i++) {
            if (relevant.contains(top.get(i).docId())) {
                hits++;
                if (firstRelevantRank == 0) {
                    firstRelevantRank = i + 1;
                }
                sumPrecisionAtHit += (double) hits / (i + 1);
            }
        }

        int retrievedCount = top.size();
        double recall = relevant.isEmpty() ? 0 : (double) hits / relevant.size();
        double precision = retrievedCount == 0 ? 0 : (double) hits / retrievedCount;
        double reciprocalRank = firstRelevantRank == 0 ? 0 : 1.0 / firstRelevantRank;
        int apDenominator = Math.min(relevant.size(), k);
        double averagePrecision = apDenominator == 0 ? 0 : sumPrecisionAtHit / apDenominator;
        double topScore = top.isEmpty() ? 0 : top.get(0).score();
        boolean lowConfidence = top.isEmpty() || topScore < threshold;

        return new QueryEvaluation(sample.id(), sample.query(), topK, retrievedCount, relevant.size(),
                hits > 0, recall, precision, reciprocalRank, averagePrecision, topScore, lowConfidence);
    }

    public AggregateMetrics aggregate(List<QueryEvaluation> results) {
        int n = results.size();
        if (n == 0) {
            return new AggregateMetrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        double hitRate = results.stream().filter(QueryEvaluation::hit).count() / (double) n;
        double recall = results.stream().mapToDouble(QueryEvaluation::recall).average().orElse(0);
        double precision = results.stream().mapToDouble(QueryEvaluation::precision).average().orElse(0);
        double mrr = results.stream().mapToDouble(QueryEvaluation::reciprocalRank).average().orElse(0);
        double map = results.stream().mapToDouble(QueryEvaluation::averagePrecision).average().orElse(0);
        double lowConfidenceRate = results.stream().filter(QueryEvaluation::lowConfidence).count() / (double) n;

        List<Double> scores = results.stream().map(QueryEvaluation::topScore).sorted().collect(Collectors.toList());
        double avg = scores.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double min = scores.get(0);
        double max = scores.get(scores.size() - 1);
        double p50 = percentile(scores, 0.50);
        double p90 = percentile(scores, 0.90);
        double p95 = percentile(scores, 0.95);

        return new AggregateMetrics(n, hitRate, recall, precision, mrr, map, avg, min, p50, p90, p95, max,
                lowConfidenceRate);
    }

    public EvaluationReport evaluate(List<RetrievalSample> samples, String label, int topK, double threshold) {
        List<QueryEvaluation> results = samples.stream()
                .map(s -> evaluate(s, topK, threshold))
                .toList();
        return new EvaluationReport(label, topK, threshold, aggregate(results), results);
    }

    /**
     * Nearest-rank percentile: the smallest value whose rank covers {@code p} of the data.
     */
    static double percentile(List<Double> sortedAscending, double p) {
        if (sortedAscending.isEmpty()) {
            return 0;
        }
        int rank = (int) Math.ceil(p * sortedAscending.size());
        int index = Math.min(sortedAscending.size() - 1, Math.max(0, rank - 1));
        return sortedAscending.get(index);
    }
}
