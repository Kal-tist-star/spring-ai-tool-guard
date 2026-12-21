package io.github.kaltist.rageval;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * One evaluation query: what should have been retrieved and what actually was retrieved.
 */
public record RetrievalSample(String id, String query, Set<String> relevantIds, List<ScoredDocument> retrieved) {

    public RetrievalSample {
        if (id == null || id.isBlank()) {
            id = "q";
        }
        query = query == null ? "" : query;
        relevantIds = relevantIds == null ? Set.of()
                : relevantIds.stream().filter(s -> s != null && !s.isBlank()).collect(Collectors.toUnmodifiableSet());
        retrieved = retrieved == null ? List.of() : List.copyOf(retrieved);
    }
}
