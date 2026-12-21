package io.github.kaltist.rageval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads JSONL evaluation samples. One query per line:
 * <pre>{@code
 * {"id":"q1","query":"...","relevant":["doc-1"],"retrieved":[{"docId":"doc-1","score":0.92}]}
 * }</pre>
 * Blank lines and lines starting with {@code #} are ignored. {@code relevantIds} /
 * {@code relevant_ids} and {@code id} inside a retrieved item are accepted as aliases.
 */
public final class DatasetLoader {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public List<RetrievalSample> load(Path file) {
        if (file == null) {
            throw new IllegalArgumentException("dataset file is required");
        }
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("dataset file does not exist: " + file);
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("failed to read " + file, e);
        }
        List<RetrievalSample> samples = new ArrayList<>();
        int lineNumber = 0;
        for (String raw : lines) {
            lineNumber++;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            try {
                samples.add(parseLine(line, samples.size()));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("invalid sample at line " + lineNumber + " of " + file
                        + ": " + e.getMessage(), e);
            }
        }
        return samples;
    }

    RetrievalSample parseLine(String line, int index) {
        try {
            JsonNode node = MAPPER.readTree(line);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("expected a JSON object");
            }
            String id = node.hasNonNull("id") ? node.get("id").asText() : "q" + (index + 1);
            String query = node.path("query").asText("");
            Set<String> relevant = new LinkedHashSet<>();
            JsonNode relevantNode = firstPresent(node, "relevant", "relevantIds", "relevant_ids");
            if (relevantNode != null && relevantNode.isArray()) {
                relevantNode.forEach(n -> relevant.add(n.asText()));
            }
            List<ScoredDocument> retrieved = new ArrayList<>();
            JsonNode retrievedNode = firstPresent(node, "retrieved", "results");
            if (retrievedNode != null && retrievedNode.isArray()) {
                for (JsonNode item : retrievedNode) {
                    String docId = item.hasNonNull("docId") ? item.get("docId").asText()
                            : item.path("id").asText("");
                    double score = item.hasNonNull("score") ? item.get("score").asDouble()
                            : item.path("similarity").asDouble(0);
                    retrieved.add(new ScoredDocument(docId, score));
                }
            }
            return new RetrievalSample(id, query, relevant, retrieved);
        } catch (IOException e) {
            throw new IllegalArgumentException("malformed JSON: " + e.getMessage(), e);
        }
    }

    private static JsonNode firstPresent(JsonNode node, String... names) {
        for (String name : names) {
            if (node.hasNonNull(name)) {
                return node.get(name);
            }
        }
        return null;
    }
}
