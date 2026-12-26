package com.thanhdatpb.listingguard.api.console;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ConditionalOnProperty(prefix = "listing-guard.console", name = "enabled", havingValue = "true")
@org.springframework.context.annotation.Conditional(ConsoleMagicLinkModeCondition.class)
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication(
        type = org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type.SERVLET)
public class MagicLinkService {

    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(15);
    private static final Duration TOKEN_RETENTION = Duration.ofDays(1);
    /** The pause the sign-in page asks for between two links; the limits of the window are what is enforced. */
    private static final Duration RESEND_PAUSE = Duration.ofSeconds(60);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** ADR-103: shorter is refused; BCrypt reads no more than 72 bytes, so longer is refused rather than cut. */
    static final int MIN_PASSWORD_LENGTH = 10;
    static final int MAX_PASSWORD_BYTES = 72;

    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    /** Compared when there is no account or no password, so that the answer takes the same time. */
    private final String noPassword = passwords.encode(newToken());

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ConsoleAccountRepository accounts;
    private final ConsoleProperties properties;
    private final MagicLinkDelivery delivery;
    private final Clock clock;

    public MagicLinkService(JdbcTemplate jdbc, TransactionTemplate transactions, ConsoleAccountRepository accounts,
                            ConsoleProperties properties, MagicLinkDelivery delivery, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.accounts = accounts;
        this.properties = properties;
        this.delivery = delivery;
        this.clock = clock;
    }

    /**
     * What the page may say about a request for a link. It comes from the rate limits alone, never from the accounts, so it reads the same
     * whether or not the address has one.
     *
     * @param sent               whether a link was issued; false once a limit of the window is used up
     * @param resendAfterSeconds how long the page asks the person to wait before asking again
     * @param limitReached       whether nothing more is issued before the window ends
     */
    public record LinkRequest(boolean sent, long resendAfterSeconds, boolean limitReached) {
    }

    private record Issued(String token, LinkRequest answer) {
    }

    public LinkRequest requestSignIn(String submittedEmail, String remoteAddress) {
        String email = normalizeEmail(submittedEmail);
        Issued issued = transactions.execute(status -> {
            Instant now = clock.instant();
            Instant windowStart = windowStart(now, properties.rateWindow());
            long windowLeft = Math.max(1, Duration.between(now, windowStart.plus(properties.rateWindow())).toSeconds());
            jdbc.update("DELETE FROM login_token WHERE created_at < ?", Timestamp.from(now.minus(TOKEN_RETENTION)));
            jdbc.update("DELETE FROM console_login_rate_limit WHERE window_start < ?",
                    Timestamp.from(windowStart.minus(properties.rateWindow().multipliedBy(2))));
            Integer byEmail = incrementRateLimit("EMAIL", sha256Hex(email), windowStart, properties.emailLimit());
            Integer byAddress = byEmail == null ? null
                    : incrementRateLimit("IP", sha256Hex(remoteAddress), windowStart, properties.ipLimit());
            if (byAddress == null) {
                status.setRollbackOnly();
                return new Issued(null, new LinkRequest(false, windowLeft, true));
            }

            // ADR-108: a link is issued only to an account that exists. The answer below comes from the limits alone, so it reads the same
            // for an address that has no account.
            String token = null;
            if (accountExists(email)) {
                token = newToken();
                jdbc.update("INSERT INTO login_token (token_hash, email, created_at, expires_at) VALUES (?, ?, ?, ?)",
                        sha256Hex(token), email, Timestamp.from(now), Timestamp.from(now.plus(TOKEN_LIFETIME)));
            }
            boolean last = byEmail >= properties.emailLimit() || byAddress >= properties.ipLimit();
            return new Issued(token, new LinkRequest(true, last ? windowLeft : RESEND_PAUSE.toSeconds(), last));
        });
        if (issued.token() != null) {
            delivery.send(email, buildLink(issued.token()));
        }
        return issued.answer();
    }

    private boolean accountExists(String email) {
        return !jdbc.queryForList("SELECT 1 FROM account WHERE email = ?", Integer.class, email).isEmpty();
    }

    /** A sign-in by password: the user, or why not. {@code limited} comes from the attempts alone, never from the accounts. */
    public record Attempt(Optional<ConsoleUser> user, boolean limited) {
    }

