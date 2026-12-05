package com.thanhdatpb.listingguard.api.app.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.thanhdatpb.listingguard.api.app.ViewerResolver;
import com.thanhdatpb.listingguard.api.app.nav.AppNavService.NavQuery;
import com.thanhdatpb.listingguard.api.console.ConsoleUser;
import com.thanhdatpb.listingguard.api.web.Problems;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.TreeMap;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.RequestContextUtils;

@RestController
@RequestMapping(path = "/app-api", produces = MediaType.APPLICATION_JSON_VALUE)
@AppWebEnabled
class AppWebApiController {

    record Frame(AppWebNav.Nav nav, String csrfToken) {
    }

    record Messages(String locale, Map<String, String> messages) {
    }

    private final ViewerResolver viewers;
    private final AppWebNav nav;
    private final ObjectMapper mapper;

    AppWebApiController(ViewerResolver viewers, AppWebNav nav, ObjectMapper mapper) {
        this.viewers = viewers;
        this.nav = nav;
        this.mapper = mapper;
    }

    @GetMapping("/nav")
    ResponseEntity<Frame> nav(@AuthenticationPrincipal ConsoleUser user, @RequestParam(required = false) String project,
                              @Parameter(hidden = true) CsrfToken csrf, HttpServletRequest request) {
        var locale = RequestContextUtils.getLocale(request);
        var viewer = viewers.of(user, locale).orElseThrow(() -> new ErrorResponseException(HttpStatus.FORBIDDEN,
                Problems.of(HttpStatus.FORBIDDEN, "forbidden", "This account has no access to the console."), null));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Frame(nav.of(viewer, NavQuery.of(project)), csrf.getToken()));
    }

    @GetMapping("/messages")
    ResponseEntity<Messages> messages(@RequestParam String ns, HttpServletRequest request)
            throws com.fasterxml.jackson.core.JsonProcessingException, NoSuchAlgorithmException {
        if (!"app".equals(ns)) {
            throw new ErrorResponseException(HttpStatus.BAD_REQUEST,
                    Problems.of(HttpStatus.BAD_REQUEST, "unknown-namespace", "The namespace must be app."), null);
        }
        var locale = RequestContextUtils.getLocale(request);
        var bundle = ResourceBundle.getBundle("messages", locale, ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        Map<String, String> entries = new TreeMap<>();
        bundle.keySet().stream().filter(key -> key.startsWith("app.")).forEach(key -> entries.put(key, bundle.getString(key)));
        var response = new Messages(locale.getLanguage(), entries);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(response)));
        return ResponseEntity.ok().eTag(hash).cacheControl(CacheControl.noCache().cachePrivate())
                .varyBy(HttpHeaders.COOKIE, HttpHeaders.ACCEPT_LANGUAGE).body(response);
    }
}
