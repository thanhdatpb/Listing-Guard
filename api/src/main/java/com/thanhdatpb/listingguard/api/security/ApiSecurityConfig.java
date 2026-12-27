package com.thanhdatpb.listingguard.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.web.AppWebNav;
import com.thanhdatpb.listingguard.api.app.web.AppWebPolicy;
import com.thanhdatpb.listingguard.api.client.ApiKeyRepository;
import com.thanhdatpb.listingguard.api.client.ClientProvisioning;
import com.thanhdatpb.listingguard.api.console.CloudflareAccessAuthenticationFilter;
import com.thanhdatpb.listingguard.api.console.SessionEpochFilter;
import com.thanhdatpb.listingguard.api.console.CloudflareAccessLoginService;
import com.thanhdatpb.listingguard.api.console.ConsoleProperties;
import com.thanhdatpb.listingguard.api.console.ConsoleAccountRoles;
import com.thanhdatpb.listingguard.api.console.SignInReturn;
import com.thanhdatpb.listingguard.api.console.bulk.BulkProperties;
import com.thanhdatpb.listingguard.api.image.ImageProperties;
import com.thanhdatpb.listingguard.api.phrase.PhraseScreeningProperties;
import com.thanhdatpb.listingguard.api.web.BodyLimitFilter;
import com.thanhdatpb.listingguard.api.web.ProblemResponses;
import com.thanhdatpb.listingguard.api.web.RequestIdFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.header.HeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter.XFrameOptionsMode;

