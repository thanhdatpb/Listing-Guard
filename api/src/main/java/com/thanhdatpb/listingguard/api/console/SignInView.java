package com.thanhdatpb.listingguard.api.console;

import java.util.List;

/**
 * One page on the way in as {@code /app} draws it (ADR-094): the words already in the language of the request, and what the page may do. A part
 * that the page does not have is {@code null}. The browser decides nothing from it: the rules stay in the controllers.
 */
record SignInView(Kind kind, String title, String brand, String heading, String lead, String message, String error, String help,
                  Csrf csrf, Link access, String or, Form form, Sent sent, Verify verify, Refused refused, List<Choice> projects,
                  Foot foot, String demo, Intro intro, boolean google, String back) {

    enum Kind { CARD, FORGOT, SENT, VERIFY, EXPIRED, REFUSED, PROJECT }

    /** The column beside the card: what the product does. It is the same on every page. */
    record Intro(String label, String line1, String line2, String lead, String lookup, String fix, String history) {
    }

    record Csrf(String name, String token) {
    }

    record Link(String href, String label) {
    }

    /** The e-mail form, posted to {@code action}; with a {@code password} it signs in, without one it asks for a link. */
    record Form(String action, String label, String placeholder, String value, String error, String submit, Password password,
                Link forgot) {
    }

    record Password(String label, String error, String show, String hide) {
    }

    /** "Check your inbox": {@code resendSeconds} is the pause the server asks for before the next send, zero when there is none. */
    record Sent(String before, String email, String after, List<String> notes, String gmail, String resend, long resendSeconds,
                boolean limitReached, String waitLabel, String limit, Link other) {
    }

    record Verify(String token, String submit, Password password, Password confirm) {
    }

    record Refused(String email, String copy, String copied, String signOut) {
    }

    record Choice(String id, String name) {
    }

    record Language(String code, String name, String href, boolean current) {
    }

    record Foot(String languageLabel, List<Language> languages, String workspace, String version) {
    }
}
