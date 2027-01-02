package com.thanhdatpb.listingguard.api.app.listings;

import com.thanhdatpb.listingguard.api.policy.PolicyKnowledge.Topic;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * What the Copilot of one row of a listing says ({@code /app-api/listings/{id}/copilot/{rowId}}, AI-CP01, ADR-149). Every sentence is the server's, written from
 * stored evidence; the only text a model writes is a proposed title or tag, shown as a proposal after the checks accepted it. The risk label is the one of the
 * stored check, and nothing here changes it.
 */
public final class CopilotView {

    private CopilotView() {
    }

    public enum Action { WHY_REVIEW, POLICY_QUESTION, TRADEMARK_SUMMARY, NEXT_ACTIONS, REWRITE_PREVIEW }

    /** {@code ANSWERED} has sections; every other state says in {@code note} why there is nothing to read. */
    public enum State { ANSWERED, NOTHING_FOUND, NOT_CHECKED, CHANGED, UNAVAILABLE }

    /** {@code ASSISTED}: a model had a part. {@code SERVER}: none was meant to. {@code FALLBACK}: one was meant to and gave nothing; {@code aiNote} says why. */
    public enum Ai { ASSISTED, SERVER, FALLBACK }

    /** One suggested question. {@code topic} is set for a policy question only. */
    @Schema(name = "CopilotSuggestion")
    public record Suggestion(Action action, @Schema(nullable = true) Topic topic, String label) {
    }

    @Schema(name = "CopilotPanel")
    public record Panel(ListingPageView.Risk risk, @Schema(nullable = true) String checkedAt, List<Suggestion> questions, String disclaimer) {
    }

    /** The body of a question: one of the fixed actions, never free text. */
    @Schema(name = "CopilotQuestion")
    public record Question(Action action, @Schema(nullable = true) Topic topic) {
    }

    /** A piece of evidence an answer rests on; {@code url} is an official address the stored check or the verified policy snapshot holds, else null. */
    @Schema(name = "CopilotReference")
    public record Reference(String id, String label, @Schema(nullable = true) String url) {
    }

    @Schema(name = "CopilotSection")
    public record Section(String title, List<String> lines, List<String> references) {
    }

    @Schema(name = "CopilotTagChange")
    public record TagChange(String from, String to) {
    }

    /** A rewrite the checks accepted, shown and never saved; {@code newWords} are the words it adds, for a person to confirm. */
    @Schema(name = "CopilotRewrite")
    public record Rewrite(@Schema(nullable = true) String title, List<TagChange> tags, List<String> newWords) {
    }

    @Schema(name = "CopilotAnswer")
    public record Answer(Action action, State state, @Schema(nullable = true) String note, ListingPageView.Risk risk, Ai ai, String aiNote,
                         List<Section> sections, List<Reference> evidence, List<String> missingEvidence, List<String> uncertainty,
                         List<String> nextActions, List<Rewrite> rewrites, String disclaimer) {
    }
}
