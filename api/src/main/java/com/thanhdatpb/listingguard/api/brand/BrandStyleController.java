package com.thanhdatpb.listingguard.api.brand;

import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * {@code GET /brand/app.css}: the console's base style sheet ({@link ConsoleStyleBundle}), public like the rest of {@code /brand/**} (the sign-in
 * pages need it before anyone is signed in, and Cloudflare Access, which fronts {@code /console/*} only, must never sit between a page and its
 * style). The bytes are made once, at start-up. The cache is the one of {@link BrandResources}: a year and {@code immutable}, safe because every
 * page writes the address with {@code ?v=}{@link BrandAssets#version()}, which hashes these same bytes.
 */
@Controller
@io.swagger.v3.oas.annotations.Hidden
public class BrandStyleController {

    private static final MediaType CSS = new MediaType("text", "css", StandardCharsets.UTF_8);

    private final byte[] bundle = ConsoleStyleBundle.read();

    @GetMapping("/brand/app.css")
    @ResponseBody
    public ResponseEntity<byte[]> appCss() {
        return ResponseEntity.ok().contentType(CSS).header(HttpHeaders.CACHE_CONTROL, BrandResources.LONG_CACHE.getHeaderValue()).body(bundle);
    }
}
