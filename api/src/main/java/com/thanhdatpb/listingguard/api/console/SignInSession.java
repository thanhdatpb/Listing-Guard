package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;

/**
 * What the sign-in pages keep in the browser's own session, and nowhere else: the address typed in the form, the identity Cloudflare Access
 * verified and the console refused, and the fact that a person has just arrived. None of it signs anyone in.
 */
final class SignInSession {

    private static final String TYPED = SignInSession.class.getName() + ".typed";
    private static final String REFUSED = SignInSession.class.getName() + ".refused";
    private static final String ARRIVED = SignInSession.class.getName() + ".arrived";
    private static final String UNVERIFIED = SignInSession.class.getName() + ".unverified";

    private SignInSession() {
    }

    static void typed(HttpServletRequest request, String email) {
        request.getSession(true).setAttribute(TYPED, email);
    }

    static Optional<String> typed(HttpSession session) {
        return text(session, TYPED);
    }

    /** A verified identity that may not use the console; {@code null} when the last refusal carried no identity. */
    static void refused(HttpServletRequest request, String email) {
        if (email == null) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.removeAttribute(REFUSED);
            }
        } else {
            request.getSession(true).setAttribute(REFUSED, email);
        }
    }

    /** Access sent an assertion that could not be verified (expired, wrong audience): the only case in which the card says it could not sign in. */
    static void unverified(HttpServletRequest request) {
        request.getSession(true).setAttribute(UNVERIFIED, Boolean.TRUE);
    }

    /** Whether the last assertion could not be verified; true once. */
    static boolean takeUnverified(HttpSession session) {
        if (session == null || session.getAttribute(UNVERIFIED) == null) {
            return false;
        }
        session.removeAttribute(UNVERIFIED);
        return true;
    }

    static Optional<String> refused(HttpSession session) {
        return text(session, REFUSED);
    }

    /** The person has just signed in and asked for no page in particular: the first page may ask them which project to start in. */
    static void arrived(HttpSession session) {
        session.setAttribute(ARRIVED, Boolean.TRUE);
    }

    /** Whether the person has just arrived; true once. */
    static boolean takeArrival(HttpSession session) {
        if (session == null || session.getAttribute(ARRIVED) == null) {
            return false;
        }
        session.removeAttribute(ARRIVED);
        return true;
    }

    static void signedIn(HttpSession session) {
        session.removeAttribute(TYPED);
        session.removeAttribute(REFUSED);
        session.removeAttribute(UNVERIFIED);
    }

    private static Optional<String> text(HttpSession session, String name) {
        return session != null && session.getAttribute(name) instanceof String value ? Optional.of(value) : Optional.empty();
    }
}
