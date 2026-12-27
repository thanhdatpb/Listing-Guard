package com.thanhdatpb.listingguard.mcp;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Start-up settings, all from the environment (ADR-017). The API key is a secret: {@link #toString()} hides it, and
 * every {@link ConfigException} names a setting without printing a value.
 *
 * @param apiKey             the key of one client; sent only in the {@code X-API-Key} header
 * @param baseUri            the API's base URL (no user info, no query, no trailing slash)
 * @param timeout            connection and request timeout toward the API
 * @param transport          STDIO (default) or HTTP
 * @param httpBindAddress    where the Streamable HTTP transport listens (loopback or private network only)
 * @param httpPort           the port of the Streamable HTTP transport (0 asks the system for a free one; tests only)
 * @param insecureHttpAllowed {@code http} to a host that is not loopback is accepted (a trusted private network)
 * @param access             the sign-in of the remote mode (ADR-145), or {@code null} for none (the default)
 */
public record McpServerConfig(
        String apiKey,
        URI baseUri,
        Duration timeout,
        TransportKind transport,
        InetAddress httpBindAddress,
        int httpPort,
        boolean insecureHttpAllowed,
        Access access) {

    /**
     * What the Cloudflare Access assertion of a request is verified against.
     *
     * @param issuer     the team's address, the {@code iss} of a good assertion
     * @param audience   the audience tag of this server's own Access application
     * @param certsUrl   where the team publishes its signing keys
     * @param publicHost the host name the server is reached at, the only one added to the Host and Origin checks
     */
    public record Access(String issuer, String audience, URI certsUrl, String publicHost) {
    }

    /** No sign-in: stdio, or HTTP on a loopback or private address as before. */
    public McpServerConfig(String apiKey, URI baseUri, Duration timeout, TransportKind transport, InetAddress httpBindAddress,
            int httpPort, boolean insecureHttpAllowed) {
        this(apiKey, baseUri, timeout, transport, httpBindAddress, httpPort, insecureHttpAllowed, null);
    }

    public static final String API_KEY = "LISTING_GUARD_MCP_API_KEY";
    public static final String BASE_URL = "LISTING_GUARD_MCP_BASE_URL";
    public static final String ALLOW_INSECURE_HTTP = "LISTING_GUARD_MCP_ALLOW_INSECURE_HTTP";
    public static final String TIMEOUT_SECONDS = "LISTING_GUARD_MCP_TIMEOUT_SECONDS";
    public static final String TRANSPORT = "LISTING_GUARD_MCP_TRANSPORT";
    public static final String HTTP_HOST = "LISTING_GUARD_MCP_HTTP_HOST";
    public static final String HTTP_PORT = "LISTING_GUARD_MCP_HTTP_PORT";
    public static final String AUTH = "LISTING_GUARD_MCP_AUTH";
    public static final String ACCESS_TEAM_DOMAIN = "LISTING_GUARD_MCP_ACCESS_TEAM_DOMAIN";
    public static final String ACCESS_AUD = "LISTING_GUARD_MCP_ACCESS_AUD";
    public static final String ACCESS_CERTS_URL = "LISTING_GUARD_MCP_ACCESS_CERTS_URL";
    public static final String PUBLIC_HOST = "LISTING_GUARD_MCP_PUBLIC_HOST";

    static final int DEFAULT_TIMEOUT_SECONDS = 20;
    static final String DEFAULT_HTTP_HOST = "127.0.0.1";
    static final int DEFAULT_HTTP_PORT = 8765;

    private static final Pattern HOST_NAME = Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");

    /** Visible ASCII only: the key goes into a header value, and a space or a control character must never get there. */
    private static final Pattern KEY_CHARACTERS = Pattern.compile("^[\\x21-\\x7E]+$");

    public McpServerConfig {
        if (apiKey == null || apiKey.isEmpty()) {
            throw new IllegalArgumentException("apiKey");
        }
        if (httpPort < 0 || httpPort > 65535) {
            throw new IllegalArgumentException("httpPort");
        }
    }

    /**
     * Reads and checks the settings.
     *
     * @throws ConfigException when a setting is missing or wrong (the message never contains a value)
     */
    public static McpServerConfig fromEnvironment(Map<String, String> env) {
        String key = required(env, API_KEY).strip();
        if (!KEY_CHARACTERS.matcher(key).matches()) {
            throw new ConfigException(API_KEY + " contains characters that cannot be sent in an HTTP header "
                    + "(only visible ASCII characters, no spaces).");
        }
        String baseUrl = required(env, BASE_URL);
        boolean insecure = bool(env, ALLOW_INSECURE_HTTP, false);
        URI baseUri = parseBaseUrl(baseUrl, insecure);
        int timeoutSeconds = integer(env, TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS, 1, 300);
        TransportKind transport = parseTransport(env.get(TRANSPORT));

        Access access = parseAccess(env, transport);
        InetAddress bind = InetAddress.getLoopbackAddress();
        int port = DEFAULT_HTTP_PORT;
        if (transport == TransportKind.HTTP) {
            bind = parseBindAddress(valueOrDefault(env, HTTP_HOST, DEFAULT_HTTP_HOST), access != null);
            port = integer(env, HTTP_PORT, DEFAULT_HTTP_PORT, 1, 65535);
        }
        return new McpServerConfig(key, baseUri, Duration.ofSeconds(timeoutSeconds), transport, bind, port, insecure, access);
    }

    /** True when the HTTP transport listens on a loopback address. */
    public boolean httpBindIsLoopback() {
        return httpBindAddress.isLoopbackAddress();
    }

    @Override
    public String toString() {
        return "McpServerConfig[baseUri=" + baseUri
                + ", timeout=" + timeout
                + ", transport=" + transport
                + ", httpBindAddress=" + httpBindAddress.getHostAddress()
                + ", httpPort=" + httpPort
                + ", insecureHttpAllowed=" + insecureHttpAllowed
                + ", auth=" + (access == null ? "none" : "cloudflare-access")
                + ", apiKey=<hidden>]";
    }

    private static URI parseBaseUrl(String raw, boolean insecureAllowed) {
        URI uri;
        try {
            uri = new URI(raw.strip());
        } catch (URISyntaxException e) {
            throw new ConfigException(BASE_URL + " is not a valid URL.");
        }
        String scheme = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(scheme);
        if (!https && !"http".equalsIgnoreCase(scheme)) {
            throw new ConfigException(BASE_URL + " must start with http:// or https://.");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new ConfigException(BASE_URL + " must name a host.");
        }
        if (uri.getRawUserInfo() != null) {
            throw new ConfigException(BASE_URL + " must not contain user info (credentials).");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new ConfigException(BASE_URL + " must not contain a query or a fragment.");
        }
        if (!https && !HostAddresses.isLoopbackHost(host) && !insecureAllowed) {
            throw new ConfigException(BASE_URL + " uses http to a host that is not loopback, so the API key would "
                    + "travel unencrypted. Use https, or set " + ALLOW_INSECURE_HTTP
                    + "=true for a trusted private network.");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return URI.create(scheme.toLowerCase(Locale.ROOT) + "://" + uri.getRawAuthority() + path);
    }

    private static TransportKind parseTransport(String raw) {
        if (raw == null || raw.isBlank()) {
            return TransportKind.STDIO;
        }
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "stdio" -> TransportKind.STDIO;
            case "http" -> TransportKind.HTTP;
            default -> throw new ConfigException(TRANSPORT + " must be 'stdio' or 'http'.");
        };
    }

    /** {@code null} for {@code none}, the default; every setting of {@code cloudflare-access} is required. */
    private static Access parseAccess(Map<String, String> env, TransportKind transport) {
        String auth = valueOrDefault(env, AUTH, "none").strip().toLowerCase(Locale.ROOT);
        if (auth.equals("none")) {
            return null;
        }
        if (!auth.equals("cloudflare-access")) {
            throw new ConfigException(AUTH + " must be 'none' or 'cloudflare-access'.");
        }
        if (transport != TransportKind.HTTP) {
            throw new ConfigException(AUTH + "=cloudflare-access needs " + TRANSPORT + "=http.");
        }
        String team = required(env, ACCESS_TEAM_DOMAIN).strip().replaceAll("/+$", "");
        String issuer = team.contains("://") ? team : "https://" + team;
        String audience = required(env, ACCESS_AUD).strip();
        String publicHost = required(env, PUBLIC_HOST).strip().toLowerCase(Locale.ROOT);
        if (!HOST_NAME.matcher(publicHost).matches()) {
            throw new ConfigException(PUBLIC_HOST + " must be a host name such as mcp.company.example: no https://, port or path.");
        }
        URI certs = keysAddress(valueOrDefault(env, ACCESS_CERTS_URL, issuer + "/cdn-cgi/access/certs"));
        return new Access(issuer, audience, certs, publicHost);
    }

    /** The signing keys decide who gets in, so they are read over https (or from this machine, in tests). */
    private static URI keysAddress(String raw) {
        URI uri;
        try {
            uri = new URI(raw.strip());
        } catch (URISyntaxException e) {
            throw new ConfigException(ACCESS_TEAM_DOMAIN + " or " + ACCESS_CERTS_URL + " is not a valid URL.");
        }
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        boolean local = "http".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && HostAddresses.isLoopbackHost(uri.getHost());
        if (uri.getHost() == null || !https && !local) {
            throw new ConfigException(ACCESS_TEAM_DOMAIN + " and " + ACCESS_CERTS_URL + " must be https addresses.");
        }
        return uri;
    }

    private static InetAddress parseBindAddress(String raw, boolean signIn) {
        String host = raw.strip();
        InetAddress address;
        if ("localhost".equalsIgnoreCase(host)) {
            address = InetAddress.getLoopbackAddress();
        } else {
            address = HostAddresses.literal(host).orElseThrow(() -> new ConfigException(HTTP_HOST
                    + " must be an IP address (or localhost); a host name is not looked up."));
        }
        if (!HostAddresses.isPrivateOrLoopback(address) && !(signIn && address.isAnyLocalAddress())) {
            throw new ConfigException(HTTP_HOST + " must be a loopback or private-network address. A wildcard or "
                    + "public address is refused: without a sign-in the HTTP transport must not be exposed "
                    + "to the internet. Only " + AUTH + "=cloudflare-access may listen on every address.");
        }
        return address;
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            throw new ConfigException(name + " is not set.");
        }
        return value;
    }

    private static String valueOrDefault(Map<String, String> env, String name, String fallback) {
        String value = env.get(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static boolean bool(Map<String, String> env, String name, boolean fallback) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new ConfigException(name + " must be 'true' or 'false'.");
        };
    }

    private static int integer(Map<String, String> env, String name, int fallback, int min, int max) {
        String value = env.get(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value.strip());
            if (parsed < min || parsed > max) {
                throw new ConfigException(name + " must be between " + min + " and " + max + ".");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new ConfigException(name + " must be a whole number.");
        }
    }
}
