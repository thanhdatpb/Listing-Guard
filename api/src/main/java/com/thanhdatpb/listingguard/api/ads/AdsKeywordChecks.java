package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.phrase.*;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.trademark.Completeness;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** The existing local keyword/trademark lookup. No Ads client and no outbound network. */
@Component
@AdsEnabled
public class AdsKeywordChecks {
    private final PhraseScreeningService service;
    private final PhraseScreeningProperties properties;
    public AdsKeywordChecks(PhraseScreeningService service,PhraseScreeningProperties properties) {
        this.service=service; this.properties=properties;
    }
    public List<Finding> check(Actor actor, List<Row> rows, Level brandLevel) {
        var findings=new ArrayList<Finding>();
        var selected=rows.stream().filter(row->row.entity()==Entity.KEYWORD && row.keyword()!=null && !row.keyword().isBlank()).toList();
        for(int start=0;start<selected.size();start+=properties.maxPhrases()) {
            var chunk=selected.subList(start,Math.min(selected.size(),start+properties.maxPhrases()));
            PhraseScreeningResponse response;
            try {
                response=service.screenConsole(actor.clientId(),actor.accountId(),new PhraseScreeningRequest(
                    chunk.stream().map(row->new PhraseScreeningRequest.PhraseInput(row.keyword(),null)).toList(),"AMAZON",null));
            } catch(PhraseScreeningException unavailable) {
                // A disabled service, quota refusal or exhausted lookup budget cannot produce a clean export.
                chunk.forEach(row->AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked"));
                continue;
            }
            if(response.phrases().size()!=chunk.size()) {
                chunk.forEach(row->AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked"));
                continue;
            }
            for(int n=0;n<chunk.size();n++) {
                Row row=chunk.get(n);
                var phrase=response.phrases().get(n);
                if(response.completeness()!=Completeness.COMPLETE || phrase.completeness()!=Completeness.COMPLETE || phrase.fuzzySkipped()) {
                    AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked");
                }
                for(var match:phrase.findings()) {
                    if(match.mark()!=null) { findings.add(new Finding(row.id(),brandLevel,"keyword-mark","ads.keyword-mark",match.mark())); }
                    else { AdsValidator.add(findings,row.id(),Level.WATCH,"keyword-review"); }
                }
            }
        }
        return List.copyOf(findings);
    }
}
