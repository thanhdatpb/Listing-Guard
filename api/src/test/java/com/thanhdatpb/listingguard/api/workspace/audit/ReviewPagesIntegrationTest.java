package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.thanhdatpb.listingguard.api.perf.CountingDataSourceConfig;
import com.thanhdatpb.listingguard.api.perf.QueryCounter;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.SellerAccount;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The pages of the review (ADR-072 §6) through HTTP, in both languages, for the people of the matrix: the queue with its empty state, the page of a set with the
 * differences against the approved version, what the seller sees of a set that was sent back, the export dialog and the screen of changes with rows that wait, the
 * notifications, and the statements each page costs. Every action is checked in the database.
 */
@Import(CountingDataSourceConfig.class)
class ReviewPagesIntegrationTest extends ReviewBase {

    private String enc(Set_ s) {
        return "/console/workspace/review/" + s.parent().id();
    }

    private List<String> seenPairs(Set_ s, Round round) {
        List<String> pairs = new ArrayList<>(List.of("round", round.id().toString()));
        seen(s).forEach((id, hash) -> {
            pairs.add("seen");
            pairs.add(id + ":" + hash);
        });
        return pairs;
    }

    @Test
    void theQueueSaysWhenNothingWaitsAndListsWhatDoesInBothLanguagesAndOnlyForWhoReviews() throws Exception {
        Set_ s = cleanSet(2);
        assertThat(page(s.w().reviewer(), "/console/workspace/review?lang=vi")).contains("id=\"review-empty\"").contains("Không có bộ chờ duyệt").contains("Hàng đợi duyệt");
        assertThat(status(s.w().seller(), "/console/workspace/review")).isEqualTo(404);
        assertThat(status(s.w().outsider(), "/console/workspace/review")).isEqualTo(404);
        assertThat(status(s.w().reviewer(), "/console/workspace/review?project=" + s.w().beta().id())).isEqualTo(404);

        sent(s);

        String vi = page(s.w().reviewer(), "/console/workspace/review?lang=vi");
        assertThat(vi).contains("id=\"review-table\"").contains("MUG-P").contains("mới 3 · đã sửa 0").contains(s.w().seller().getEmail()).contains("name=\"item\"")
                .contains("Chờ duyệt").contains("id=\"review-bulk-dialog\"");
        assertThat(page(s.w().reviewer(), "/console/workspace/review?lang=en")).contains("Review queue").contains("new 3 · changed 0").doesNotContain("??");
    }

    @Test
    void thePageOfASetShowsTheDifferencesAgainstTheApprovedVersionAndApprovesWhatWasShown() throws Exception {
        Set_ s = cleanSet(2);
        approved(s);
        edit(s.w(), s.child(2), Map.of("item_name", "Plain mug with a better title"));
        cleanAgain(s.shop());
        Round round = sent(s);

        String html = page(s.w().reviewer(), enc(s) + "?lang=en");

        assertThat(html).contains("id=\"review-grid\"").contains("lg-cell-diff").contains("<del>Plain mug Blue S1</del>").contains("Plain mug with a better title")
                .contains("Compared with the version approved at").contains("data-key=\"item_name\"").doesNotContain("data-key=\"product_description\"")
                .contains("id=\"review-approve-confirm\"").contains("Approve 1 rows").contains("data-shortcut=\"a\"").contains("id=\"review-cell-dialog\"")
                .contains("name=\"seen\" value=\"" + s.child(2).id() + ":" + fresh(s.child(2)).contentHash() + "\"").doesNotContain("??");
        assertThat(page(s.w().reviewer(), enc(s) + "?cols=all&lang=en")).contains("data-key=\"product_description\"");
        assertThat(page(s.w().reviewer(), enc(s) + "?lang=vi")).contains("Chưa duyệt · đã sửa").contains("Yêu cầu sửa").doesNotContain("??");
        // a member of the set goes to the page of the set; a seller has no such page
        assertThat(status(s.w().reviewer(), "/console/workspace/review/" + s.child(1).id())).isEqualTo(302);
        assertThat(status(s.w().seller(), enc(s))).isEqualTo(404);
        assertThat(status(s.w().outsider(), enc(s))).isEqualTo(404);

        MvcResult done = send(s.w().reviewer(), enc(s) + "/approve", seenPairs(s, round).toArray(String[]::new));

        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(statusesOf(s)).containsOnly("APPROVED");
        assertThat(approvedHash(s.child(2))).isEqualTo(fresh(s.child(2)).contentHash());
    }

