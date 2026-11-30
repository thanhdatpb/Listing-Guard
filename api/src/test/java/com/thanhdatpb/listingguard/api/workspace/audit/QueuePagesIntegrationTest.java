package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueModels.Group;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** The pages of the work queue and the bulk fix (ADR-073) as a person of the Console reads and posts them, in both languages. */
class QueuePagesIntegrationTest extends QueueBase {

    private static final String QUEUE = "/console/workspace/queue";

    private String read(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        MvcResult result = open(who, path);
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).as("no message key is missing on " + path).doesNotContain("??");
        return html;
    }

    private int answer(ConsoleAccount who, String path) throws Exception {
        nextRequest();
        return status(who, path);
    }

    private MvcResult submit(ConsoleAccount who, String path, String... pairs) throws Exception {
        nextRequest();
        return send(who, path, pairs);
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** The address of a group; the request builder of the test encodes it, so the key goes in as it is. */
    private static String query(UUID project, Group group, String scope) {
        return "project=" + project + "&kind=" + group.kind().name() + "&key=" + group.key() + "&scope=" + scope;
    }

    /** A form htmx posts: the answer is the part of the page it swaps in. */
    private String swapped(ConsoleAccount who, String path, String... pairs) throws Exception {
        nextRequest();
        var request = post(path).with(signedIn(userOf(who))).with(csrf()).header("HX-Request", "true");
        for (int i = 0; i < pairs.length; i += 2) {
            request.param(pairs[i], pairs[i + 1]);
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        assertThat(body(result)).doesNotContain("??").doesNotContain("<html");
        return body(result);
    }

    @Test
    void anEmptyQueueSaysSoAndLeadsToTheChangesNotExported() throws Exception {
        var w = world();

        assertThat(read(w.lead(), QUEUE + "?lang=vi")).contains("id=\"queue-empty\"").contains("Không còn việc cần làm ở project này")
                .contains("id=\"queue-empty-changes\"").contains("/console/workspace/changes");
        assertThat(read(w.lead(), QUEUE + "?lang=en")).contains("id=\"queue-empty\"").contains("lang=\"en\"");
        assertThat(answer(w.lead(), QUEUE + "?project=" + UUID.randomUUID())).isEqualTo(404);
    }

    @Test
    void theQueueNamesEachCauseSaysWhyItIsThereAndOffersWhatThePersonMayDo() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);
        String project = "?project=" + w.alpha().id();

        String lead = read(w.lead(), QUEUE + project + "&lang=vi");

        assertThat(lead).contains("data-kind=\"MARK\"").contains(MARK).contains("5 child").contains("2 bộ").contains("Vì sao ở đây").contains("id=\"queue-chips\"")
                .contains("Sửa hàng loạt").contains("Xem tác động").contains("data-queue-badge").contains("id=\"evidence-drawer\"");
        assertThat(read(w.lead(), QUEUE + project + "&lang=en")).contains("Why it is here").contains("Fix in bulk");

        String readOnly = read(w.otherSeller(), QUEUE + project + "&scope=all&lang=en");
        assertThat(readOnly).contains("id=\"queue-readonly\"").contains("data-kind=\"MARK\"").doesNotContain("Fix in bulk");
        assertThat(read(w.otherSeller(), QUEUE + project + "&lang=en")).as("a seller starts with their own work").contains("id=\"queue-empty\"");
        assertThat(read(w.reviewer(), QUEUE + project + "&lang=en")).contains("id=\"queue-reviewer\"").doesNotContain("data-kind=\"MARK\"");
        assertThat(answer(w.outsider(), QUEUE + project)).isEqualTo(404);

        String q = query(w.alpha().id(), group, "all");
        assertThat(read(w.lead(), QUEUE + "/sets?" + q + "&lang=vi")).contains("MUG-P").contains("CUP-P").contains("name=\"owner\"").contains("name=\"root\"");
        assertThat(read(w.otherSeller(), QUEUE + "/sets?" + q + "&lang=en")).contains("MUG-P").doesNotContain("name=\"owner\"");
        assertThat(read(w.lead(), QUEUE + "/impact?" + q + "&lang=vi")).contains("id=\"queue-impact\"").contains("lg-impact__figures");
        assertThat(read(w.lead(), "/console/workspace/evidence?" + q + "&lang=vi")).contains("data-evidence=\"rule\"").contains("data-evidence=\"trademark\"")
                .contains("data-evidence=\"watchlist\"").contains("data-evidence=\"feedback\"").contains("synthetic");
        assertThat(answer(w.outsider(), "/console/workspace/evidence?" + q)).isEqualTo(404);
        nextRequest();
        MvcResult badge = open(w.seller(), QUEUE + "/badge");
        assertThat(badge.getResponse().getStatus()).isEqualTo(200);
        assertThat(Integer.parseInt(body(badge).strip())).isPositive();
    }

    @Test
    void givingTheSetsOfAGroupFromThePageChangesWhoIsResponsible() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);

        MvcResult done = submit(w.lead(), QUEUE + "/assign", "project", w.alpha().id().toString(), "kind", "MARK", "key", group.key(), "scope", "all",
                "root", m.first().get(0).id().toString(), "whole", "false", "owner", w.otherSeller().getId().toString());

        assertThat(done.getResponse().getStatus()).isEqualTo(302);
        assertThat(fresh(m.first().get(1)).ownerAccountId()).isEqualTo(w.otherSeller().getId());
        assertThat(fresh(m.second().get(1)).ownerAccountId()).isEqualTo(w.seller().getId());
        submit(w.seller(), QUEUE + "/assign", "project", w.alpha().id().toString(), "kind", "MARK", "key", group.key(), "scope", "all",
                "root", m.second().get(0).id().toString(), "whole", "false", "owner", w.otherSeller().getId().toString());
        assertThat(fresh(m.second().get(1)).ownerAccountId()).as("a seller gives no work away").isEqualTo(w.seller().getId());
    }

    @Test
    void theThreeStepsOfABulkFixAndTheUndoFromThePageOfTheRun() throws Exception {
        Marked m = marked();
        var w = m.w();
        Group group = markGroup(w.lead(), w);
        String q = query(w.alpha().id(), group, "all");

        assertThat(read(w.lead(), QUEUE + "/bulk?" + q + "&lang=vi")).contains("id=\"bulk-form\"").contains("id=\"bulk-operations\"")
                .containsIgnoringCase("value=\"" + MARK + "\"").contains("id=\"bulk-preview\"");
        assertThat(answer(w.otherSeller(), QUEUE + "/bulk?" + q)).as("the whole project is for a seller to read").isEqualTo(403);

        MvcResult started = submit(w.lead(), QUEUE + "/bulk/preview", "project", w.alpha().id().toString(), "kind", "MARK", "key", group.key(), "scope", "all",
                "account", "", "operation", "REPLACE", "find", MARK, "replacement", "Plain", "wholeWord", "1", "ignoreCase", "1", "where", "cells");
        assertThat(started.getResponse().getStatus()).as(body(started)).isEqualTo(302);
        String address = started.getResponse().getRedirectedUrl();
        UUID token = UUID.fromString(address.substring(address.lastIndexOf('/') + 1));
        nextRequest();
        previews.await(previews.find(actorOf(w.lead()), token).orElseThrow(), Duration.ofSeconds(60));

        String shown = read(w.lead(), address + "?lang=vi");
        assertThat(shown).contains("id=\"bulk-select\"").contains("id=\"bulk-apply\"").contains("id=\"bulk-impact\"").contains("<del class=\"lg-impact__old\">")
                .contains("Áp dụng cho 5 child ở 2 bộ");
        assertThat(shown.indexOf("id=\"bulk-impact\"")).as("the impact is right above the button that applies").isLessThan(shown.indexOf("id=\"bulk-apply-open\""));
        assertThat(read(w.lead(), address + "?lang=en")).contains("Apply to 5 children in 2 sets");
        assertThat(answer(w.seller(), address)).as("a preview is of the person who made it").isEqualTo(404);

        // one row is taken out: every row of the page is posted, the kept ones with "keep"
        Listing left = m.second().get(1);
        List<String> pairs = new ArrayList<>(List.of("page", "0"));
        for (Listing child : m.children()) {
            pairs.add("shown");
            pairs.add(child.id().toString());
            if (!child.id().equals(left.id())) {
                pairs.add("keep");
                pairs.add(child.id().toString());
            }
        }
        assertThat(swapped(w.lead(), address + "/select", pairs.toArray(String[]::new))).contains("id=\"bulk-apply\"").contains("Apply to 4 children in 2 sets");

        MvcResult applied = submit(w.lead(), address + "/apply");

        assertThat(applied.getResponse().getStatus()).isEqualTo(302);
        String run = applied.getResponse().getRedirectedUrl();
        assertThat(run).startsWith(QUEUE + "/runs/");
        assertThat(title(left)).startsWith(MARK);
        assertThat(title(m.first().get(1))).startsWith("Plain");
        assertThat(read(w.lead(), run + "?lang=vi")).contains("id=\"bulk-run-rows\"").contains("id=\"bulk-undo-open\"").contains("id=\"bulk-undo-confirm\"")
                .contains("MUG-P-01");
        assertThat(read(w.lead(), QUEUE + "/runs?lang=en")).contains(run);
        assertThat(answer(w.outsider(), run)).isEqualTo(404);

        assertThat(read(w.lead(), "/console/workspace/listings/" + m.first().get(1).id() + "/history?lang=vi")).contains("data-bulk-run")
                .contains("href=\"" + run + "\"");
        assertThat(read(w.lead(), "/console/workspace/families/" + m.first().get(0).id() + "/history?lang=vi")).contains("Sửa hàng loạt");

        assertThat(submit(w.lead(), run + "/undo").getResponse().getStatus()).isEqualTo(302);

        assertThat(title(m.first().get(1))).startsWith(MARK);
        assertThat(read(w.lead(), run + "?lang=vi")).contains("id=\"bulk-run-undone\"").doesNotContain("id=\"bulk-undo-open\"");
    }

    @Test
    void theListBySetStartsABulkFixOfTheChosenSets() throws Exception {
        Marked m = marked();
        var w = m.w();

        assertThat(read(w.lead(), "/console/workspace?view=family&lang=vi")).contains("id=\"bulk-fix\"").contains("formaction=\"/console/workspace/queue/bulk\"");

        MvcResult chosen = submit(w.lead(), QUEUE + "/bulk", "listing", m.first().get(0).id().toString());

        assertThat(chosen.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(chosen)).contains("id=\"bulk-form\"").doesNotContain("??");
        assertThat(submit(w.lead(), QUEUE + "/bulk").getResponse().getStatus()).isEqualTo(302);
    }

    @Test
    void thePagesOfASetAndOfTheReviewOpenTheEvidenceOfEachFinding() throws Exception {
        Marked m = marked();
        var w = m.w();
        Listing child = m.first().get(1);
        String family = "/console/workspace/families/" + m.first().get(0).id();

        assertThat(read(w.lead(), family + "?lang=vi")).contains("id=\"evidence-drawer\"");
        String panel = read(w.lead(), family + "/findings/" + child.id() + "?lang=vi");
        Matcher link = Pattern.compile("href=\"(/console/workspace/evidence\\?listing=[^\"]+)\"").matcher(panel);
        assertThat(link.find()).as("a finding of a row has a link to its evidence").isTrue();
        String address = link.group(1).replace("&amp;", "&");
        assertThat(read(w.lead(), address + "&lang=en")).contains("data-evidence=\"rule\"").contains(child.sku());
        assertThat(answer(w.outsider(), address)).isEqualTo(404);

        jdbc.update("UPDATE workspace_listing_audit SET error_count = 0, warning_count = 0, new_count = 0, state = 'CLEAN', trademark_reason = 'RAN' "
                + "WHERE account_id = ?", m.shop().id());
        nextRequest();
        sent(new Set_(w, m.shop(), m.first()));
        assertThat(read(w.reviewer(), "/console/workspace/review/" + m.first().get(0).id() + "?lang=vi")).contains("id=\"evidence-drawer\"")
                .contains("/console/workspace/evidence?listing=");
    }

    @Test
    void theWatchlistAndTheRuleProfileShowWhatAChangeWouldDoBeforeItIsSaved() throws Exception {
        Marked m = marked();
        var w = m.w();
        String project = w.alpha().id().toString();

        assertThat(read(w.lead(), "/console/watchlist?project=" + project + "&add=1&lang=vi")).contains("id=\"watch-impact-open\"").contains("id=\"watch-impact\"");
        assertThat(read(w.owner(), "/console/watchlist?add=1&lang=en")).as("the client's list is not counted").doesNotContain("id=\"watch-impact-open\"");
        Map<String, Long> before = snapshot(w.client());
        assertThat(swapped(w.lead(), QUEUE + "/watchlist-impact", "project", project, "mark", "Unheardofmark", "aliases", "")).contains("id=\"change-impact\"");
        assertThat(body(submit(w.lead(), QUEUE + "/watchlist-impact", "project", project, "mark", "Unheardofmark"))).as("without a script it is a page")
                .contains("<html").doesNotContain("??");
        assertThat(snapshot(w.client())).isEqualTo(before);

        String profile = read(w.lead(), "/console/rule-profile?project=" + project + "&lang=vi");
        assertThat(profile).contains("data-rule-impact").contains("data-impact-slot");
        Matcher rule = Pattern.compile("name=\"rule\" value=\"([^\"]+)\"").matcher(profile);
        assertThat(rule.find()).isTrue();
        assertThat(swapped(w.lead(), QUEUE + "/rule-impact", "project", project, "rule", rule.group(1), "level", "OFF")).contains("id=\"change-impact\"");
    }

    @Test
    void theStartPageOfASellerIsTheirChoice() throws Exception {
        var w = world();
        amazonShop(w, "Amazon Alpha");

        MvcResult saved = submit(w.seller(), QUEUE + "/start-page", "start", "HOME");

        assertThat(saved.getResponse().getStatus()).isEqualTo(302);
        assertThat(jdbc.queryForObject("SELECT start_page FROM workspace_queue_pref WHERE account_id = ?", String.class, w.seller().getId())).isEqualTo("HOME");
        nextRequest();
        assertThat(open(w.seller(), "/console/").getResponse().getStatus()).isEqualTo(200);
    }
}
