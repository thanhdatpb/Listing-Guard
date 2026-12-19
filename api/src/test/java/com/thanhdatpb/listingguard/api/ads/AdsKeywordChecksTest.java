package com.thanhdatpb.listingguard.api.ads;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.thanhdatpb.listingguard.api.ads.AdsFixtures.*;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.api.phrase.*;
import com.thanhdatpb.listingguard.trademark.Completeness;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AdsKeywordChecksTest {
    final Actor actor=new Actor(UUID.randomUUID(),UUID.randomUUID(),"synthetic@example.test",true);
    @Test void matchedMarkIsShownAtConfiguredLevelAndAnIncompleteLookupBlocks() {
        var service=mock(PhraseScreeningService.class);
        var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,2,2,100));
        var response=mock(PhraseScreeningResponse.class);var phrase=mock(PhraseScreeningResponse.PhraseRowView.class);var mark=mock(PhraseScreeningResponse.PhraseFindingView.class);
        when(mark.mark()).thenReturn("SYNTHMARK");when(phrase.findings()).thenReturn(List.of(mark));when(phrase.completeness()).thenReturn(Completeness.COMPLETE);
        when(response.completeness()).thenReturn(Completeness.COMPLETE);when(response.phrases()).thenReturn(List.of(phrase));
        when(service.screenConsole(eq(actor.clientId()),eq(actor.accountId()),any())).thenReturn(response);
        var row=keyword("Campaign","Group","synthetic phrase","Exact");
        assertThat(adapter.check(actor,List.of(row),Level.WATCH)).containsExactly(new Finding(row.id(),Level.WATCH,"keyword-mark","ads.keyword-mark","SYNTHMARK"));
        assertThat(adapter.check(actor,List.of(row),Level.FIX).getFirst().level()).isEqualTo(Level.FIX);
        when(phrase.completeness()).thenReturn(Completeness.INCOMPLETE);
        assertThat(adapter.check(actor,List.of(row),Level.WATCH)).anyMatch(f->f.level()==Level.FIX && f.code().equals("keyword-unchecked"));
    }
    @Test void disabledOrQuotaRefusedScreeningNeverReturnsCleanAndHonorsChunkSize() {
        var service=mock(PhraseScreeningService.class);var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,1,1,100));
        when(service.screenConsole(any(),any(),any())).thenThrow(mock(PhraseScreeningException.class));
        var rows=List.of(keyword("C","G","first","Exact"),keyword("C","G","second","Exact"));
        assertThat(adapter.check(actor,rows,Level.WATCH)).hasSize(2).allMatch(f->f.level()==Level.FIX);
        verify(service,times(2)).screenConsole(eq(actor.clientId()),eq(actor.accountId()),argThat(r->r.phrases().size()==1));
    }
}