    @Test
    void aSetNeverApprovedIsComparedWithNothingAndSaysSo() throws Exception {
        Set_ s = cleanSet(1);
        sent(s);
        assertThat(page(s.w().reviewer(), enc(s) + "?lang=en")).contains("Never approved: compared with nothing").doesNotContain("<del>");
    }

    @Test
    void aRowThatChangedAfterThePageWasOpenedAnswers409AndNothingIsApproved() throws Exception {
        Set_ s = cleanSet(2);
        Round round = sent(s);
        List<String> opened = seenPairs(s, round);
        edit(s.w(), s.child(1), Map.of("item_name", "Changed under the reviewer"));

        MvcResult result = send(s.w().reviewer(), enc(s) + "/approve", opened.toArray(String[]::new));

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).contains("id=\"review-stale\"");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_listing WHERE client_id = ? AND approved_hash IS NOT NULL", Long.class, s.w().client())).isZero();
        assertThat(statusesOf(s)).containsOnly("DRAFT");
    }

    @Test
    void theSellerSeesTheCommentsOnTheCellsAnswersThemAndSendsAgain() throws Exception {
        Set_ s = cleanSet(2);
        String family = "/console/workspace/families/" + s.parent().id();
        assertThat(page(s.w().seller(), family + "?lang=en")).contains("id=\"family-review\"").contains("id=\"review-send\"").contains("Send 3 rows to review")
                .contains("id=\"family-send\"").doesNotContain("id=\"family-ready-form\"");
        assertThat(send(s.w().seller(), "/console/workspace/review/send", "listing", s.parent().id().toString(), "from", "family", "id", s.parent().id().toString())
                .getResponse().getRedirectedUrl()).isEqualTo(family);
        assertThat(statusesOf(s)).containsOnly("IN_REVIEW");
        assertThat(send(s.w().reviewer(), enc(s) + "/comments", "from", "review", "listing", s.child(1).id().toString(), "column", "item_name", "body",
                "Say the <size>").getResponse().getStatus()).isEqualTo(302);
        // deleting a saved sentence asks first, and only who may delete one has the question
        reviews.addSentence(actorOf(s.w().reviewer()), s.w().alpha().id(), "Name the size");
        assertThat(page(s.w().lead(), enc(s) + "?lang=en")).contains("id=\"review-sentence-dialog\"").contains("data-confirm-detail=\"Name the size\"")
                .contains("Delete this sentence");
        assertThat(page(s.w().reviewer(), enc(s) + "?lang=en")).contains("Name the size").doesNotContain("review-sentence-dialog");
        Round round = waiting(s);
        assertThat(send(s.w().reviewer(), enc(s) + "/changes", "round", round.id().toString()).getResponse().getStatus()).isEqualTo(302);

        String html = page(s.w().seller(), family + "?lang=vi");

        assertThat(html).contains("id=\"review-sent-back\"").contains("Cần sửa: 1 góp ý chưa giải quyết").contains("id=\"review-next-comment\"")
                .contains("Đi tới ô").contains("Đánh dấu đã sửa").contains("lg-cell-note--open").contains("Say the &lt;size&gt;").doesNotContain("Say the <size>")
                .doesNotContain("??");
        UUID comment = jdbc.queryForObject("SELECT id FROM workspace_review_comment WHERE client_id = ?", UUID.class, s.w().client());
        assertThat(send(s.w().seller(), enc(s) + "/comments/" + comment + "/resolve", "from", "family", "resolved", "true").getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT resolved_by FROM workspace_review_comment WHERE id = ?", UUID.class, comment)).isEqualTo(s.w().seller().getId());
        // who may not act is refused, and what is not theirs to see is not there
        assertThat(send(s.w().otherSeller(), enc(s) + "/comments/" + comment + "/resolve", "from", "family").getResponse().getStatus()).isEqualTo(403);
        assertThat(send(s.w().outsider(), "/console/workspace/review/send", "listing", s.parent().id().toString()).getResponse().getStatus()).isEqualTo(404);

        String notices = page(s.w().seller(), "/console/workspace/notifications?lang=en");
        assertThat(notices).contains("needs changes, asked by " + s.w().reviewer().getEmail()).contains("id=\"notices-read\"").doesNotContain("Say the");
        send(s.w().seller(), "/console/workspace/notifications/read");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workspace_notification WHERE recipient_id = ? AND read_at IS NULL", Long.class, s.w().seller().getId())).isZero();
        send(s.w().seller(), "/console/workspace/notifications/preferences", "digest", "1");
        assertThat(jdbc.queryForMap("SELECT email_enabled, daily_digest FROM workspace_review_pref WHERE account_id = ?", s.w().seller().getId()))
                .containsEntry("email_enabled", false).containsEntry("daily_digest", true);
    }

    @Test
    void anEtsyListingIsSentAndReviewedOnItsOwnPageAndPostedOnlyOnceApproved() throws Exception {
        World w = world();
        Listing mug = etsyListing(w, w.seller(), w.alphaShop(), "ETSY-1", "Ceramic mug", "A plain ceramic mug.", "mug, ceramic");
        cleanAgain(w.alphaShop());
        String path = "/console/workspace/listings/" + mug.id();
        assertThat(page(w.seller(), path + "?lang=en")).contains("id=\"family-review\"").contains("id=\"review-send\"").doesNotContain("id=\"listing-ready\"")
                .doesNotContain("id=\"release-posted\"").doesNotContain("??");
        assertThat(workspaceExports.markPosted(actorOf(w.seller()), mug.id()).result()).isEqualTo(
                com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.PostResult.NOT_APPROVED);
        // the refusal is a sentence on the page (a POST takes its language from the cookie, so here it is the default one)
        assertThat(send(w.seller(), path + "/posted").getFlashMap().get("error")).isEqualTo("This content is not approved.");
        assertThat(fresh(mug).status().name()).isEqualTo("DRAFT");
        assertThat(reviews.send(actorOf(w.seller()), List.of(mug.id()), false, null).get(0).sent()).isTrue();
        Round round = reviewStore.pending(w.client(), mug.id()).orElseThrow();
        assertThat(page(w.reviewer(), "/console/workspace/review/" + mug.id() + "?lang=en")).contains("id=\"review-grid\"").contains("Ceramic mug");
        assertThat(reviews.approve(actorOf(w.reviewer()), mug.id(), round.id(), Map.of(mug.id(), fresh(mug).contentHash()), false, null).done()).isTrue();
        assertThat(page(w.seller(), path + "?lang=en")).contains("id=\"release-posted\"");

        assertThat(workspaceExports.markPosted(actorOf(w.seller()), mug.id()).result()).isEqualTo(
                com.thanhdatpb.listingguard.api.workspace.WorkspaceExports.PostResult.POSTED);

        assertThat(fresh(mug).status().name()).isEqualTo("LIVE");
    }

    @Test
    void theExportDialogTheScreenOfChangesAndTheListsSayWhatWaits() throws Exception {
        Set_ s = cleanSet(2);
        approved(s);
        jdbc.update("UPDATE workspace_listing SET exported_hash = content_hash, exported_at = now() - interval '1 day', status = 'EXPORTED' WHERE client_id = ?", s.w().client());
        edit(s.w(), s.child(1), Map.of("item_name", "Plain mug changed after the export"));
        cleanAgain(s.shop());

        String dialog = page(s.w().seller(), "/console/workspace/families/export?member=" + s.parent().id() + "&lang=en");
        assertThat(dialog).contains("id=\"fexport-held\"").contains("Not approved").contains("data-held-send").contains("/console/workspace/families/" + s.parent().id() + "#family-review");
        assertThat(page(s.w().seller(), "/console/workspace/changes?lang=en")).contains("2 rows approved · 1 not approved").contains("Changes waiting for review");
        assertThat(page(s.w().seller(), "/console/workspace?view=family&lang=vi")).contains("Có thay đổi chờ duyệt").contains("value=\"IN_REVIEW\"").contains("id=\"bulk-review\"")
                .contains("id=\"review-send-dialog\"").contains("data-checked-count=\"listing\"").contains("Gửi duyệt 0 bộ");
        // every account of the reader is reviewed: "ready to export" is not offered
        assertThat(page(s.w().seller(), "/console/workspace?view=rows&lang=en")).contains("id=\"review-send-dialog\"").contains("Send for 0 rows")
                .doesNotContain("id=\"bulk-ready\"");
        assertThat(page(s.w().seller(), "/console/workspace/families/" + s.parent().id() + "?lang=vi")).contains("id=\"family-review-pending\"")
                .contains("Gửi duyệt phần thay đổi (1 dòng)");
        assertThat(page(s.w().owner(), "/console/projects/" + s.w().alpha().id() + "?lang=en")).contains("name=\"review.required\"").contains("Review before export");
        assertThat(page(s.w().reviewer(), "/console/workspace?lang=vi")).contains("href=\"/console/workspace/review\"").contains("href=\"/console/workspace/notifications\"");

        // once no project asks for a review, the list has nothing of it: no menu, no button, no dialog and neither script
        for (var project : List.of(s.w().alpha(), s.w().beta())) {
            projectStore.putSetting(s.w().client(), project.id(), com.thanhdatpb.listingguard.api.workspace.project.ProjectSettings.REVIEW_REQUIRED_DEFINITION,
                    "false", null);
        }
        nextRequest();
        assertThat(page(s.w().seller(), "/console/workspace?view=family&lang=en")).doesNotContain("review-send-dialog").doesNotContain("bulk-review")
                .doesNotContain("/console/js/review.js").doesNotContain("/console/js/dialog.js").doesNotContain("/console/workspace/review");
        assertThat(page(s.w().seller(), "/console/workspace?view=rows&lang=en")).contains("id=\"bulk-ready\"");
    }

    @Test
    void thePagesStayInTheirBudgetOfStatements() throws Exception {
        World w = world();
        SellerAccount shop = amazonShop(w, "Amazon Alpha");
        List<List<Listing>> sets = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            sets.add(family(w, shop, "SET-" + i, i == 0 ? 20 : 2));
        }
        cleanAgain(shop);
        for (List<Listing> set : sets) {
            reviews.send(actorOf(w.seller()), List.of(set.get(0).id()), false, null);
        }
        UUID big = sets.get(0).get(0).id();
        long queue = statements(w, w.reviewer(), "/console/workspace/review");
        long first = statements(w, w.reviewer(), "/console/workspace/review/" + big);
        reviews.comment(actorOf(w.reviewer()), big, sets.get(0).get(1).id(), "item_name", "x", null);
        long commented = statements(w, w.reviewer(), "/console/workspace/review/" + big);
        long family = statements(w, w.seller(), "/console/workspace/families/" + big);
        long small = statements(w, w.reviewer(), "/console/workspace/review/" + sets.get(1).get(0).id());
        System.out.printf("[query budget] review: queue %d, page %d, page with a comment %d, page of a small set %d, family page waiting with a comment %d%n", queue, first,
                commented, small, family);
        assertThat(queue).isLessThanOrEqualTo(15);
        assertThat(first).isLessThanOrEqualTo(18);
        assertThat(commented).isLessThanOrEqualTo(18);
        assertThat(first).as("the statements do not grow with the rows").isLessThanOrEqualTo(small + 1);
        assertThat(family).isLessThanOrEqualTo(18);
    }

    private long statements(World w, com.thanhdatpb.listingguard.api.console.ConsoleAccount who, String path) throws Exception {
        nextRequest();
        open(who, path);
        nextRequest();
        QueryCounter.Counted<MvcResult> counted = QueryCounter.count(() -> open(who, path));
        assertThat(counted.result().getResponse().getStatus()).as(path).isEqualTo(200);
        if (counted.count() > 15) {
            System.out.println("[query budget] " + path + "\n" + counted.describe());
        }
        return counted.count();
    }
}
