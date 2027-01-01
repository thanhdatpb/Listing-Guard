package com.thanhdatpb.listingguard.api.workspace.audit;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.console.ConsoleAccount;
import com.thanhdatpb.listingguard.api.console.ConsoleRole;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.Listing;
import com.thanhdatpb.listingguard.api.workspace.design.DesignReviewService;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectModels.ProjectRole;
import com.thanhdatpb.listingguard.api.workspace.project.ProjectService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every role and membership state tries every write that decides something about a saved listing: its text, its review, its risk marks and evidence, the
 * gate, who is responsible and whether it stays (AI-QA03). Who may not do it changes nothing; the OWNER then does it, so the request itself is known to
 * work. No model has a route here: a suggestion is a preview of text a person typed, and saving it is one of these writes. Every client, SKU and address
 * is synthetic.
 */
@TestPropertySource(properties = {"listing-guard.app.nav.enabled=true", "listing-guard.app.web.enabled=true", "listing-guard.console.mode=workspace",
        "listing-guard.workspace.assets.enabled=true", "listing-guard.workspace.image-text.auto-start=false",
        "listing-guard.workspace.takedowns.enabled=true", "listing-guard.workspace.takedowns.auto-start=false",
        // giving listings to a person is part of the work queue
        "listing-guard.workspace.queue.enabled=true"})
class WriteAuthorizationMatrixIntegrationTest extends ReviewBase {

    private static final String PICTURES = ImageTextFixtures.folder();

    @DynamicPropertySource
    static void picturesDirectory(DynamicPropertyRegistry registry) {
        registry.add("listing-guard.workspace.assets.directory", () -> PICTURES);
    }

    /** Longer than the title guideline and shorter than the limit: a warning a person may leave with a reason. */
    private static final String LONG = "Plain mug for coffee, tea and cocoa with a wide handle and a flat base for every kitchen shelf";

    @Autowired
    private ProjectService projectService;
    @Autowired
    private DesignReviewService designReviews;

    private final ObjectMapper json = new ObjectMapper();

    private enum Who {
        OWNER, LEAD, SELLER, REVIEWER, TRADEMARK_REVIEWER, OTHER_SELLER, ADMIN, DESIGNER, OUTSIDER, OTHER_CLIENT_OWNER, OTHER_CLIENT_SELLER
    }

    /** One write and who may make it (ADR-066, ADR-072). SELLER is the person responsible for the listing. */
    private enum Write {
        SAVE(Who.OWNER, Who.LEAD, Who.SELLER),
        RESTORE(Who.OWNER, Who.LEAD, Who.SELLER),
        SEND(Who.OWNER, Who.LEAD, Who.SELLER),
        WITHDRAW(Who.OWNER, Who.LEAD, Who.SELLER),
        APPROVE(Who.OWNER, Who.LEAD, Who.REVIEWER),
        APPROVE_OPENING_THE_GATE(Who.OWNER, Who.LEAD),
        SEND_BACK(Who.OWNER, Who.LEAD, Who.REVIEWER, Who.TRADEMARK_REVIEWER),
        COMMENT(Who.OWNER, Who.LEAD, Who.REVIEWER, Who.TRADEMARK_REVIEWER),
        ACKNOWLEDGE_NEW_RISK(Who.OWNER, Who.LEAD, Who.SELLER),
        DELETE(Who.OWNER, Who.LEAD),
        CHANGE_RESPONSIBLE(Who.OWNER, Who.LEAD),
        ASSIGN(Who.OWNER, Who.LEAD),
        KEEP_CAUSE(Who.OWNER, Who.LEAD, Who.SELLER),
        DECLARE_NO_DESIGN_TEXT(Who.OWNER, Who.LEAD, Who.SELLER),
        CONFIRM_DESIGN(Who.OWNER, Who.LEAD, Who.REVIEWER),
        REVOKE_DESIGN_CONFIRMATION(Who.OWNER, Who.LEAD, Who.REVIEWER),
        RECORD_TAKEDOWN(Who.OWNER, Who.LEAD);

        private final Set<Who> may;

