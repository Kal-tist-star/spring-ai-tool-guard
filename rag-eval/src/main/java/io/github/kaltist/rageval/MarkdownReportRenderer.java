package io.github.kaltist.rageval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Renders an {@link EvaluationReport} (or a baseline / optimized comparison) as Markdown.
 */
public final class MarkdownReportRenderer {

    public String render(EvaluationReport report) {
        StringBuilder md = new StringBuilder();
        AggregateMetrics m = report.aggregate();
        md.append("## ").append(report.label()).append("\n\n");
        md.append("- 查询数: ").append(m.queries()).append("\n");
        md.append("- topK: ").append(report.topK() == 0 ? "全部" : report.topK()).append("\n");
        md.append("- 低置信度阈值: ").append(num(report.threshold())).append("\n\n");
        md.append("### 汇总指标\n\n");
        md.append("| 指标 | 值 |\n|---|---|\n");
        md.append(row("Hit@k", pct(m.hitRate())));
        md.append(row("Recall@k", pct(m.recall())));
        md.append(row("Precision@k", pct(m.precision())));
        md.append(row("MRR", num(m.mrr())));
        md.append(row("MAP@k", num(m.map())));
        md.append(row("Top1 分数均值", num(m.avgTopScore())));
        md.append(row("Top1 分数 P50", num(m.p50TopScore())));
        md.append(row("Top1 分数 P90", num(m.p90TopScore())));
        md.append(row("Top1 分数 P95", num(m.p95TopScore())));
        md.append(row("低置信度查询占比", pct(m.lowConfidenceRate())));
        md.append("\n");

        List<QueryEvaluation> low = report.queries().stream().filter(QueryEvaluation::lowConfidence).toList();
        md.append("### 低置信度查询（").append(low.size()).append("）\n\n");
        if (low.isEmpty()) {
            md.append("无。\n\n");
        } else {
            md.append("| 查询 | Top1 分数 | 是否命中 |\n|---|---|---|\n");
            for (QueryEvaluation q : low) {
                md.append("| ").append(escape(q.queryId())).append(" | ").append(num(q.topScore()))
                        .append(" | ").append(q.hit() ? "是" : "否").append(" |\n");
            }
            md.append("\n");
        }

        md.append("### 逐条明细\n\n");
        md.append("| 查询 | Top1 | Hit | Recall | Precision | RR | AP | Top1 分数 |\n|---|---|---|---|---|---|---|---|\n");
        for (QueryEvaluation q : report.queries()) {
            md.append("| ").append(escape(q.queryId()))
                    .append(" | ").append(escape(truncate(q.query(), 30)))
                    .append(" | ").append(q.hit() ? "1" : "0")
                    .append(" | ").append(num(q.recall()))
                    .append(" | ").append(num(q.precision()))
                    .append(" | ").append(num(q.reciprocalRank()))
                    .append(" | ").append(num(q.averagePrecision()))
                    .append(" | ").append(num(q.topScore()))
                    .append(" |\n");
        }
        md.append("\n");
        return md.toString();
    }

    public String compare(EvaluationReport baseline, EvaluationReport optimized) {
        StringBuilder md = new StringBuilder();
        AggregateMetrics b = baseline.aggregate();
        AggregateMetrics o = optimized.aggregate();
        md.append("## A/B 对比\n\n");
        md.append("| 指标 | 基线（").append(escape(baseline.label())).append("） | 优化（")
                .append(escape(optimized.label())).append("） | 变化 |\n|---|---|---|---|\n");
        md.append(compareRow("Hit@k", b.hitRate(), o.hitRate(), true));
        md.append(compareRow("Recall@k", b.recall(), o.recall(), true));
        md.append(compareRow("Precision@k", b.precision(), o.precision(), true));
        md.append(compareRow("MRR", b.mrr(), o.mrr(), true));
        md.append(compareRow("MAP@k", b.map(), o.map(), true));
        md.append(compareRow("Top1 分数均值", b.avgTopScore(), o.avgTopScore(), false));
        md.append(compareRow("低置信度查询占比", b.lowConfidenceRate(), o.lowConfidenceRate(), true));
        md.append("\n");
        return md.toString();
    }

    private static String compareRow(String name, double base, double opt, boolean percent) {
        double delta = opt - base;
        String sign = delta >= 0 ? "+" : "";
        String baseText = percent ? pct(base) : num(base);
        String optText = percent ? pct(opt) : num(opt);
        String deltaText = percent
                ? String.format(Locale.ROOT, "%+.1f pp", delta * 100)
                : sign + num(delta);
        return "| " + name + " | " + baseText + " | " + optText + " | " + deltaText + " |\n";
    }

    private static String row(String name, String value) {
        return "| " + name + " | " + value + " |\n";
    }

    private static String pct(double value) {
        return String.format(Locale.ROOT, "%.1f%%", value * 100);
    }

    private static String num(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("|", "\\|").replace("\n", " ");
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /**
     * Convenience for tests and callers that want the two reports rendered together.
     */
    public String renderReportWithOptionalComparison(EvaluationReport baseline, EvaluationReport optimized) {
        List<String> parts = new ArrayList<>();
        parts.add(render(baseline));
        if (optimized != null) {
            parts.add(render(optimized));
            parts.add(compare(baseline, optimized));
        }
        return String.join("\n", parts);
    }
}
