package com.thanhdatpb.listingguard.api.workspace.bulk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceModels.WorkspaceException;
import com.thanhdatpb.listingguard.api.workspace.bulk.BulkModels.Operation;
import com.thanhdatpb.listingguard.api.workspace.queue.QueueProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** The limits of the preview itself (ADR-073 §5): one at work for a person at a time, and a most of listings. The planner is a stand-in; nothing is read. */
class PreviewJobsTest {

    private static final int MOST = 3;

    private final BulkPlanner planner = Mockito.mock(BulkPlanner.class);
    private final PreviewJobs jobs = new PreviewJobs(planner, new QueueProperties(true, MOST, Duration.ZERO, Duration.ofMinutes(30), 20, Duration.ofHours(24),
            Duration.ofMinutes(1), 20), Clock.systemUTC());
    private final Actor first = new Actor(UUID.randomUUID(), UUID.randomUUID(), "first@example.test", false);
    private final Actor second = new Actor(UUID.randomUUID(), first.clientId(), "second@example.test", false);

    private static BulkModels.Request request(int listings) {
        List<BulkModels.Target> targets = new ArrayList<>();
        for (int i = 0; i < listings; i++) {
            targets.add(new BulkModels.Target(UUID.randomUUID(), Set.of()));
        }
        return new BulkModels.Request(UUID.randomUUID(), null, null, targets,
                new BulkModels.Spec(Operation.REPLACE, "a", "b", true, true, List.of("item_name"), null, null));
    }

    @Test
    void aPersonHasOnePreviewAtWorkAndAnotherPersonTheirOwn() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        Mockito.when(planner.plan(Mockito.any(), Mockito.any(), Mockito.any())).thenAnswer(call -> {
            hold.await(10, TimeUnit.SECONDS);
            return new BulkModels.Plan(call.getArgument(1), List.of(), false);
        });

        PreviewJobs.Job running = jobs.start(first, request(1));

        assertThatThrownBy(() -> jobs.start(first, request(1))).isInstanceOf(PreviewJobs.Busy.class)
                .satisfies(e -> assertThat(((PreviewJobs.Busy) e).token()).isEqualTo(running.token()));
        PreviewJobs.Job other = jobs.start(second, request(1));
        assertThat(jobs.find(second, running.token())).as("a preview is of the person who started it").isEmpty();

        hold.countDown();
        jobs.await(running, Duration.ofSeconds(10));
        jobs.await(other, Duration.ofSeconds(10));
        assertThat(running.state()).isEqualTo(PreviewJobs.State.DONE);
        assertThat(jobs.start(first, request(1))).isNotNull();
    }

    @Test
    void moreListingsThanTheMostAreRefusedBeforeAnythingIsRead() {
        assertThatThrownBy(() -> jobs.start(first, request(MOST + 1))).isInstanceOf(WorkspaceException.class)
                .extracting(e -> ((WorkspaceException) e).code()).isEqualTo("bulk.too_many");
        Mockito.verifyNoInteractions(planner);
    }

    @Test
    void aPreviewThatFailsSaysAWordAndNoTextOfAListing() {
        Mockito.when(planner.plan(Mockito.any(), Mockito.any(), Mockito.any())).thenThrow(new IllegalStateException("a title of a listing"));

        PreviewJobs.Job job = jobs.start(first, request(1));
        jobs.await(job, Duration.ofSeconds(10));

        assertThat(job.state()).isEqualTo(PreviewJobs.State.FAILED);
        assertThat(job.error()).isEqualTo("bulk.failed");
    }

    @Test
    void aMadePreviewIsTakenOnceForAnApplication() {
        Mockito.when(planner.plan(Mockito.any(), Mockito.any(), Mockito.any())).thenAnswer(call -> new BulkModels.Plan(call.getArgument(1), List.of(), false));
        PreviewJobs.Job job = jobs.start(first, request(1));
        jobs.await(job, Duration.ofSeconds(10));

        assertThat(job.claim(UUID.randomUUID())).isTrue();
        assertThat(job.claim(UUID.randomUUID())).isFalse();
        job.release();
        assertThat(job.claim(UUID.randomUUID())).isTrue();
    }
}
