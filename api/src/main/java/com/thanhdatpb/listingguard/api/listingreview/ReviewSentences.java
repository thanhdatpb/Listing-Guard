package com.thanhdatpb.listingguard.api.listingreview;

import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/** The sentences of {@code reviews*.properties}, in Vietnamese unless the request asks for English. */
@Component
public class ReviewSentences {

    static final Locale VIETNAMESE = Locale.forLanguageTag("vi");

    private final MessageSource source;

    public ReviewSentences(MessageSource source) {
        this.source = source;
    }

    /** The language of a request: English when {@code Accept-Language} starts with it, else Vietnamese. */
    static Locale locale(String acceptLanguage) {
        return acceptLanguage != null && acceptLanguage.strip().toLowerCase(Locale.ROOT).startsWith("en") ? Locale.ENGLISH : VIETNAMESE;
    }

    String get(Locale locale, String key, Object... args) {
        return source.getMessage(key, args, locale);
    }

    /** {@code fallback} when the key is in no bundle: a rule of a later ruleset. */
    String getOr(Locale locale, String key, String fallback, Object... args) {
        String found = source.getMessage(key, args, null, locale);
        return found != null ? found : source.getMessage(fallback, args, locale);
    }

    String level(Locale locale, ListingReviewResponse.Level level) {
        return get(locale, "review.level." + level.name());
    }
}
