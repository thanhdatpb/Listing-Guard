package com.thanhdatpb.listingguard.api.ads;

import com.thanhdatpb.listingguard.api.phrase.*;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.WorkspaceAccess.Actor;
import com.thanhdatpb.listingguard.trademark.Completeness;
import com.thanhdatpb.listingguard.trademark.PhraseScreening;
import com.thanhdatpb.listingguard.trademark.normalize.TextNormalizer;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static com.thanhdatpb.listingguard.api.ads.AdsModels.*;

/** The existing local keyword/trademark lookup. No Ads client and no outbound network. */
@Component
@AdsEnabled
public class AdsKeywordChecks {
    private final PhraseScreeningService service;
    private final PhraseScreeningProperties properties;
    private final TrademarkRulesets rulesets;
    private final TransactionTemplate screening;

    public AdsKeywordChecks(PhraseScreeningService service, PhraseScreeningProperties properties,
                            PlatformTransactionManager transactions, TrademarkRulesets rulesets) {
        this.service=service;
        this.properties=properties;
        this.rulesets=rulesets;
        this.screening=new TransactionTemplate(transactions);
        this.screening.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public List<Finding> check(Actor actor, List<Row> rows, Level brandLevel) {
        var findings=new ArrayList<Finding>();
        var normalizer=new TextNormalizer(rulesets.ruleset().normalization());
        var grouped=new LinkedHashMap<String,List<Row>>();
        var texts=new HashMap<String,String>();
        for (Row row:rows) {
            if (row.entity()!=Entity.KEYWORD) { continue; }
            // Use the service's own preparation: it drops invalid input and deduplicates normalized phrases.
            var prepared=PhraseScreening.prepare(List.of(new PhraseScreening.Input(row.keyword(),null)),normalizer);
            if (prepared.phrases().isEmpty()) {
                AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked");
                continue;
            }
            String text=prepared.phrases().getFirst().text();
            String key=normalizer.normalizeMark(text);
            grouped.computeIfAbsent(key,ignored->new ArrayList<>()).add(row);
            texts.putIfAbsent(key,text);
        }
        var keys=new ArrayList<>(grouped.keySet());
        int size=properties.maxFuzzyPhrases()>0 ? Math.min(properties.maxPhrases(),properties.maxFuzzyPhrases()) : properties.maxPhrases();
        for (int start=0; start<keys.size(); start+=size) {
            var chunk=keys.subList(start,Math.min(keys.size(),start+size));
            PhraseScreeningResponse response;
            try {
                response=screening.execute(status -> service.screenConsole(actor.clientId(),actor.accountId(),new PhraseScreeningRequest(
                    chunk.stream().map(key->new PhraseScreeningRequest.PhraseInput(texts.get(key),null)).toList(),"AMAZON",null)));
            } catch (PhraseScreeningException | com.thanhdatpb.listingguard.api.plan.PlanNotAllowedException
                    | com.thanhdatpb.listingguard.api.plan.QuotaExceededException unavailable) {
                // Catch outside the isolated transaction: a proxied refusal marks its own transaction rollback-only.
                // Completed checks still consume quota, even when later validation blocks the export.
                chunk.forEach(key->grouped.get(key).forEach(row->AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked")));
                continue;
            }
            var answers=new HashMap<String,PhraseScreeningResponse.PhraseRowView>();
            boolean valid=response.phrases().size()==chunk.size();
            for (var phrase:response.phrases()) {
                String key=normalizer.normalizeMark(phrase.text());
                valid &= chunk.contains(key) && answers.putIfAbsent(key,phrase)==null;
            }
            if (!valid) {
                chunk.forEach(key->grouped.get(key).forEach(row->AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked")));
                continue;
            }
            for (String key:chunk) {
                var phrase=answers.get(key);
                for (Row row:grouped.get(key)) {
                    if (response.completeness()!=Completeness.COMPLETE || phrase.completeness()!=Completeness.COMPLETE || phrase.fuzzySkipped()) {
                        AdsValidator.add(findings,row.id(),Level.FIX,"keyword-unchecked");
                    }
                    for (var match:phrase.findings()) {
                        if (match.mark()!=null) { findings.add(new Finding(row.id(),brandLevel,"keyword-mark","ads.keyword-mark",match.mark())); }
                        else { AdsValidator.add(findings,row.id(),Level.WATCH,"keyword-review"); }
                    }
                }
            }
        }
        return List.copyOf(findings);
    }
}
