package io.github.kaltist.rageval;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Command line entry point:
 * <pre>
 * java -cp rag-eval.jar io.github.kaltist.rageval.RagEvalCli \
 *   --baseline samples/baseline.jsonl \
 *   --optimized samples/optimized.jsonl \
 *   --threshold 0.45 --top-k 3 --out report.md
 * </pre>
 */
public final class RagEvalCli {

    public static void main(String[] args) {
        try {
            String output = run(args);
            System.out.println(output);
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.err.println("usage: RagEvalCli --baseline FILE [--optimized FILE] [--threshold 0.45] "
                    + "[--top-k 3] [--out report.md]");
            System.exit(2);
        } catch (IOException e) {
            System.err.println("io error: " + e.getMessage());
            System.exit(1);
        }
    }

    static String run(String[] args) throws IOException {
        String baselinePath = null;
        String optimizedPath = null;
        String outPath = null;
        double threshold = RetrievalEvaluator.DEFAULT_THRESHOLD;
        int topK = RetrievalEvaluator.DEFAULT_TOP_K;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("missing value for " + arg);
            }
            String value = args[++i];
            switch (arg) {
                case "--baseline" -> baselinePath = value;
                case "--optimized" -> optimizedPath = value;
                case "--out" -> outPath = value;
                case "--threshold" -> threshold = Double.parseDouble(value);
                case "--top-k" -> topK = Integer.parseInt(value);
                default -> throw new IllegalArgumentException("unknown option: " + arg);
            }
        }
        if (baselinePath == null) {
            throw new IllegalArgumentException("--baseline is required");
        }

        DatasetLoader loader = new DatasetLoader();
        RetrievalEvaluator evaluator = new RetrievalEvaluator();
        MarkdownReportRenderer renderer = new MarkdownReportRenderer();

        List<RetrievalSample> baselineSamples = loader.load(Path.of(baselinePath));
        EvaluationReport baseline = evaluator.evaluate(baselineSamples, "基线: " + Path.of(baselinePath).getFileName(),
                topK, threshold);
        EvaluationReport optimized = null;
        if (optimizedPath != null) {
            List<RetrievalSample> optimizedSamples = loader.load(Path.of(optimizedPath));
            optimized = evaluator.evaluate(optimizedSamples,
                    "优化: " + Path.of(optimizedPath).getFileName(), topK, threshold);
        }

        String markdown = renderer.renderReportWithOptionalComparison(baseline, optimized);
        if (outPath != null) {
            Path out = Path.of(outPath);
            Files.writeString(out, markdown, StandardCharsets.UTF_8);
            System.err.println("report written to " + out.toAbsolutePath());
        }
        return markdown;
    }
}
