package io.github.kaltist.rageval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatasetLoaderTest {

    private final DatasetLoader loader = new DatasetLoader();

    @Test
    void loadsJsonlSkippingBlankAndCommentLines(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("samples.jsonl");
        Files.writeString(file, """
                # comment
                {"id":"q1","query":"hello","relevant":["d1","d2"],"retrieved":[{"docId":"d1","score":0.9},{"docId":"d3","score":0.4}]}

                {"id":"q2","query":"world","relevantIds":["d2"],"results":[{"docId":"d2","score":0.7}]}
                """);
        List<RetrievalSample> samples = loader.load(file);
        assertThat(samples).hasSize(2);
        RetrievalSample first = samples.get(0);
        assertThat(first.id()).isEqualTo("q1");
        assertThat(first.relevantIds()).containsExactlyInAnyOrder("d1", "d2");
        assertThat(first.retrieved()).extracting(ScoredDocument::docId).containsExactly("d1", "d3");
        assertThat(samples.get(1).retrieved().get(0).score()).isEqualTo(0.7);
    }

    @Test
    void generatesIdsAndAcceptsAliases(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("alias.jsonl");
        Files.writeString(file, """
                {"query":"no id","relevant_ids":["d1"],"retrieved":[{"id":"d1","similarity":0.5}]}
                """);
        RetrievalSample sample = loader.load(file).get(0);
        assertThat(sample.id()).isEqualTo("q1");
        assertThat(sample.relevantIds()).containsExactly("d1");
        assertThat(sample.retrieved().get(0).docId()).isEqualTo("d1");
        assertThat(sample.retrieved().get(0).score()).isEqualTo(0.5);
    }

    @Test
    void invalidLineReportsLineNumber(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("bad.jsonl");
        Files.writeString(file, """
                {"id":"q1","query":"ok","relevant":["d1"],"retrieved":[]}
                {not json}
                """);
        assertThatThrownBy(() -> loader.load(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("line 2");
    }

    @Test
    void missingFileIsRejected(@TempDir Path dir) {
        assertThatThrownBy(() -> loader.load(dir.resolve("nope.jsonl")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    void sampleDatasetFilesLoadAndShowImprovement() {
        List<RetrievalSample> baseline = loader.load(Path.of("samples/baseline.jsonl"));
        List<RetrievalSample> optimized = loader.load(Path.of("samples/optimized.jsonl"));
        assertThat(baseline).hasSize(8);
        assertThat(optimized).hasSize(8);
        assertThat(baseline).extracting(RetrievalSample::id)
                .containsExactlyElementsOf(optimized.stream().map(RetrievalSample::id).toList());

        RetrievalEvaluator evaluator = new RetrievalEvaluator();
        EvaluationReport b = evaluator.evaluate(baseline, "baseline", 3, 0.45);
        EvaluationReport o = evaluator.evaluate(optimized, "optimized", 3, 0.45);

        assertThat(b.aggregate().hitRate()).isCloseTo(5.0 / 8, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(b.aggregate().lowConfidenceRate()).isCloseTo(5.0 / 8, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(o.aggregate().hitRate()).isEqualTo(1.0);
        assertThat(o.aggregate().mrr()).isEqualTo(1.0);
        assertThat(o.aggregate().lowConfidenceRate()).isZero();
    }
}
