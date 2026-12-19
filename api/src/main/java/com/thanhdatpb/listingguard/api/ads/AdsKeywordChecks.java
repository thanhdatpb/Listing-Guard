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
        var grouped=new LinkedHashMap<String,List<Asked>>();
        var texts=new HashMap<String,String>();
        for (Asked asked:asked(rows)) {
            // Use the service's own preparation: it drops invalid input and deduplicates normalized phrases.
            var prepared=PhraseScreening.prepare(List.of(new PhraseScreening.Input(asked.text(),null)),normalizer);
            if (prepared.phrases().isEmpty()) {
                AdsValidator.add(findings,asked.row(),Level.FIX,asked.code()+"-unchecked");
                continue;
            }
            String text=prepared.phrases().getFirst().text();
            String key=normalizer.normalizeMark(text);
            grouped.computeIfAbsent(key,ignored->new ArrayList<>()).add(asked);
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
                chunk.forEach(key->grouped.get(key).forEach(asked->AdsValidator.add(findings,asked.row(),Level.FIX,asked.code()+"-unchecked")));
                continue;
            }
            var answers=new HashMap<String,PhraseScreeningResponse.PhraseRowView>();
            boolean valid=response.phrases().size()==chunk.size();
            for (var phrase:response.phrases()) {
                String key=normalizer.normalizeMark(phrase.text());
                valid &= chunk.contains(key) && answers.putIfAbsent(key,phrase)==null;
            }
            if (!valid) {
                chunk.forEach(key->grouped.get(key).forEach(asked->AdsValidator.add(findings,asked.row(),Level.FIX,asked.code()+"-unchecked")));
                continue;
            }
            for (String key:chunk) {
                var phrase=answers.get(key);
                for (Asked asked:grouped.get(key)) {
                    if (response.completeness()!=Completeness.COMPLETE || phrase.completeness()!=Completeness.COMPLETE || phrase.fuzzySkipped()) {
                        AdsValidator.add(findings,asked.row(),Level.FIX,asked.code()+"-unchecked");
                    }
                    for (var match:phrase.findings()) {
                        String code=asked.code()+(match.mark()!=null?"-mark":"-review");
                        if (match.mark()!=null) { findings.add(new Finding(asked.row(),brandLevel,code,"ads."+code,match.mark())); }
                        else { AdsValidator.add(findings,asked.row(),Level.WATCH,code); }
                    }
                }
            }
        }
        return List.copyOf(findings);
    }

    /** One text to screen: a keyword, or the brand name or headline of a Sponsored Brands creative. */
    private record Asked(UUID row,String code,String text) {}
    private static List<Asked> asked(List<Row> rows) {
        var asked=new ArrayList<Asked>();
        for (Row row:rows) {
            if (row.entity()==Entity.KEYWORD) { asked.add(new Asked(row.id(),"keyword",row.keyword())); }
            for (String field:List.of("brandName","headline")) {
                if (!row.field(field).isEmpty()) { asked.add(new Asked(row.id(),"text",row.field(field))); }
            }
        }
        return asked;
    }
}
