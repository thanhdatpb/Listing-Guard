package com.thanhdatpb.listingguard.api.console;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The sign-in pages (ADR-027, UX-7): the card with the ways that are on, "check your inbox" after a link was asked for, the link that is used or
 * expired, and the identity Cloudflare Access verified but the console refuses. With {@code /app} on, {@link SignInPages} draws them there
 * (ADR-094); otherwise they are plain server pages that work without a script.
 */
@Controller
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
public class ConsoleLoginController {

    public record EmailForm(@NotBlank @Email @Size(max = 254) String email) { }

    private final org.springframework.beans.factory.ObjectProvider<MagicLinkService> magicLinks;
    private final ConsoleProperties properties;
    private final ConsoleMessages messages;
    private final SignInFrame frame;
    private final SignInPages pages;
    private final HttpSessionSecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    ConsoleLoginController(org.springframework.beans.factory.ObjectProvider<MagicLinkService> magicLinks,
                           ConsoleProperties properties, ConsoleMessages messages, SignInFrame frame, SignInPages pages) {
        this.magicLinks = magicLinks;
        this.properties = properties;
        this.messages = messages;
        this.frame = frame;
        this.pages = pages;
    }

    /** The app frame of ADR-080: with it on, the sign-in page names the product where it said "console". */
    private boolean appShell;

    @org.springframework.beans.factory.annotation.Autowired
    void setAppShell(org.springframework.beans.factory.ObjectProvider<AppNavAdvice> shell) {
        this.appShell = shell.getIfAvailable() != null;
    }