    /**
     * Only failures stay counted: the attempt is counted before the password is read, so that requests side by side cannot pass the limit,
     * and a right one gives its count back.
     */
    public Attempt signIn(String submittedEmail, String password, String remoteAddress) {
        String email = normalizeEmail(submittedEmail);
        String emailKey = sha256Hex("password:" + email);
        String addressKey = sha256Hex("password:" + remoteAddress);
        Instant windowStart = windowStart(clock.instant(), properties.rateWindow());
        boolean allowed = Boolean.TRUE.equals(transactions.execute(status -> {
            if (incrementRateLimit("EMAIL", emailKey, windowStart, properties.emailLimit()) == null
                    || incrementRateLimit("IP", addressKey, windowStart, properties.ipLimit()) == null) {
                status.setRollbackOnly();
                return false;
            }
            return true;
        }));
        if (!allowed) {
            return new Attempt(Optional.empty(), true);
        }
        Optional<ConsoleAccount> account = accounts.findByEmail(email);
        String hash = account.map(ConsoleAccount::getPasswordHash).orElse(null);
        boolean matches = fits(password) && passwords.matches(password, hash == null ? noPassword : hash);
        if (!matches || hash == null) {
            return new Attempt(Optional.empty(), false);
        }
        jdbc.update("DELETE FROM console_login_rate_limit WHERE scope = 'EMAIL' AND key_hash = ?", emailKey);
        jdbc.update("UPDATE console_login_rate_limit SET attempts = attempts - 1 "
                + "WHERE scope = 'IP' AND key_hash = ? AND window_start = ? AND attempts > 1", addressKey, Timestamp.from(windowStart));
        return new Attempt(account.map(found -> new ConsoleUser(found.getEmail(), found.getClientId(), found.getSessionEpoch())), false);
    }

    static boolean acceptable(String password) {
        return password != null && password.length() >= MIN_PASSWORD_LENGTH && fits(password);
    }

    private static boolean fits(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES;
    }

    public boolean isValid(String token) {
        if (!validTokenShape(token)) {
            return false;
        }
        Integer found = jdbc.query("SELECT 1 FROM login_token t WHERE t.token_hash = ? AND t.consumed_at IS NULL AND t.expires_at > ? "
                        + "AND EXISTS (SELECT 1 FROM account a WHERE a.email = t.email)",
                rs -> rs.next() ? rs.getInt(1) : null, sha256Hex(token), Timestamp.from(clock.instant()));
        return found != null;
    }

    /**
     * Uses the link once: sets the password of its address, ends the other links of that address and, through the epoch of the account, every
     * other session of it. It never makes an account or a client (ADR-108): a link for an address that has none is refused.
     */
    public Optional<ConsoleUser> setPassword(String token, String password) {
        if (!validTokenShape(token) || !acceptable(password)) {
            return Optional.empty();
        }
        return Optional.ofNullable(transactions.execute(status -> {
            Instant now = clock.instant();
            String tokenHash = sha256Hex(token);
            // the lock of the address comes before any token row, so that two links of one address wait for each other and never deadlock
            String asked = jdbc.query("SELECT email FROM login_token WHERE token_hash = ?",
                    rs -> rs.next() ? rs.getString("email") : null, tokenHash);
            if (asked == null) {
                return null;
            }
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {
                rs.next();
                return null;
            }, "console-account:" + asked);
            String email = jdbc.query("UPDATE login_token SET consumed_at = ? "
                            + "WHERE token_hash = ? AND consumed_at IS NULL AND expires_at > ? RETURNING email",
                    rs -> rs.next() ? rs.getString("email") : null,
                    Timestamp.from(now), tokenHash, Timestamp.from(now));
            if (email == null) {
                return null;
            }

            ConsoleAccount account = accounts.findByEmail(email).orElse(null);
            if (account == null) {
                // the link was used up above; nothing is created for an address without an account
                jdbc.update("UPDATE login_token SET consumed_at = ? WHERE email = ? AND consumed_at IS NULL", Timestamp.from(now), email);
                return null;
            }
            account.setPasswordHash(passwords.encode(password));
            accounts.saveAndFlush(account);
            jdbc.update("UPDATE login_token SET consumed_at = ? WHERE email = ? AND consumed_at IS NULL", Timestamp.from(now), email);
            return new ConsoleUser(account.getEmail(), account.getClientId(), account.getSessionEpoch());
        }));
    }

    static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    /** The attempts of the window after this one, or null when the limit was already used up. */
    private Integer incrementRateLimit(String scope, String keyHash, Instant windowStart, int limit) {
        return jdbc.query("""
                INSERT INTO console_login_rate_limit (scope, key_hash, window_start, attempts)
                VALUES (?, ?, ?, 1)
                ON CONFLICT (scope, key_hash, window_start) DO UPDATE
                SET attempts = console_login_rate_limit.attempts + 1
                WHERE console_login_rate_limit.attempts < ?
                RETURNING attempts
                """, rs -> rs.next() ? rs.getInt(1) : null, scope, keyHash, Timestamp.from(windowStart), limit);
    }

    private String buildLink(String token) {
        String base = properties.baseUrl().strip();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/login/verify?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
    }

    private static Instant windowStart(Instant now, Duration window) {
        long seconds = window.toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), seconds) * seconds);
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean validTokenShape(String token) {
        return token != null && token.length() == 43 && token.matches("[A-Za-z0-9_-]{43}");
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }
}
