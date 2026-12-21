package io.github.kaltist.rageval;

/**
 * One retrieved chunk and the similarity score returned by the vector store.
 */
public record ScoredDocument(String docId, double score) {

    public ScoredDocument {
        if (docId == null || docId.isBlank()) {
            throw new IllegalArgumentException("docId must not be blank");
        }
        if (Double.isNaN(score)) {
            score = 0;
        }
    }
}
