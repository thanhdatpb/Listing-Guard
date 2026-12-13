package com.thanhdatpb.listingguard.api.app.overview;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What a number of the board opens in the list of the app, one row of the table each. The ids are synthetic. */
class BoardAddressTest {

    private static final String P = "11111111-1111-4111-8111-111111111111";
    private static final String LIST = "/console/workspace?project=" + P + "&view=family";
    private static final String APP = "/app/listings";

    private static String list(String more) {
        return BoardAddress.list(LIST + more, APP);
    }

    @Test
    void aStatusIsATab() {
        assertThat(list("&status=DRAFT")).isEqualTo(APP + "?project=" + P + "&tab=DRAFT");
        assertThat(list("&status=CHANGES_REQUESTED")).isEqualTo(APP + "?project=" + P + "&tab=DRAFT");
        assertThat(list("&status=IN_REVIEW")).isEqualTo(APP + "?project=" + P + "&tab=REVIEW");
        assertThat(list("&status=APPROVED")).isEqualTo(APP + "?project=" + P + "&tab=READY");
        assertThat(list("&status=READY_TO_EXPORT")).isEqualTo(APP + "?project=" + P + "&tab=READY");
        assertThat(list("&status=EXPORTED")).isEqualTo(APP + "?project=" + P + "&tab=LIVE");
        assertThat(list("&status=LIVE")).isEqualTo(APP + "?project=" + P + "&tab=LIVE");
    }

    @Test
    void aCheckIsACauseOnEveryTab() {
        assertThat(list("&check=BLOCKED")).isEqualTo(APP + "?project=" + P + "&tab=ALL&issue=BLOCKED");
        assertThat(list("&check=NEW_RISK")).isEqualTo(APP + "?project=" + P + "&tab=ALL&issue=ERROR");
    }

    @Test
    void anAccountAndAPersonKeepTheirFilter() {
        assertThat(list("&account=22222222-2222-4222-8222-222222222222"))
                .isEqualTo(APP + "?project=" + P + "&account=22222222-2222-4222-8222-222222222222&tab=ALL");
        assertThat(list("&owner=none")).isEqualTo(APP + "?project=" + P + "&owner=none&tab=ALL");
    }

    @Test
    void whatTheListCannotAskStaysWhereItWas() {
        assertThat(list("&status=NOPE")).isEqualTo(LIST + "&status=NOPE");
        assertThat(list("&check=INCOMPLETE")).isEqualTo(LIST + "&check=INCOMPLETE");
    }

    @Test
    void aTierOfTheQueueIsTheAttentionTabNarrowedToItsCause() {
        String queue = "/console/workspace/queue?project=" + P + "&scope=all";
        assertThat(BoardAddress.queue(queue, APP)).isEqualTo(APP + "?project=" + P + "&tab=ATTENTION");
        assertThat(BoardAddress.queue(queue + "&tier=TRADEMARK_HIGH", APP)).isEqualTo(APP + "?project=" + P + "&tab=ATTENTION&issue=TRADEMARK");
        assertThat(BoardAddress.queue(queue + "&tier=ERROR", APP)).isEqualTo(APP + "?project=" + P + "&tab=ATTENTION&issue=ERROR");
        assertThat(BoardAddress.queue(queue + "&tier=WARNING", APP)).isEqualTo(APP + "?project=" + P + "&tab=ATTENTION&issue=WATCH");
        assertThat(BoardAddress.queue(queue + "&tier=REVIEW", APP)).isEqualTo(APP + "?project=" + P + "&tab=ATTENTION");
    }
}