/**
 * Wires the request filters in a fixed order: request id, body size limit, API key, rate limit. Only for web
 * applications, so the one-shot jobs (ingest, evaluation, admin) need none of it. Clients and keys are read from
 * the database; when none exists the application still starts and logs a warning (ADR-007).
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties({SecurityProperties.class, ApiProperties.class, RateLimitProperties.class, NamedKeyLimitProperties.class, ConsoleProperties.class})
public class ApiSecurityConfig {

    private static final HeaderWriter DENY = new XFrameOptionsHeaderWriter(XFrameOptionsMode.DENY);
    private static final HeaderWriter SAME_ORIGIN = new XFrameOptionsHeaderWriter(XFrameOptionsMode.SAMEORIGIN);

    @Bean
    public ClientAuthenticator clientAuthenticator(ApiKeyRepository keys, SecurityProperties properties) {
        return new DatabaseClientAuthenticator(keys, properties.authCacheTtl(), properties.lastUsedInterval());
    }

    /** Fails the start-up when development-only settings are combined with a profile that must not have them. */
    @Bean
    public StartupSafetyCheck startupSafetyCheck(SecurityProperties security, ApiProperties properties, Environment environment) {
        boolean devKeyConfigured = security.devApiKey() != null && !security.devApiKey().isBlank();
        return new StartupSafetyCheck(devKeyConfigured, properties.swaggerUiEnabled(), environment);
    }

    @Bean
    public ConsoleStartupSafetyCheck consoleStartupSafetyCheck(ConsoleProperties console, Environment environment) {
        return new ConsoleStartupSafetyCheck(console, environment.getProperty("spring.mail.host"), environment);
    }

    /** Registers the development key (when configured) and warns when no key can authenticate. */
    @Bean
    public ClientBootstrap clientBootstrap(ClientProvisioning provisioning, ApiKeyRepository keys, SecurityProperties properties,
                                           StartupSafetyCheck safetyCheck) {
        return new ClientBootstrap(provisioning, keys, properties.devApiKey());
    }

    @Bean
    public RateLimiter rateLimiter(RateLimitProperties properties) {
        return new RateLimiter(properties);
    }

    @Bean
    public FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
        return register(new RequestIdFilter(), Ordered.HIGHEST_PRECEDENCE);
    }

    @Bean
    public FilterRegistrationBean<BodyLimitFilter> bodyLimitFilter(ApiProperties properties, ImageProperties images,
                                                                   ConsoleProperties console, BulkProperties bulk,
                                                                   PhraseScreeningProperties phrases,
                                                                   com.thanhdatpb.listingguard.api.workspace.WorkspaceProperties workspace,
                                                                   org.springframework.core.env.Environment environment, ObjectMapper mapper) {
        // the image endpoint takes a multipart body of its own, larger limit, but only while image checks are enabled: when
        // they are off a large upload gets the ordinary 413 and is never staged (ADR-008). The POSTs of the console's bulk
        // check and of its periodic re-audit do the same, only while the console is on (ADR-029, ADR-035)
        Map<String, Long> uploads = new LinkedHashMap<>();
        if (images.enabled()) {
            uploads.put("/api/v1/image-checks", images.maxRequestSize().toBytes());
        }
        if (console.enabled()) {
            // the periodic re-audit of the app reads a file the person chose (ADR-029, ADR-035)
            uploads.put("/app-api/check/reaudit/run", bulk.requestLimitBytes());
        }
        if (console.enabled() && workspace.enabled()) {
            // the workspace's upload step takes a file or pasted cells up to the larger of its two limits (ADR-059)
            uploads.put("/app-api/import/files", workspace.requestLimitBytes());
            if (com.thanhdatpb.listingguard.api.ads.AdsProducts.anyEnabled(environment)) {
                uploads.put("/app-api/ads/accounts/{account}/templates", workspace.requestLimitBytes());
                uploads.put("/app-api/ads/accounts/{account}/batches/{batch}/results", workspace.requestLimitBytes());
                uploads.put("/app-api/ads/accounts/{account}/preview", workspace.requestLimitBytes());
                uploads.put("/app-api/ads/accounts/{account}/suggested-bids", workspace.requestLimitBytes());
            }
        }
        Map<String, Long> jsonLimits = new LinkedHashMap<>();
        if (phrases.enabled()) {
            jsonLimits.put("/api/v1/phrase-screenings", PhraseScreeningProperties.MAX_BODY_BYTES);
            jsonLimits.put("/api/v1/phrase-screenings/short", PhraseScreeningProperties.MAX_BODY_BYTES);
        }
        if (console.enabled()) {
            // the quick check sends the rows of the table the browser read, as the bulk check of the old console did
            for (String path : List.of("/app-api/check", "/app-api/check/columns", "/app-api/check/listings/scan", "/app-api/check/listings/mapping",
                    "/app-api/check/listings/fix-all-certain", "/app-api/check/listings/export")) {
                jsonLimits.put(path, bulk.requestLimitBytes());
            }
        }
        return register(new BodyLimitFilter(properties.maxBodyBytes(), mapper, uploads, jsonLimits),
                Ordered.HIGHEST_PRECEDENCE + 10);
    }

    @Bean
    public FilterRegistrationBean<ApiKeyFilter> apiKeyFilter(ClientAuthenticator authenticator, ApiProperties properties,
                                                             ConsoleProperties console, ObjectMapper mapper) {
        return register(new ApiKeyFilter(authenticator, properties.swaggerUiEnabled(), console.enabled(), mapper),
                Ordered.HIGHEST_PRECEDENCE + 20);
    }

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilter(RateLimiter limiter, RateLimitProperties properties,
                                                                  NamedKeyLimitProperties named, ObjectMapper mapper) {
        FilterRegistrationBean<RateLimitFilter> registration = register(new RateLimitFilter(limiter,
                new RateLimiter(named.requestsPerMinute(), named.burst(), System::nanoTime),
                new RateLimiter(named.callerRequestsPerMinute(), named.callerBurst(), System::nanoTime), mapper), Ordered.HIGHEST_PRECEDENCE + 30);
        registration.setEnabled(properties.enabled());
        return registration;
    }

    @Bean
    @Order(1)
    @ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
    public SecurityFilterChain consoleSecurityFilterChain(HttpSecurity http, ConsoleProperties console,
                                                            CloudflareAccessLoginService accessLogin, ObjectMapper mapper,
                                                            ObjectProvider<AppWebNav> web, ConsoleAccountRoles roles) throws Exception {
        AccessDeniedHandler pages = new AccessDeniedHandlerImpl();
        boolean appWeb = web.getIfAvailable() != null;
        // /app-api (ADR-080) is the console's own JSON: the same session and CSRF rules as the pages, answered with problems instead of redirects
        http.securityMatcher("/", "/login", "/login/**", "/console", "/console/**", "/logout", "/app", "/app/**", "/app-api", "/app-api/**")
                .authorizeHttpRequests(authorize -> authorize
                        // the page inside the preview of a listing is only for people who signed in (ADR-121)
                        .requestMatchers(AppWebPolicy.FRAME_PATH).authenticated()
                        .requestMatchers("/", "/login", "/login/**", "/app", "/app/**").permitAll()
                        .anyRequest().authenticated())
                .csrf(csrf -> {
                    if (appWeb) {
                        var repository = new HttpSessionCsrfTokenRepository();
                        repository.setHeaderName("X-XSRF-TOKEN");
                        csrf.csrfTokenRepository(repository).csrfTokenRequestHandler(new AppWebCsrfHandler());
                    }
                })
                .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, authException) -> {
                            if (isAppApi(request)) {
                                notSignedIn(request, response, mapper);
                            } else {
                                // a browser that asked for a page is brought back to it after signing in (ADR-080 decision 11)
                                response.sendRedirect(SignInReturn.signInAddress(request));
                            }
                        })
                        .accessDeniedHandler((request, response, denied) -> {
                            if (denied instanceof CsrfException) {
                                request.setAttribute(ConsoleDenialLogFilter.REASON, "csrf");
                            }
                            if (!isAppApi(request)) {
                                pages.handle(request, response, denied);
                            } else if (SecurityContextHolder.getContext().getAuthentication() == null) {
                                // the CSRF filter runs first: a request with no session is told that, not that its token is missing
                                notSignedIn(request, response, mapper);
                            } else if (denied instanceof CsrfException) {
                                ProblemResponses.write(request, response, mapper, HttpStatus.FORBIDDEN, "csrf",
                                        "The CSRF token is missing or does not match the session.");
                            } else {
                                ProblemResponses.write(request, response, mapper, HttpStatus.FORBIDDEN, "forbidden", "This account may not do that.");
                            }
                        }))
                .logout(logout -> logout.logoutUrl("/logout")
                        // Sign-out ends at the public sign-in page; Access cookie expiry is handled for this host below.
                        .logoutSuccessHandler((request, response, authentication) -> {
                            if (console.cloudflareAccessEnabled()) {
                                response.addHeader("Set-Cookie", "CF_Authorization=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax");
                            }
                            response.sendRedirect(request.getContextPath() + "/?logout");
                        })
                        .invalidateHttpSession(true)
                        .deleteCookies("LISTINGGUARDSESSION"))
                .headers(headers -> headers
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        // no page may be put in a frame, except the preview of a listing in a page of the application itself (ADR-121)
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::disable)
                        .addHeaderWriter((request, response) -> (isPreviewFrame(request) ? SAME_ORIGIN : DENY).writeHeaders(request, response)));
        http.addFilterAfter(new ConsoleDenialLogFilter(roles), SecurityContextHolderFilter.class);
        // ADR-108: a session that began before the account's password was last set is signed out; Access then signs a person in again if
        // it is on, and otherwise the entry point sends the page to /login
        http.addFilterAfter(new SessionEpochFilter(roles), ConsoleDenialLogFilter.class);
        if (console.cloudflareAccessEnabled()) {
            http.addFilterBefore(new CloudflareAccessAuthenticationFilter(accessLogin, console, appWeb),
                    AnonymousAuthenticationFilter.class);
        }
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, ConsoleAccountRoles roles) throws Exception {
        http.addFilterAfter(new ConsoleDenialLogFilter(roles), SecurityContextHolderFilter.class)
                .securityMatcher("/**")
                .csrf(csrf -> csrf.ignoringRequestMatchers(ApiSecurityConfig::authenticatedByApiKey))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // /app-api belongs to the console chain above. Were that chain gone (the console off) or its matcher changed, nothing of
                // it may fall through to this open chain (ADR-080 §1.2.2).
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/app-api", "/app-api/**").denyAll()
                        .anyRequest().permitAll());
        return http.build();
    }

    private static boolean isPreviewFrame(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length()).equals(AppWebPolicy.FRAME_PATH);
    }

    private static boolean isAppApi(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.equals("/app-api") || path.startsWith("/app-api/");
    }

    private static void notSignedIn(HttpServletRequest request, HttpServletResponse response, ObjectMapper mapper) throws IOException {
        ProblemResponses.write(request, response, mapper, HttpStatus.UNAUTHORIZED, "unauthorized", "Sign in to the console first.");
    }

    /**
     * CSRF forges a request that the browser authenticates by itself, with a cookie. This chain has no cookie and no
     * session: a request is authenticated only by the {@code X-API-Key} header, which {@link ApiKeyFilter} has already
     * checked (it runs before Spring Security and marks the request), and a page on another site cannot add that header.
     * So a request that carries a valid key is exempt, and every other request that reaches this chain (the health probe,
     * the development docs) keeps the default CSRF protection. The console chain above keeps it for its cookie session.
     */
    private static boolean authenticatedByApiKey(HttpServletRequest request) {
        return request.getAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) != null;
    }

    private static <T extends Filter> FilterRegistrationBean<T> register(T filter, int order) {
        FilterRegistrationBean<T> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(order);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
