package com.thanhdatpb.listingguard.api.console;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.web.AppWebNav;
import com.thanhdatpb.listingguard.api.app.web.AppWebPolicy;
import com.thanhdatpb.listingguard.api.console.SignInView.Kind;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * The pages on the way in as {@code /app} draws them (ADR-094). The answer is the app's own {@code index.html} with the page's view model in a
 * {@code meta} element: the same address, status and headers as the server page it replaces, and no request that a person who is not signed in
 * would have to be allowed. With {@code /app} off, or without its bundle in the build, the server pages are drawn as before.
 */
@Component
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
class SignInPages {

    private final Resource shell = new ClassPathResource("META-INF/resources/app/index.html");
    private final ObjectProvider<AppWebNav> web;
    private final ObjectMapper mapper;
    private final ConsoleMessages messages;
    private final SignInFrame frame;
    private final ConsoleLanguageAdvice languages;
    private final ConsoleModelAdvice model;

    SignInPages(ObjectProvider<AppWebNav> web, ObjectMapper mapper, ConsoleMessages messages, SignInFrame frame,
                ConsoleLanguageAdvice languages, ConsoleModelAdvice model) {
        this.web = web;
        this.mapper = mapper;
        this.messages = messages;
        this.frame = frame;
        this.languages = languages;
        this.model = model;
    }

    boolean on() {
        return web.getIfAvailable() != null && shell.exists();
    }

    String card(HttpServletRequest request, HttpServletResponse response, boolean accessEnabled, boolean passwordEnabled,
                String accessHref, String message, String error, String typed, String emailError, String passwordError) {
        Page page = new Page(Kind.CARD, "login.title", messages.get("login.heading"));
        page.message = message;
        page.error = error;
        if (accessEnabled) {
            page.access = new SignInView.Link(accessHref, messages.get(frame.accessKey("login.access.")));
            page.google = frame.accessKey("").equals("google");
        }
        if (passwordEnabled) {
            page.or = accessEnabled ? messages.get("login.or") : null;
            page.form = new SignInView.Form(request.getContextPath() + "/login", messages.get("login.email.label"),
                    messages.get("login.email.placeholder"), typed == null ? "" : typed, emailError, messages.get("login.submit"),
                    password("login.password.label", passwordError),
                    new SignInView.Link(request.getContextPath() + "/login/forgot", messages.get("login.forgot")));
        }
        return write(request, response, page);
    }

    String forgot(HttpServletRequest request, HttpServletResponse response, String typed, String emailError) {
        Page page = new Page(Kind.FORGOT, "forgot.title", messages.get("forgot.heading"));
        page.lead = messages.get("forgot.lead");
        page.form = linkForm(request, typed, emailError, "forgot.submit");
        return write(request, response, page);
    }

    private SignInView.Password password(String labelKey, String error) {
        return new SignInView.Password(messages.get(labelKey), error, messages.get("login.password.show"),
                messages.get("login.password.hide"));
    }

    String sent(HttpServletRequest request, HttpServletResponse response, String email, MagicLinkService.LinkRequest link, int limit,
                long windowMinutes) {
        Page page = new Page(Kind.SENT, "login.sent.title", messages.get("login.sent.heading"));
        String prefix = link.sent() ? "login.sent." : "login.sent.stopped.";
        page.sent = new SignInView.Sent(messages.get(prefix + "before"), email, messages.get(prefix + "after"),
                List.of(messages.get("login.sent.once"), messages.get("login.sent.spam"), messages.get("login.sent.device")),
                frame.opensGmail(email) ? messages.get("login.sent.gmail") : null, messages.get("login.sent.resend"),
                link.resendAfterSeconds(), link.limitReached(), messages.get("login.sent.wait"),
                messages.get("login.sent.limit", limit, windowMinutes),
                new SignInView.Link(request.getContextPath() + "/login", messages.get("login.sent.other")));
        return write(request, response, page);
    }

    String verify(HttpServletRequest request, HttpServletResponse response, String token, String passwordError, String confirmError) {
        Page page = new Page(Kind.VERIFY, "verify.title", messages.get("verify.heading"));
        page.lead = messages.get("verify.valid", MagicLinkService.MIN_PASSWORD_LENGTH);
        page.verify = new SignInView.Verify(token, messages.get("verify.submit"),
                password("password.new.label", passwordError), password("password.confirm.label", confirmError));
        return write(request, response, page);
    }

