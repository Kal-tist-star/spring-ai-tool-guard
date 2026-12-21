package io.github.kaltist.rageval;

/**
 * Decides whether a retrieval result is confident enough to hand to the LLM.
 * Matches the RAG design where a top score below the threshold triggers a
 * low-confidence fallback instead of a hallucinated answer.
 */
public final class FallbackPolicy {

    public enum Action {
        ANSWER,
        LOW_CONFIDENCE
    }

    private final double threshold;

    public FallbackPolicy(double threshold) {
        this.threshold = threshold;
    }

    public double threshold() {
        return threshold;
    }

    public Action decide(boolean empty, double topScore) {
        if (empty || topScore < threshold) {
            return Action.LOW_CONFIDENCE;
        }
        return Action.ANSWER;
    }
}