    @GetMapping("/")
    public String root(Model model, @RequestParam(required = false) String logout,
            @RequestParam(required = false) String access, @RequestParam(required = false) String next,
            HttpServletRequest request, HttpServletResponse response) {
        org.springframework.security.core.Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken)) {
            return "redirect:" + (appShell ? "/app/" : "/console/");
        }
        return login(model, logout, access, next, request, response);
    }

    @GetMapping("/login")
    public String login(Model model, @RequestParam(required = false) String logout,
                        @RequestParam(required = false) String access, @RequestParam(required = false) String next,
                        HttpServletRequest request, HttpServletResponse response) {
        // The return address is kept in the browser's session, never in the e-mailed link.
        SignInReturn.remember(request, next);
        HttpSession session = request.getSession(false);
        if ("denied".equals(access)) {
            Optional<String> refused = properties.cloudflareAccessEnabled() ? SignInSession.refused(session) : Optional.empty();
            if (refused.isPresent()) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                if (pages.on()) return pages.refused(request, response, refused.get());
                model.addAttribute("refusedEmail", refused.get());
                model.addAttribute("refusedLead", messages.get(frame.accessKey("login.refused.lead.")));
                return "console/no-access";
            }
            // An error only when Access sent an assertion that could not be verified (ADR-108). Arriving with none is not a failure: the
            // plain card, with no error and no 403.
            if (properties.cloudflareAccessEnabled() && SignInSession.takeUnverified(session)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                model.addAttribute("error", messages.get("login.error.noidentity"));
            }
        }
        if (logout != null) {
            model.addAttribute("message", messages.get("login.message.signedout"));
        }
        model.addAttribute("emailForm", new EmailForm(""));
        return card(model, request, response);
    }

    /** The sign-in card: only the ways that are on. */
    private String card(Model model, HttpServletRequest request, HttpServletResponse response) {
        // The button always starts the Access sign-in through the console root, which Access covers; the page remembered in the session is
        // where the person is sent from there (ADR-108). Pointing at the remembered page would loop when Access covers only /console/*.
        String accessHref = request.getContextPath() + "/console/";
        if (pages.on()) {
            EmailForm typed = (EmailForm) model.getAttribute("emailForm");
            return pages.card(request, response, properties.cloudflareAccessEnabled(), properties.magicLinkEnabled(), accessHref,
                    (String) model.getAttribute("message"), (String) model.getAttribute("error"), typed == null ? "" : typed.email(),
                    (String) model.getAttribute("emailError"), (String) model.getAttribute("passwordError"));
        }
        model.addAttribute("accessEnabled", properties.cloudflareAccessEnabled());
        model.addAttribute("passwordEnabled", properties.magicLinkEnabled());
        model.addAttribute("autoCreate", properties.cloudflareAccessEnabled() && properties.accessAutoCreate());
        model.addAttribute("accessLabel", messages.get(frame.accessKey("login.access.")));
        model.addAttribute("accessGoogle", frame.accessKey("").equals("google"));
        model.addAttribute("accessHref", accessHref);
        return "console/login";
    }

    @PostMapping("/login")
    public String signIn(@Valid @ModelAttribute("emailForm") EmailForm form, BindingResult binding,
                         @RequestParam(required = false) String password, HttpServletRequest request,
                         HttpServletResponse response, Model model) throws java.io.IOException {
        if (!properties.magicLinkEnabled()) return "redirect:/login";
        boolean missing = password == null || password.isEmpty();
        if (binding.hasErrors() || missing) {
            if (binding.hasErrors()) model.addAttribute("emailError", messages.get("login.error.email"));
            if (missing) model.addAttribute("passwordError", messages.get("login.error.password.required"));
            return card(model, request, response);
        }
        SignInSession.typed(request, form.email().strip());
        MagicLinkService.Attempt attempt = magicLinks.getObject().signIn(form.email(), password, request.getRemoteAddr());
        if (attempt.user().isEmpty()) {
            model.addAttribute("error", messages.get(attempt.limited() ? "login.error.limit" : "login.error.credentials"));
            return card(model, request, response);
        }
        return enter(attempt.user().get(), request, response);
    }

    @GetMapping("/login/forgot")
    public String forgot(Model model, HttpServletRequest request, HttpServletResponse response) {
        if (!properties.magicLinkEnabled()) return "redirect:/login";
        model.addAttribute("emailForm", new EmailForm(SignInSession.typed(request.getSession(false)).orElse("")));
        return forgotCard(model, request, response);
    }

    private String forgotCard(Model model, HttpServletRequest request, HttpServletResponse response) {
        if (pages.on()) {
            EmailForm typed = (EmailForm) model.getAttribute("emailForm");
            return pages.forgot(request, response, typed.email(), (String) model.getAttribute("emailError"));
        }
        return "console/forgot";
    }

    @PostMapping("/login/forgot")
    public String requestLink(@Valid @ModelAttribute("emailForm") EmailForm form, BindingResult binding,
                              HttpServletRequest request, HttpServletResponse response, Model model) {
        if (!properties.magicLinkEnabled()) return "redirect:/login";
        if (binding.hasErrors()) {
            model.addAttribute("emailError", messages.get("login.error.email"));
            return forgotCard(model, request, response);
        }
        MagicLinkService.LinkRequest link = magicLinks.getObject().requestSignIn(form.email(), request.getRemoteAddr());
        // The page names the address as typed (UX-17): the person sees where the link went and can correct a typo. Nothing on it depends on
        // whether the address has an account.
        String email = form.email().strip();
        SignInSession.typed(request, email);
        if (pages.on()) {
            return pages.sent(request, response, email, link, properties.emailLimit(), properties.rateWindow().toMinutes());
        }
        model.addAttribute("email", email);
        model.addAttribute("link", link);
        model.addAttribute("clock", clock(link.resendAfterSeconds()));
        model.addAttribute("limit", properties.emailLimit());
        model.addAttribute("windowMinutes", properties.rateWindow().toMinutes());
        model.addAttribute("gmail", frame.opensGmail(email));
        return "console/login-sent";
    }

    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Where {@code /app} leaves somebody who is signed in while its screens are switched off. */
    @GetMapping("/login/app-off")
    public String appOff(Model model, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        return "console/app-off";
    }

    @GetMapping("/login/verify")
    public String verifyPage(@RequestParam(required = false) String token, HttpServletRequest request, HttpServletResponse response,
                             Model model) {
        MagicLinkService service = magicLinks.getIfAvailable();
        if (service == null || !service.isValid(token)) return unusable(request, response, model);
        return setPasswordCard(token, request, response, model);
    }

    private String setPasswordCard(String token, HttpServletRequest request, HttpServletResponse response, Model model) {
        if (pages.on()) {
            return pages.verify(request, response, token, (String) model.getAttribute("passwordError"),
                    (String) model.getAttribute("confirmError"));
        }
        model.addAttribute("valid", true);
        model.addAttribute("token", token);
        return "console/verify";
    }

    /** A link that is used, expired or not one of ours. The address offered is the one typed in this browser; a token never gives one away. */
    private String unusable(HttpServletRequest request, HttpServletResponse response, Model model) {
        String typed = SignInSession.typed(request.getSession(false)).orElse("");
        if (pages.on()) return pages.expired(request, response, properties.magicLinkEnabled(), typed);
        model.addAttribute("valid", false);
        model.addAttribute("magicEnabled", properties.magicLinkEnabled());
        model.addAttribute("email", typed);
        return "console/verify";
    }

    @PostMapping("/login/verify")
    public String verify(@RequestParam(required = false) String token, @RequestParam(required = false) String password,
                         @RequestParam(required = false) String confirm, HttpServletRequest request,
                         HttpServletResponse response, Model model) throws java.io.IOException {
        MagicLinkService service = magicLinks.getIfAvailable();
        if (service == null || !service.isValid(token)) return unusable(request, response, model);
        // a refused password leaves the link unused
        if (!MagicLinkService.acceptable(password)) {
            model.addAttribute("passwordError", messages.get("password.error.length", MagicLinkService.MIN_PASSWORD_LENGTH));
            return setPasswordCard(token, request, response, model);
        }
        if (!password.equals(confirm)) {
            model.addAttribute("confirmError", messages.get("password.error.mismatch"));
            return setPasswordCard(token, request, response, model);
        }
        Optional<ConsoleUser> user = service.setPassword(token, password);
        if (user.isEmpty()) return unusable(request, response, model);
        return enter(user.get(), request, response);
    }

    private String enter(ConsoleUser user, HttpServletRequest request, HttpServletResponse response) throws java.io.IOException {
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                List.of(new SimpleGrantedAuthority("ROLE_CONSOLE"))));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        SignInSession.signedIn(session);
        Optional<String> next = SignInReturn.take(session);
        if (next.isPresent()) {
            response.sendRedirect(request.getContextPath() + next.get());
            return null;
        }
        SignInSession.arrived(session);
        return "redirect:/";
    }
}
