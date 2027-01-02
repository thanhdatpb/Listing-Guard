package com.thanhdatpb.listingguard.api.llmeval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;

/**
 * The versioned synthetic cases of the staging evaluation (AI-INT04). Only a case's {@code input} may reach a model;
 * {@code expected} is read after the answer.
 */
record EvalDataset(String version, boolean synthetic, String note, List<Case> cases) {

    static final String RESOURCE = "ai-eval/v3/cases.json";
    static final String SCREENING = "screening";
    static final String FULL = "full";
    static final Set<String> SUITES = Set.of(SCREENING, FULL);

    record Case(String id, String task, String category, boolean screening, JsonNode input, JsonNode expected) {
    }

    static EvalDataset load() {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            EvalDataset data = new ObjectMapper().readValue(in, EvalDataset.class);
            Set<String> ids = new HashSet<>();
            if (!data.synthetic() || data.cases().stream().anyMatch(one -> !ids.add(one.id()) || !EvalTasks.TASKS.contains(one.task()))) {
                throw new IllegalStateException(RESOURCE + " must be synthetic, with unique ids and known tasks");
            }
            return data;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + RESOURCE, e);
        }
    }

    List<Case> suite(String name) {
        return cases.stream().filter(one -> FULL.equals(name) || one.screening()).toList();
    }
}
