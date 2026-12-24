package com.thanhdatpb.listingguard.api.workspace.duplicates;

import static com.thanhdatpb.listingguard.api.console.ConsoleTestSupport.signedIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thanhdatpb.listingguard.api.app.duplicates.DuplicatesScreen;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;

/** The switch is off (the default): no bean, and the address is a 404 even for a person who sees the listing. */
class DuplicateDisabledIntegrationTest extends DuplicateTestBase {

    @Autowired
    ObjectProvider<DuplicateFinder> finder;
    @Autowired
    ObjectProvider<DuplicateIndex> index;
    @Autowired
    ObjectProvider<DuplicateWorker> worker;
    @Autowired
    DuplicatesScreen screen;
    @Autowired
    MockMvc mvc;

    @Test
    void nothingExistsAndTheAddressIsA404() throws Exception {
        assertThat(finder.getIfAvailable()).isNull();
        assertThat(index.getIfAvailable()).isNull();
        assertThat(worker.getIfAvailable()).isNull();
        assertThat(screen.available()).isFalse();
        assertThat(screen.comparesContents()).isFalse();
        World w = world();
        UUID x = w.listing(w.alphaShop, "X", "angle=0 ruby mug");

        RequestContextHolder.resetRequestAttributes();
        assertThat(mvc.perform(get("/app-api/listings/" + x + "/duplicates").with(signedIn(w.owner))).andReturn().getResponse().getStatus()).isEqualTo(404);
    }
}
