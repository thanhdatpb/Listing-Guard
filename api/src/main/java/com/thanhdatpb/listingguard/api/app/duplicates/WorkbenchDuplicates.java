package com.thanhdatpb.listingguard.api.app.duplicates;

import com.thanhdatpb.listingguard.api.app.Coded;
import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess;
import com.thanhdatpb.listingguard.api.workspace.duplicates.DuplicateFinder;
import com.thanhdatpb.listingguard.api.workspace.workbench.WorkbenchEnabled;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * The tab "Trùng nội bộ" of the Workbench (ADR-082 §3.3) as records with their words: the near duplicates of the stored listing that is open, for the person who
 * looks. Reads only. Who may see what is {@link DuplicateFinder}'s: a listing the person may not see is empty, and one elsewhere that looks alike adds only
 * {@link Tab#elsewhere()}. {@link Tab#compared()} is true only when everything was compared: a page must not read "no line" as "no duplicate" otherwise.
 */
@Service
@WorkbenchEnabled
public class WorkbenchDuplicates {

    /** One listing that looks alike. {@code percent} is the higher of the scores that found it. */
    public record Line(UUID listingId, String sku, String title, String account, Coded basis, long percent) {
    }

    /** @param indexed listings the person sees whose vector is made, of {@code total} that have text */
    public record Tab(UUID listingId, Coded state, boolean incomplete, boolean compared, long indexed, long total, List<Line> lines, boolean elsewhere) {
    }

    private final WorkspaceAccess access;
    private final ObjectProvider<DuplicateFinder> finder;
    private final ConsoleMessages messages;

    public WorkbenchDuplicates(WorkspaceAccess access, ObjectProvider<DuplicateFinder> finder, ConsoleMessages messages) {
        this.access = access;
        this.finder = finder;
        this.messages = messages;
    }

    /** Whether the search is on: without it the page has no tab. */
    public boolean available() {
        return finder.getIfAvailable() != null;
    }

    /** Empty when the search is off or the person may not see the listing. */
    public Optional<Tab> of(ConsoleUser user, UUID listingId) {
        DuplicateFinder search = finder.getIfAvailable();
        if (search == null) {
            return Optional.empty();
        }
        return access.actor(user).flatMap(actor -> search.find(actor, listingId)).map(result -> {
            List<Line> lines = result.matches().stream().map(match -> {
                double score = Math.max(match.similarity() == null ? 0 : match.similarity(), match.titleSimilarity() == null ? 0 : match.titleSimilarity());
                String basis = match.basis().name().toLowerCase(Locale.ROOT);
                return new Line(match.listingId(), match.sku(), match.title(), match.accountName(), new Coded(basis, messages.get("wb.dup.basis." + basis)),
                        Math.round(score * 100));
            }).toList();
            String state = result.state().name().toLowerCase(Locale.ROOT);
            return new Tab(listingId, new Coded(state, messages.get("wb.dup.state." + state)), result.state() == DuplicateFinder.State.INCOMPLETE,
                    result.state() == DuplicateFinder.State.COMPARED, result.indexed(), result.total(), lines, result.similarElsewhere());
        });
    }
}
