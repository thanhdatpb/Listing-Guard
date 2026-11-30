package com.thanhdatpb.listingguard.api.workspace.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.thanhdatpb.listingguard.api.client.ClientRepository;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceDataCommandsAccess;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewMail;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Preference;
import com.thanhdatpb.listingguard.api.workspace.review.ReviewModels.Round;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The e-mails of the review (ADR-072 §7) and what the operator's commands do with its tables: what is marked as told is read from the database, the e-mail holds no
 * cell and no word of a comment, the daily summary is off until asked for, and a purge leaves nothing of the client.
 */
@TestPropertySource(properties = {"listing-guard.workspace.review.email.enabled=true", "listing-guard.workspace.review.email.batch-delay=PT0S",
        "listing-guard.workspace.review.email.check-every=P1D", "listing-guard.workspace.review.email.digest-cron=-"})
class ReviewMailAndDataIntegrationTest extends ReviewBase {

    @Autowired
    private ReviewMail mail;
    @Autowired
    private ClientRepository clients;
    @Autowired
    private TransactionTemplate transaction;

    private void sentBackWithAComment(Set_ s) {
        Round round = sent(s);
        reviews.comment(actorOf(s.w().reviewer()), s.parent().id(), s.child(1).id(), "item_name", "SECRET-COMMENT-WORDS", null);
        reviews.requestChanges(actorOf(s.w().reviewer()), s.parent().id(), round.id(), null);
    }

    private long untold(Set_ s) {
        return jdbc.queryForObject("SELECT count(*) FROM workspace_notification WHERE client_id = ? AND emailed_at IS NULL", Long.class, s.w().client());
    }

    @Test
    void theDecisionsOfASetGoInOneEmailWithoutAWordOfACommentAndAreMarkedAsTold() {
        Set_ s = cleanSet(1);
        sentBackWithAComment(s);
        edit(s.w(), s.child(1), Map.of("item_name", "Plain mug fixed"));
        cleanAgain(s.shop());
        approved(s);
        assertThat(untold(s)).isEqualTo(2);

        mail.sendGrouped();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mailer, times(1)).send(eq(s.w().seller().getEmail()), anyString(), body.capture());
        assertThat(body.getValue()).contains("MUG-P").doesNotContain("SECRET-COMMENT-WORDS").doesNotContain("Plain mug fixed");
        assertThat(untold(s)).isZero();
        reset(mailer);
        mail.sendGrouped();
        verify(mailer, never()).send(eq(s.w().seller().getEmail()), anyString(), anyString());
    }

    @Test
    void whoTurnedTheEmailOffGetsNoneAndNothingStaysQueuedForThem() {
        Set_ s = cleanSet(1);
        reviewStore.putPreference(s.w().client(), s.w().seller().getId(), new Preference(false, false));
        sentBackWithAComment(s);

        mail.sendGrouped();

        verify(mailer, never()).send(eq(s.w().seller().getEmail()), anyString(), anyString());
        assertThat(untold(s)).isZero();
    }

    @Test
    void theDailySummaryIsOffUntilAskedForAndComesOnceADay() {
        Set_ s = cleanSet(1);
        sent(s);
        mail.sendDigests();
        verify(mailer, never()).send(eq(s.w().reviewer().getEmail()), anyString(), anyString());

        reviewStore.putPreference(s.w().client(), s.w().reviewer().getId(), new Preference(true, true));
        mail.sendDigests();
        mail.sendDigests();

        verify(mailer, times(1)).send(eq(s.w().reviewer().getEmail()), anyString(), anyString());
        assertThat(jdbc.queryForObject("SELECT digest_sent_on FROM workspace_review_pref WHERE account_id = ?", java.sql.Date.class, s.w().reviewer().getId())).isNotNull();
    }

    @Test
    void theExportHasTheRoundsAndTheCommentsAndThePurgeLeavesNothingOfTheReview(@TempDir Path dir) throws IOException {
        Set_ s = cleanSet(1);
        sentBackWithAComment(s);
        reviews.addSentence(actorOf(s.w().reviewer()), s.w().alpha().id(), "A saved sentence");
        reviewStore.putPreference(s.w().client(), s.w().reviewer().getId(), new Preference(true, true));
        var client = clients.findById(s.w().client()).orElseThrow();

        WorkspaceDataCommandsAccess.export(jdbc, clients, mapper, transaction, client, dir.resolve("out"));

        assertThat(Files.readString(dir.resolve("out").resolve("review.json"))).contains("SECRET-COMMENT-WORDS").contains("A saved sentence")
                .contains("CHANGES_REQUESTED").contains(s.w().reviewer().getEmail());
        assertThat(Files.readString(dir.resolve("out").resolve("manifest.json"))).contains("review.json");

        WorkspaceDataCommandsAccess.purge(jdbc, clients, mapper, transaction, client);

        for (String table : List.of("workspace_review", "workspace_review_comment", "workspace_review_template", "workspace_review_pref", "workspace_notification",
                "workspace_listing")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE client_id = ?", Long.class, s.w().client())).as(table).isZero();
        }
    }
}
