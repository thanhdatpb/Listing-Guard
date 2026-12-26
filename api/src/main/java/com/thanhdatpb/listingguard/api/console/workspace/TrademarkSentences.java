package com.thanhdatpb.listingguard.api.console.workspace;

import com.thanhdatpb.listingguard.api.console.ConsoleMessages;
import com.thanhdatpb.listingguard.api.trademark.TrademarkCheckResult;
import com.thanhdatpb.listingguard.api.trademark.TrademarkRulesets;
import com.thanhdatpb.listingguard.api.workspace.audit.InformationFindings;
import com.thanhdatpb.listingguard.trademark.AdjustmentReason;
import com.thanhdatpb.listingguard.trademark.RiskLevel;
import com.thanhdatpb.listingguard.trademark.config.FamousNameSettings;
import com.thanhdatpb.listingguard.trademark.config.OrdinaryWords;
import com.thanhdatpb.listingguard.trademark.config.Templates;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Why a trademark finding is lower because of its words, in the language of the request (ADR-130). A stored finding keeps the sentence of the ruleset in
 * Vietnamese and no reason code, so the reason is read from that sentence: the note of the served ruleset that it holds. A finding of an earlier ruleset holds
 * none, and then its stored sentence is shown as before.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class TrademarkSentences {

    private final ConsoleMessages messages;
    private final TrademarkRulesets rulesets;

    public TrademarkSentences(ConsoleMessages messages, TrademarkRulesets rulesets) {
        this.messages = messages;
        this.rulesets = rulesets;
    }

    /** The sentence of a stored finding that says how many information findings there are, or why it is lower; empty for any other. */
    public Optional<String> stored(String ruleId, String message, String mark, String about) {
        if (InformationFindings.TOTAL_RULE.equals(ruleId)) {
            return Optional.of(messages.get("workspace.trademark.information_total", about));
        }
        OrdinaryWords words = rulesets.ruleset().ordinaryWords();
        if (message == null || mark == null) {
            return Optional.empty();
        }
        FamousNameSettings names = rulesets.ruleset().famousName();
        if (names != null && names.places() != null && message.contains(Templates.fill(names.places().acrossNote(), Map.of("mark", mark)))) {
            return Optional.of(why("across_punctuation", mark));
        }
        if (names != null && names.places() != null && names.places().supply() != null) {
            // ADR-144: a maker, a carrier, a payment, a marketplace or a device, each note up to the words beside the name
            FamousNameSettings.Supply supply = names.places().supply();
            for (String note : List.of(supply.makerNote(), supply.makerTitleNote(), supply.carrierNote(), supply.placeNote(), supply.fitsNote())) {
                if (message.contains(Templates.fill(note.substring(0, note.indexOf("{word}")), Map.of("mark", mark)))) {
                    return Optional.of(why("supply_name", mark));
                }
            }
        }
        if (names != null && names.fame() != null) {
            // ADR-138, ADR-139: the notes that come with the list of famous names, each up to the other words it names; the ones that say "information" first
            FamousNameSettings.Fame fame = names.fame();
            for (Note note : List.of(new Note("other_sense_info", fame.plainNote()), new Note("historic_name_info", fame.historicNote()),
                    new Note("historic_name", fame.estateNote()), new Note("other_sense", fame.senseNote()))) {
                int other = note.text().contains("{word}") ? note.text().indexOf("{word}") : note.text().indexOf("{name}");
                if (message.contains(Templates.fill(note.text().substring(0, other), Map.of("mark", mark)))) {
                    return Optional.of(why(note.key(), mark));
                }
            }
        }
        if (!words.declared()) {
            return Optional.empty();
        }
        OrdinaryWords.Notes notes = words.notes();
        for (Note note : List.of(new Note("ordinary_word", notes.word()), new Note("ordinary_word_alone", notes.wordAlone()),
                new Note("brand_word", notes.brandWord()), new Note("ordinary_phrase", notes.phrase()),
                new Note("ordinary_phrase_info", notes.phraseInformation()))) {
            if (message.contains(Templates.fill(note.text(), Map.of("mark", mark)))) {
                return Optional.of(why(note.key(), mark));
            }
        }
        return Optional.empty();
    }

    /**
     * The sentence of a finding of a check that was just run, whose reason codes are at hand; empty when the words did not lower it.
     *
     * @param level the level of the finding, which tells the two cases of a code apart
     */
    public Optional<String> fresh(String mark, List<String> reasons, RiskLevel level) {
        return fresh(LocaleContextHolder.getLocale(), mark, reasons, level);
    }

    /** {@link #fresh(String, List, RiskLevel)} in the language a screen was asked in. */
    public Optional<String> fresh(Locale locale, String mark, List<String> reasons, RiskLevel level) {
        boolean information = level == RiskLevel.LOW;
        String key = reasons.contains(AdjustmentReason.SUPPLY_NAME.code()) ? "supply_name"
                : reasons.contains(AdjustmentReason.ACROSS_PUNCTUATION.code()) ? "across_punctuation"
                : reasons.contains(AdjustmentReason.HISTORIC_NAME.code()) ? information ? "historic_name_info" : "historic_name"
                : reasons.contains(AdjustmentReason.OTHER_SENSE.code()) ? information ? "other_sense_info" : "other_sense"
                : reasons.contains(AdjustmentReason.BRAND_WORD.code()) ? "brand_word"
                : reasons.contains(AdjustmentReason.ORDINARY_WORD.code()) ? information ? "ordinary_word" : "ordinary_word_alone"
                : reasons.contains(AdjustmentReason.ORDINARY_PHRASE.code()) ? information ? "ordinary_phrase_info" : "ordinary_phrase" : null;
        return Optional.ofNullable(key).map(found -> messages.get(locale, "workspace.trademark.why." + found, mark));
    }

    /** The reason codes of the adjustments of a finding as a check gives it back. */
    public static List<String> codes(List<TrademarkCheckResult.RiskAdjustmentView> adjustments) {
        return adjustments.stream().map(TrademarkCheckResult.RiskAdjustmentView::reason).toList();
    }

    private String why(String key, String mark) {
        return messages.get("workspace.trademark.why." + key, mark);
    }

    private record Note(String key, String text) {
    }
}
