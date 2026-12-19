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
    private org.springframework.transaction.PlatformTransactionManager transactions() {
        var manager=mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        return manager;
    }
    private com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets rulesets() {
        var registry=mock(com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets.class);
        var rules=mock(com.thanhdatpb.listingguard.trademark.config.TrademarkRuleset.class);
        when(rules.normalization()).thenReturn(new com.thanhdatpb.listingguard.trademark.normalize.NormalizationSettings(Map.of(),Map.of(),Map.of(),0,Set.of()));
        when(registry.ruleset()).thenReturn(rules);
        return registry;
    }
    final Actor actor=new Actor(UUID.randomUUID(),UUID.randomUUID(),"synthetic@example.test",true);
    @Test void matchedMarkIsShownAtConfiguredLevelAndAnIncompleteLookupBlocks() {
        var service=mock(PhraseScreeningService.class);
        var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,2,2,100),transactions(),rulesets());
        var response=mock(PhraseScreeningResponse.class);var phrase=mock(PhraseScreeningResponse.PhraseRowView.class);var mark=mock(PhraseScreeningResponse.PhraseFindingView.class);
        when(mark.mark()).thenReturn("SYNTHMARK");when(phrase.text()).thenReturn("synthetic phrase");when(phrase.findings()).thenReturn(List.of(mark));when(phrase.completeness()).thenReturn(Completeness.COMPLETE);
        when(response.completeness()).thenReturn(Completeness.COMPLETE);when(response.phrases()).thenReturn(List.of(phrase));
        when(service.screenConsole(eq(actor.clientId()),eq(actor.accountId()),any())).thenReturn(response);
        var row=keyword("Campaign","Group","synthetic phrase","Exact");
        assertThat(adapter.check(actor,List.of(row),Level.WATCH)).containsExactly(new Finding(row.id(),Level.WATCH,"keyword-mark","ads.keyword-mark","SYNTHMARK"));
        assertThat(adapter.check(actor,List.of(row),Level.FIX).getFirst().level()).isEqualTo(Level.FIX);
        when(phrase.completeness()).thenReturn(Completeness.INCOMPLETE);
        assertThat(adapter.check(actor,List.of(row),Level.WATCH)).anyMatch(f->f.level()==Level.FIX && f.code().equals("keyword-unchecked"));
    }
    @Test void disabledOrQuotaRefusedScreeningNeverReturnsCleanAndHonorsChunkSize() {
        var service=mock(PhraseScreeningService.class);var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,1,1,100),transactions(),rulesets());
        when(service.screenConsole(any(),any(),any())).thenThrow(mock(PhraseScreeningException.class));
        var rows=List.of(keyword("C","G","first","Exact"),keyword("C","G","second","Exact"));
        assertThat(adapter.check(actor,rows,Level.WATCH)).hasSize(2).allMatch(f->f.level()==Level.FIX);
        verify(service,times(2)).screenConsole(eq(actor.clientId()),eq(actor.accountId()),argThat(r->r.phrases().size()==1));
    }    @Test void repeatedNormalizedKeywordsAcrossGroupsShareScreeningAndFanOutMarks() {
        var service=mock(PhraseScreeningService.class);
        var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,2,2,100),transactions(),rulesets());
        var response=mock(PhraseScreeningResponse.class);var phrase=mock(PhraseScreeningResponse.PhraseRowView.class);var mark=mock(PhraseScreeningResponse.PhraseFindingView.class);
        when(phrase.text()).thenReturn("synthetic phrase");when(phrase.completeness()).thenReturn(Completeness.COMPLETE);
        when(phrase.findings()).thenReturn(List.of(mark));when(mark.mark()).thenReturn("SYNTHMARK");
        when(response.completeness()).thenReturn(Completeness.COMPLETE);when(response.phrases()).thenReturn(List.of(phrase));
        when(service.screenConsole(any(),any(),any())).thenReturn(response);
        var first=keyword("C","G1","synthetic phrase","Exact");var second=keyword("C","G2"," SYNTHETIC PHRASE ","Phrase");
        var findings=adapter.check(actor,List.of(first,second),Level.WATCH);
        assertThat(findings).hasSize(2).allMatch(f->f.level()==Level.WATCH && "SYNTHMARK".equals(f.matchedMark()));
        assertThat(findings).extracting(Finding::rowId).containsExactly(first.id(),second.id());
        verify(service).screenConsole(any(),any(),argThat(r->r.phrases().size()==1));
    }
    @Test void chunksHonorFuzzyBudgetSoLargeValidPlansCanBeFullyScreened() {
        var service=mock(PhraseScreeningService.class);
        var adapter=new AdsKeywordChecks(service,new PhraseScreeningProperties(true,2,1,100),transactions(),rulesets());
        when(service.screenConsole(any(),any(),any())).thenAnswer(call->{
            PhraseScreeningRequest request=call.getArgument(2);
            var phrase=mock(PhraseScreeningResponse.PhraseRowView.class);when(phrase.text()).thenReturn(request.phrases().getFirst().text());
            when(phrase.completeness()).thenReturn(Completeness.COMPLETE);when(phrase.findings()).thenReturn(List.of());
            var response=mock(PhraseScreeningResponse.class);when(response.completeness()).thenReturn(Completeness.COMPLETE);when(response.phrases()).thenReturn(List.of(phrase));return response;
        });
        assertThat(adapter.check(actor,List.of(keyword("C","G","first","Exact"),keyword("C","G","second","Exact")),Level.WATCH)).isEmpty();
        verify(service,times(2)).screenConsole(any(),any(),argThat(r->r.phrases().size()==1));
    }

}
