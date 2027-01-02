package com.thanhdatpb.listingguard.api.llm;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.env.Environment;

/**
 * Whether a configured inference route may be used, decided from what the operator declared about it and never from what a model
 * says (ADR-146): what it costs, where it may run and when that was last checked.
 *
 * <p>The program cannot see the billing state of a vendor account. A declared free allocation holds only while that account cannot
 * be charged, which the operator keeps true at the vendor.
 */
public final class LlmRoutePolicy {

    /** What a request on the route costs. Free-only mode calls the first three and nothing else. */
    public enum Pricing {
        FREE_ENDPOINT, FREE_ALLOCATION, FREE_TRIAL, UNVERIFIED, PAID;

        boolean free() {
            return this == FREE_ENDPOINT || this == FREE_ALLOCATION || this == FREE_TRIAL;
        }
    }

    public enum Deployment { PRODUCTION, DEVELOPMENT_ONLY }

    /** Vendors whose requests need more than the OpenAI-compatible body, or whose answers must be checked. */
    public enum Vendor {
        OPENROUTER("openrouter.ai"), NVIDIA("integrate.api.nvidia.com"), OTHER(null);

        private final String host;

        Vendor(String host) {
            this.host = host;
        }
    }

    /** What a model can do, as the operator declared it. No current purpose needs more than a text answer. */
    public enum Capability { JSON_OBJECT, JSON_SCHEMA, TOOLS, VISION, REASONING }

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    /**
     * @param blockedReason why the route is never called; null when it may be used
     * @param freeUntil     the last UTC day the declared price is fresh enough in free-only mode; null when nothing expires
     */
    public record Decision(String blockedReason, LocalDate freeUntil) {

        public boolean allowed() {
            return blockedReason == null;
        }

        public boolean allowedOn(LocalDate day) {
            return allowed() && (freeUntil == null || !day.isAfter(freeUntil));
        }
    }

    private LlmRoutePolicy() {
    }

    /** A development or trial route needs the dev profile, and no profile may be prod. */
    static boolean developmentProfile(Environment environment) {
        var profiles = Arrays.asList(environment.getActiveProfiles());
        return profiles.contains("dev") && !profiles.contains("prod");
    }

    /**
     * The vendor of a route: by its host, or as declared for a loopback address (a test stub or a local proxy). A declared vendor
     * with any other host is refused, so the key of a vendor is never sent to somebody else.
     */
    static Vendor vendor(Vendor declared, String baseUrl) {
        String host = host(baseUrl);
        Vendor byHost = Arrays.stream(Vendor.values()).filter(v -> v.host != null && v.host.equals(host)).findFirst()
                .orElse(Vendor.OTHER);
        if (declared == null || declared == byHost) {
            return byHost;
        }
        if (byHost != Vendor.OTHER || !LOOPBACK.contains(host)) {
            throw new IllegalStateException("A route declared as " + declared + " must use "
                    + (declared.host == null ? "its own base URL" : declared.host) + " or a loopback address");
        }
        return declared;
    }

    static boolean loopback(String baseUrl) {
        return LOOPBACK.contains(host(baseUrl));
    }

    static String host(String baseUrl) {
        try {
            String host = baseUrl == null ? null : URI.create(baseUrl).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /**
     * The custom gateway (AI-PROVIDER01): synthetic staging only, so no address that receives listing or policy text may be it
     * (AI-INT04).
     */
    public static boolean stagingOnly(String baseUrl) {
        return host(baseUrl).replaceFirst("\\.$", "").equals(CustomLlmProperties.HOST);
    }

    /**
     * @param pricing    null when not declared: unverified, except for a loopback address, which is a model on this machine
     * @param verifiedOn ISO date the price was last checked, or blank
     */
    static Decision decide(Pricing pricing, String verifiedOn, Deployment deployment, Vendor vendor, String model, String baseUrl,
                           boolean freeOnly, int maxAgeDays, boolean developmentProfile, LocalDate today) {
        if (stagingOnly(baseUrl)) {
            return blocked("custom gateway: unverified pricing, synthetic staging only");
        }
        Deployment where = deployment != null ? deployment
                : vendor == Vendor.NVIDIA ? Deployment.DEVELOPMENT_ONLY : Deployment.PRODUCTION;
        if (where == Deployment.DEVELOPMENT_ONLY && !developmentProfile) {
            return blocked("development only: it needs the dev profile and no prod profile");
        }
        if (vendor != Vendor.OTHER && alias(model)) {
            return blocked("'" + model + "' is an alias or a router, not a pinned model");
        }
        if (!freeOnly) {
            return new Decision(null, null);
        }
        if (vendor == Vendor.OPENROUTER && !model.endsWith(":free")) {
            return blocked("free-only: an OpenRouter model id must end in :free");
        }
        if (pricing == null && loopback(baseUrl)) {
            return new Decision(null, null);
        }
        if (pricing == null || !pricing.free()) {
            return blocked("free-only: the price is " + (pricing == null ? "not declared" : pricing.name().toLowerCase(Locale.ROOT)));
        }
        if (verifiedOn == null || verifiedOn.isBlank()) {
            return blocked("free-only: no date the price was verified on");
        }
        LocalDate date;
        try {
            date = LocalDate.parse(verifiedOn.strip());
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("verified-on must be a date such as 2027-01-01");
        }
        if (date.isAfter(today)) {
            return blocked("free-only: the verification date " + date + " is in the future");
        }
        LocalDate until = date.plusDays(maxAgeDays);
        if (today.isAfter(until)) {
            return blocked("free-only: the price was verified on " + date + ", more than " + maxAgeDays + " days ago");
        }
        return new Decision(null, until);
    }

    private static boolean alias(String model) {
        return model.startsWith("~") || model.contains("latest") || model.equals("openrouter/auto") || model.equals("openrouter/free");
    }

    private static Decision blocked(String reason) {
        return new Decision(reason, null);
    }
}