    String expired(HttpServletRequest request, HttpServletResponse response, boolean magicEnabled, String typed) {
        Page page = new Page(Kind.EXPIRED, "login.expired.title", messages.get("login.expired.heading"));
        page.lead = messages.get("login.expired.lead");
        if (magicEnabled) {
            page.form = linkForm(request, typed, null, "login.expired.send");
        } else {
            page.access = new SignInView.Link(request.getContextPath() + "/login", messages.get("login.expired.back"));
        }
        return write(request, response, page);
    }

    String refused(HttpServletRequest request, HttpServletResponse response, String email) {
        Page page = new Page(Kind.REFUSED, "login.refused.title", messages.get("login.refused.heading"));
        page.lead = messages.get(frame.accessKey("login.refused.lead."));
        page.refused = new SignInView.Refused(email, messages.get("login.refused.copy"), messages.get("login.refused.copied"),
                messages.get("login.refused.signout"));
        return write(request, response, page);
    }

    String projects(HttpServletRequest request, HttpServletResponse response, List<SignInView.Choice> projects) {
        Page page = new Page(Kind.PROJECT, "login.project.title", messages.get("login.project.heading", projects.size()));
        page.lead = messages.get("login.project.lead");
        page.projects = projects;
        return write(request, response, page);
    }

    private SignInView.Form linkForm(HttpServletRequest request, String typed, String error, String submit) {
        return new SignInView.Form(request.getContextPath() + "/login/forgot", messages.get("login.email.label"),
                messages.get("login.email.placeholder"), typed == null ? "" : typed, error, messages.get(submit), null, null);
    }

    /** The parts a page fills; the rest of the view is the same for every page. */
    private final class Page {
        private final Kind kind;
        private final String title;
        private final String heading;
        private String lead;
        private String message;
        private String error;
        private String help;
        private SignInView.Link access;
        private String or;
        private SignInView.Form form;
        private SignInView.Sent sent;
        private SignInView.Verify verify;
        private SignInView.Refused refused;
        private List<SignInView.Choice> projects;
        private boolean google;

        private Page(Kind kind, String titleKey, String heading) {
            this.kind = kind;
            this.title = messages.get(titleKey);
            this.heading = heading;
        }
    }

    /** Writes the answer, and returns {@code null}: what a handler returns when it has written it. */
    private String write(HttpServletRequest request, HttpServletResponse response, Page page) {
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        var options = languages.languageOptions(request).stream()
                .map(option -> new SignInView.Language(option.code(), option.name(), option.href(), option.current())).toList();
        String demo = model.demoWorkspace() ? messages.get("demo.workspace.banner")
                : model.demoCatalog() ? messages.get("demo.banner") : null;
        var foot = new SignInView.Foot(messages.get("login.language"), options,
                frame.workspaceName().map(name -> messages.get("login.footer.workspace", name)).orElse(null),
                messages.get("login.footer.version", frame.version()));
        var view = new SignInView(page.kind, page.title, messages.get("brand.name"), page.heading, page.lead, page.message, page.error,
                page.help, new SignInView.Csrf(csrf.getParameterName(), csrf.getToken()), page.access, page.or, page.form, page.sent,
                page.verify, page.refused, page.projects, foot, demo, intro(), page.google, messages.get("login.expired.back"));
        try {
            String language = HtmlUtils.htmlEscape(LocaleContextHolder.getLocale().getLanguage());
            String html = shell.getContentAsString(StandardCharsets.UTF_8)
                    .replace("<html lang=\"vi\">", "<html lang=\"" + language + "\">")
                    .replace("<title>Listing Guard</title>", "<title>" + HtmlUtils.htmlEscape(page.title, "UTF-8") + "</title>")
                    .replace("</head>", "<meta name=\"lg-sign-in\" content=\""
                            + HtmlUtils.htmlEscape(json(view), "UTF-8") + "\">\n</head>");
            response.setContentType("text/html;charset=UTF-8");
            response.setHeader("Content-Security-Policy", AppWebPolicy.VALUE);
            response.getWriter().write(html);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return null;
    }

    private SignInView.Intro intro() {
        return new SignInView.Intro(messages.get("login.intro.label"), messages.get("login.intro.headline.line1"),
                messages.get("login.intro.headline.line2"), messages.get("login.intro.lead"), messages.get("login.intro.point.lookup"),
                messages.get("login.intro.point.fix"), messages.get("login.intro.point.history"));
    }

    private String json(SignInView view) {
        try {
            return mapper.writeValueAsString(view);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The sign-in view cannot be written", e);
        }
    }
}