        Write(Who first, Who... rest) {
            this.may = EnumSet.of(first, rest);
        }
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void onlyWhoMayDoesItAndAPausedOrRemovedPersonNoLongerCan(Write write) throws Exception {
        Set_ s = cleanSet(2);
        Map<Who, ConsoleAccount> people = people(s.w());
        Supplier<MockHttpServletRequestBuilder> request = prepare(write, s);

        for (var entry : people.entrySet()) {
            if (!write.may.contains(entry.getKey())) {
                changesNothing(s.w(), write, entry.getKey(), entry.getValue(), request);
            }
        }
        // the same people who could, after their membership is paused or ends
        nextRequest();
        projectService.setMemberEnabled(actorOf(s.w().owner()), s.w().alpha().id(), s.w().seller().getId(), false);
        for (Who gone : List.of(Who.LEAD, Who.REVIEWER, Who.TRADEMARK_REVIEWER)) {
            nextRequest();
            projectService.removeMember(actorOf(s.w().owner()), s.w().alpha().id(), people.get(gone).getId());
        }
        for (Who who : List.of(Who.SELLER, Who.LEAD, Who.REVIEWER, Who.TRADEMARK_REVIEWER)) {
            changesNothing(s.w(), write, who, people.get(who), request);
        }

        // the request is good: the person who always may makes it, and something changes
        String before = snapshot(s.w());
        MockHttpServletResponse done = perform(s.w().owner(), request.get());
        assertThat(done.getStatus()).as("%s by the OWNER: %s", write, done.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        assertThat(snapshot(s.w())).as("%s by the OWNER changes something", write).isNotEqualTo(before);
    }

    /** The people of the listing's client, and of another client. */
    private Map<Who, ConsoleAccount> people(World w) {
        World other = world();
        Map<Who, ConsoleAccount> people = new LinkedHashMap<>();
        people.put(Who.OWNER, w.owner());
        people.put(Who.LEAD, w.lead());
        people.put(Who.SELLER, w.seller());
        people.put(Who.REVIEWER, w.reviewer());
        people.put(Who.TRADEMARK_REVIEWER, person(w, ConsoleRole.TRADEMARK_REVIEWER, ProjectRole.REVIEWER));
        people.put(Who.OTHER_SELLER, w.otherSeller());
        people.put(Who.ADMIN, person(w, ConsoleRole.ADMIN, null));
        people.put(Who.DESIGNER, person(w, ConsoleRole.MEMBER, ProjectRole.DESIGNER));
        people.put(Who.OUTSIDER, w.outsider());
        people.put(Who.OTHER_CLIENT_OWNER, other.owner());
        people.put(Who.OTHER_CLIENT_SELLER, other.seller());
        return people;
    }

    private ConsoleAccount person(World w, ConsoleRole role, ProjectRole member) {
        ConsoleAccount account = console.saveAndFlush(new ConsoleAccount("mx-" + UUID.randomUUID() + "@example.test", w.client(), role));
        if (member != null) {
            projectStore.putMember(w.client(), w.alpha().id(), account.getId(), member, null);
        }
        return account;
    }

    private void changesNothing(World w, Write write, Who who, ConsoleAccount person, Supplier<MockHttpServletRequestBuilder> request)
            throws Exception {
        String before = snapshot(w);
        MockHttpServletResponse response = perform(person, request.get());
        assertThat(response.getStatus()).as("%s by %s: %s", write, who, response.getContentAsString(StandardCharsets.UTF_8)).isLessThan(500);
        assertThat(snapshot(w)).as("%s by %s changes nothing", write, who).isEqualTo(before);
    }

    private MockHttpServletResponse perform(ConsoleAccount who, MockHttpServletRequestBuilder request) throws Exception {
        nextRequest();
        return mvc.perform(request.with(signedIn(userOf(who))).with(csrf().asHeader())).andReturn().getResponse();
    }

    private Supplier<MockHttpServletRequestBuilder> body(String path, Object content) {
        return () -> {
            try {
                return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(content));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    /** The state the write needs, and the request of it. */
    private Supplier<MockHttpServletRequestBuilder> prepare(Write write, Set_ s) throws Exception {
        Listing parent = fresh(s.parent());
        Listing child = fresh(s.child(1));
        String set = "/app-api/listings/" + parent.id();
        String review = "/app-api/review/" + parent.id();
        return switch (write) {
            case SAVE -> body(set + "/save", Map.of("rows",
                    List.of(Map.of("id", child.id().toString(), "version", child.version(), "values", Map.of("item_name", "A matrix title")))));
            case RESTORE -> {
                Listing alone = alone(s.w());
                Map<String, String> typed = new LinkedHashMap<>(alone.data());
                typed.put("title", "Plain mug, second version");
                editor.save(actorOf(s.w().owner()), alone.id(), alone.version(), typed);
                yield body("/app-api/listings/" + alone.id() + "/restore", Map.of("version", alone.version(), "expected", fresh(alone).version()));
            }
            case SEND -> body("/app-api/listings/send", Map.of("ids", List.of(parent.id().toString())));
            case WITHDRAW -> {
                sent(s);
                yield () -> post(review + "/withdraw");
            }
            case APPROVE -> {
                UUID round = sent(s).id();
                yield body(review + "/approve", Map.of("round", round, "seen", seen(s), "open", false, "reason", ""));
            }
            case APPROVE_OPENING_THE_GATE -> {
                UUID round = sent(s).id();
                jdbc.update("UPDATE workspace_listing_audit SET state = 'ERROR', error_count = 1 WHERE listing_id = ?", child.id());
                yield body(review + "/approve", Map.of("round", round, "seen", seen(s), "open", true, "reason", "A matrix reason"));
            }
            case SEND_BACK -> {
                UUID round = sent(s).id();
                yield body(review + "/changes", Map.of("round", round, "note", "A matrix note"));
            }
            case COMMENT -> {
                sent(s);
                yield body(review + "/comments", Map.of("listing", child.id(), "column", "item_name", "body", "A matrix comment"));
            }
            case ACKNOWLEDGE_NEW_RISK -> {
                jdbc.update("UPDATE workspace_listing_audit SET state = 'NEW_RISK', new_count = 1, error_count = 1 WHERE listing_id = ?", child.id());
                yield () -> post(set + "/findings/" + child.id() + "/acknowledge");
            }
            case DELETE -> {
                Listing alone = alone(s.w());
                yield body("/app-api/listings/" + alone.id() + "/delete", Map.of("version", alone.version()));
            }
            case CHANGE_RESPONSIBLE -> {
                Listing alone = alone(s.w());
                yield body("/app-api/listings/" + alone.id() + "/owner",
                        Map.of("owner", s.w().otherSeller().getId().toString(), "version", alone.version()));
            }
            case ASSIGN -> body("/app-api/listings/assign",
                    Map.of("ids", List.of(parent.id().toString()), "owner", s.w().otherSeller().getId().toString()));
            case KEEP_CAUSE -> {
                edit(s.w(), child, Map.of("item_name", LONG));
                audit();
                yield body(set + "/causes/keep", Map.of("cause", "r:listing-rules:title_length", "verdict", "CORRECT", "note", "A matrix reason"));
            }
            case DECLARE_NO_DESIGN_TEXT -> body("/app-api/listings/" + child.id() + "/design/no-text", Map.of("declared", true));
            case CONFIRM_DESIGN -> {
                String identity = stated(s, child);
                yield body("/app-api/listings/" + child.id() + "/design/confirm", Map.of("identity", identity));
            }
            case REVOKE_DESIGN_CONFIRMATION -> {
                designReviews.confirm(actorOf(s.w().owner()), child.id(), stated(s, child));
                yield () -> post("/app-api/listings/" + child.id() + "/design/revoke");
            }
            case RECORD_TAKEDOWN -> body("/app-api/listings/" + alone(s.w()).id() + "/takedowns", Map.of("reason", "COPYRIGHT", "date", "2026-12-01"));
        };
    }

    /** The seller states that the design has no printed text; what a confirmation would then be of. */
    private String stated(Set_ s, Listing child) throws Exception {
        designReviews.declareNoText(actorOf(s.w().seller()), child.id(), true);
        MockHttpServletResponse page = perform(s.w().owner(), get("/app-api/listings/" + child.id() + "/design"));
        String identity = json.readTree(page.getContentAsString(StandardCharsets.UTF_8)).path("data").path("selected").path("identity").asText();
        assertThat(identity).as(page.getContentAsString(StandardCharsets.UTF_8)).isNotBlank();
        return identity;
    }

    /** A listing of the seller that stands alone, in the same project. */
    private Listing alone(World w) {
        return fresh(etsyListing(w, w.seller(), w.alphaShop(), "SOLO-1", "Plain mug", "A plain ceramic mug.", "mug,gift"));
    }

    /** Everything of the client that a decision may touch. */
    private String snapshot(World w) {
        UUID client = w.client();
        List<String> rows = new ArrayList<>(jdbc.queryForList("""
                SELECT concat_ws('|', 'listing', id, version, content_hash, status, owner_account_id, approved_hash, deleted_at, data::text)
                  FROM workspace_listing WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'review', id, outcome, decided_by, rows_approved) FROM workspace_review WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'comment', id, author_id, body, resolved_at) FROM workspace_review_comment WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'override', id, listing_id, opened_by) FROM workspace_status_override WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'audit', listing_id, state, new_count) FROM workspace_listing_audit WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'verdict', id, listing_id, verdict, note) FROM workspace_finding_verdict WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'declared', listing_id, declared_by) FROM workspace_design_declaration WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'design', id, outcome, decided_by) FROM workspace_design_review WHERE client_id = ?
                UNION ALL SELECT concat_ws('|', 'takedown', id, listing_id, recorded_by) FROM workspace_takedown WHERE client_id = ?
                """, String.class, client, client, client, client, client, client, client, client, client));
        rows.sort(null);
        return String.join("\n", rows);
    }
}
