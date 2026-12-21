package io.github.kaltist.rageval;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class RetrievalEvaluatorTest {

    private final RetrievalEvaluator evaluator = new RetrievalEvaluator();

    private static RetrievalSample sample(String id, Set<String> relevant, ScoredDocument... docs) {
        return new RetrievalSample(id, "query " + id, relevant, List.of(docs));
    }

    @Test
    void computesRecallPrecisionRrAndApForSingleRelevantDoc() {
        // relevant: a,b ; retrieved: a(0.9), x(0.8), b(0.7) -> both relevant in top3
        QueryEvaluation q = evaluator.evaluate(
                sample("q1", Set.of("a", "b"), new ScoredDocument("a", 0.7), new ScoredDocument("x", 0.9), new ScoredDocument("b", 0.8)),
                3, 0.45);
        assertThat(q.hit()).isTrue();
        assertThat(q.recall()).isCloseTo(1.0, offset(1e-9));
        assertThat(q.precision()).isCloseTo(2.0 / 3.0, offset(1e-9));
        assertThat(q.reciprocalRank()).isCloseTo(1.0 / 2.0, offset(1e-9)); // sorted by score: x, b, a
        assertThat(q.averagePrecision()).isCloseTo((1.0 / 2.0 + 2.0 / 3.0) / 2, offset(1e-9));
        assertThat(q.topScore()).isEqualTo(0.9);
        assertThat(q.lowConfidence()).isFalse();
    }

    @Test
    void resultsAreSortedByScoreBeforeRanking() {
        QueryEvaluation q = evaluator.evaluate(
                sample("q", Set.of("a"), new ScoredDocument("a", 0.1), new ScoredDocument("x", 0.95)), 2, 0.45);
        assertThat(q.reciprocalRank()).isCloseTo(0.5, offset(1e-9));
        assertThat(q.hit()).isTrue();
    }

    @Test
    void missYieldsZerosAndLowConfidenceWhenScoreBelowThreshold() {
        QueryEvaluation q = evaluator.evaluate(
                sample("q", Set.of("a"), new ScoredDocument("x", 0.2), new ScoredDocument("y", 0.1)), 3, 0.45);
        assertThat(q.hit()).isFalse();
        assertThat(q.recall()).isZero();
        assertThat(q.precision()).isZero();
        assertThat(q.reciprocalRank()).isZero();
        assertThat(q.averagePrecision()).isZero();
        assertThat(q.lowConfidence()).isTrue();
    }

    @Test
    void emptyRetrievalIsLowConfidence() {
        QueryEvaluation q = evaluator.evaluate(sample("q", Set.of("a")), 3, 0.45);
        assertThat(q.lowConfidence()).isTrue();
        assertThat(q.topScore()).isZero();
        assertThat(q.precision()).isZero();
    }

    @Test
    void topKTruncatesResultsBeforeComputingMetrics() {
        QueryEvaluation q = evaluator.evaluate(
                sample("q", Set.of("a"), new ScoredDocument("x", 0.9), new ScoredDocument("a", 0.8)),
                1, 0.45);
        assertThat(q.hit()).isFalse();
        assertThat(q.retrievedCount()).isEqualTo(1);
    }

    @Test
    void queryWithoutRelevantIdsStillEvaluatesWithoutCrashing() {
        QueryEvaluation q = evaluator.evaluate(sample("q", Set.of(), new ScoredDocument("a", 0.8)), 3, 0.45);
        assertThat(q.hit()).isFalse();
        assertThat(q.recall()).isZero();
        assertThat(q.averagePrecision()).isZero();
    }

    @Test
    void aggregateAveragesAndPercentiles() {
        List<QueryEvaluation> results = List.of(
                new QueryEvaluation("q1", "a", 3, 3, 1, true, 1, 1.0 / 3, 1, 1, 0.9, false),
                new QueryEvaluation("q2", "b", 3, 3, 1, false, 0, 0, 0, 0, 0.1, true),
                new QueryEvaluation("q3", "c", 3, 3, 1, true, 1, 1.0 / 3, 0.5, 0.5, 0.5, false),
                new QueryEvaluation("q4", "d", 3, 3, 1, false, 0, 0, 0, 0, 0.3, true));
        AggregateMetrics m = evaluator.aggregate(results);
        assertThat(m.queries()).isEqualTo(4);
        assertThat(m.hitRate()).isEqualTo(0.5);
        assertThat(m.recall()).isEqualTo(0.5);
        assertThat(m.precision()).isCloseTo(1.0 / 6, offset(1e-9));
        assertThat(m.mrr()).isCloseTo(0.375, offset(1e-9));
        assertThat(m.map()).isCloseTo(0.375, offset(1e-9));
        assertThat(m.avgTopScore()).isCloseTo(0.45, offset(1e-9));
        assertThat(m.minTopScore()).isEqualTo(0.1);
        assertThat(m.maxTopScore()).isEqualTo(0.9);
        assertThat(m.p50TopScore()).isEqualTo(0.3);
        assertThat(m.p90TopScore()).isEqualTo(0.9);
        assertThat(m.p95TopScore()).isEqualTo(0.9);
        assertThat(m.lowConfidenceRate()).isEqualTo(0.5);
    }

    @Test
    void aggregateOfEmptyDatasetIsAllZeros() {
        AggregateMetrics m = evaluator.aggregate(List.of());
        assertThat(m.queries()).isZero();
        assertThat(m.hitRate()).isZero();
        assertThat(m.p95TopScore()).isZero();
    }

    @Test
    void percentileUsesNearestRank() {
        List<Double> values = List.of(0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0);
        assertThat(RetrievalEvaluator.percentile(values, 0.5)).isEqualTo(0.5);
        assertThat(RetrievalEvaluator.percentile(values, 0.9)).isEqualTo(0.9);
        assertThat(RetrievalEvaluator.percentile(values, 0.95)).isEqualTo(1.0);
        assertThat(RetrievalEvaluator.percentile(List.of(0.42), 0.95)).isEqualTo(0.42);
    }

    @Test
    void reportContainsAggregateAndPerQueryRows() {
        EvaluationReport report = evaluator.evaluate(
                List.of(sample("q1", Set.of("a"), new ScoredDocument("a", 0.9))), "test", 3, 0.45);
        assertThat(report.label()).isEqualTo("test");
        assertThat(report.aggregate().hitRate()).isEqualTo(1.0);
        assertThat(report.queries()).hasSize(1);
        assertThat(report.queries().get(0).queryId()).isEqualTo("q1");
    }
}
