package io.github.kaltist.rageval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportAndCliTest {

    private final RetrievalEvaluator evaluator = new RetrievalEvaluator();
    private final MarkdownReportRenderer renderer = new MarkdownReportRenderer();

    @Test
    void fallbackPolicyUsesThresholdAndEmptyCheck() {
        FallbackPolicy policy = new FallbackPolicy(0.45);
        assertThat(policy.decide(false, 0.44)).isEqualTo(FallbackPolicy.Action.LOW_CONFIDENCE);
        assertThat(policy.decide(false, 0.45)).isEqualTo(FallbackPolicy.Action.ANSWER);
        assertThat(policy.decide(true, 0.99)).isEqualTo(FallbackPolicy.Action.LOW_CONFIDENCE);
    }

    @Test
    void rendererContainsSummaryLowConfidenceAndDetailSections() {
        RetrievalSample sample = new RetrievalSample("q1", "自动配置 | 原理", Set.of("a"),
                List.of(new ScoredDocument("a", 0.3), new ScoredDocument("x", 0.2), new ScoredDocument("y", 0.1)));
        EvaluationReport report = evaluator.evaluate(List.of(sample), "基线", 3, 0.45);
        String md = renderer.render(report);
        assertThat(md).contains("## 基线").contains("### 汇总指标").contains("Hit@k")
                .contains("### 低置信度查询（1）").contains("### 逐条明细")
                .contains("自动配置 \\| 原理").contains("33.3%");
    }

    @Test
    void comparisonShowsDeltas() {
        EvaluationReport baseline = evaluator.evaluate(
                List.of(new RetrievalSample("q1", "q", Set.of("a"), List.of(new ScoredDocument("x", 0.2)))), "旧", 3, 0.45);
        EvaluationReport optimized = evaluator.evaluate(
                List.of(new RetrievalSample("q1", "q", Set.of("a"), List.of(new ScoredDocument("a", 0.9)))), "新", 3, 0.45);
        String md = renderer.compare(baseline, optimized);
        assertThat(md).contains("## A/B 对比").contains("| Hit@k |").contains("+100.0 pp")
                .contains("低置信度查询占比");
    }

    @Test
    void cliRunsWithSampleDatasetsAndWritesReport(@TempDir Path dir) throws IOException {
        Path out = dir.resolve("report.md");
        String md = RagEvalCli.run(new String[]{
                "--baseline", "samples/baseline.jsonl",
                "--optimized", "samples/optimized.jsonl",
                "--threshold", "0.45",
                "--top-k", "3",
                "--out", out.toString()
        });
        assertThat(md).contains("## A/B 对比").contains("基线").contains("优化");
        assertThat(out).exists();
        assertThat(Files.readString(out)).isEqualTo(md);
    }

    @Test
    void cliRequiresBaseline() {
        assertThatThrownBy(() -> RagEvalCli.run(new String[]{"--threshold", "0.4"}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("--baseline is required");
    }
}
