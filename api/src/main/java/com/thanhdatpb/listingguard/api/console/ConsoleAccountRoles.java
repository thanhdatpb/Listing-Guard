package com.thanhdatpb.listingguard.api.console;

import com.thanhdatpb.listingguard.api.client.Client;
import com.thanhdatpb.listingguard.api.client.ClientRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The roles of console accounts (ADR-031). The role is read from the database at each request, never kept in the session, so a
 * change by the admin job takes effect on the next page. The audit line names the account id, the old and the new role, never an
 * email.
 */
@Component
public class ConsoleAccountRoles {

    private static final Logger log = LoggerFactory.getLogger(ConsoleAccountRoles.class);

    private final ConsoleAccountRepository accounts;
    private final ClientRepository clients;
    private final boolean ownersAllowed;

    public ConsoleAccountRoles(ConsoleAccountRepository accounts, ClientRepository clients) {
        this(accounts, clients, false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ConsoleAccountRoles(ConsoleAccountRepository accounts, ClientRepository clients,
                               @org.springframework.beans.factory.annotation.Value("${listing-guard.workspace.projects.enabled:false}") boolean ownersAllowed) {
        this.accounts = accounts;
        this.clients = clients;
        this.ownersAllowed = ownersAllowed;
    }

    /** Whether the role OWNER can be given (ADR-066): only while the projects are on; with the flag off the role does not exist for a job. */
    public boolean ownersAllowed() {
        return ownersAllowed;
    }

    /** The signed-in account, only while it still belongs to the client of its session. */
    public Optional<ConsoleAccount> account(ConsoleUser user) {
        // A page asks for the account several times (the menu, the permission of the page, the buttons): the first answer is kept for the rest of
        // the request, never longer, so the role is still read from the database at each request (ADR-031) and the page sends one statement for it.
        var request = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        String key = REQUEST_KEY + user.clientId() + ":" + user.email();
        if (request != null) {
            @SuppressWarnings("unchecked")
            Optional<ConsoleAccount> kept = (Optional<ConsoleAccount>) request.getAttribute(key, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
            if (kept != null) {
                return kept;
            }
        }
        Optional<ConsoleAccount> found = accounts.findByEmail(user.email()).filter(account -> account.getClientId().equals(user.clientId()));
        if (request != null) {
            request.setAttribute(key, found, org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
        }
        return found;
    }

    /** Revalidates the same session after a long-running action, bypassing its cached account. */
    public Optional<ConsoleAccount> refresh(ConsoleUser user) {
        var request = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (request != null) {
            request.removeAttribute(REQUEST_KEY + user.clientId() + ":" + user.email(),
                    org.springframework.web.context.request.RequestAttributes.SCOPE_REQUEST);
        }
        return account(user).filter(account -> account.getSessionEpoch() == user.sessionEpoch());
    }

    private static final String REQUEST_KEY = ConsoleAccountRoles.class.getName() + ".account:";

    /** Whether the signed-in account may change its client's shared settings. */
    public boolean isAdmin(ConsoleUser user) {
        return account(user).map(account -> account.getRole() == ConsoleRole.ADMIN).orElse(false);
    }

    /** The email of each account of the client, by account id, to show who changed something. */
    public Map<UUID, String> emails(UUID clientId) {
        Map<UUID, String> emails = new HashMap<>();
        accounts.findByClientIdOrderByEmail(clientId).forEach(account -> emails.put(account.getId(), account.getEmail()));
        return emails;
    }

    /** What to call the person of each account of the client, by account id: the name that was given (V82), or the e-mail address without one. */
    public Map<UUID, String> names(UUID clientId) {
        Map<UUID, String> names = new HashMap<>();
        accounts.findByClientIdOrderByEmail(clientId).forEach(account -> names.put(account.getId(),
                account.getDisplayName() == null || account.getDisplayName().isBlank() ? account.getEmail() : account.getDisplayName().strip()));
        return names;
    }

    /**
     * Sets the role of an account (the admin job).
     *
     * @return the previous role
     * @throws IllegalArgumentException if no account has this email
     */
    @Transactional
    public ConsoleRole setRole(String email, ConsoleRole role) {
        if (role == ConsoleRole.OWNER && !ownersAllowed) {
            throw new IllegalArgumentException("The role OWNER needs listing-guard.workspace.projects.enabled=true.");
        }
        ConsoleAccount account = accounts.findByEmail(MagicLinkService.normalizeEmail(email))
                .orElseThrow(() -> new IllegalArgumentException("No console account has this email."));
        ConsoleRole previous = account.getRole();
        if (previous != role) {
            account.setRole(role);
            accounts.saveAndFlush(account);
            log.info("Console account {} of client {}: role {} -> {} (admin job)", account.getId(), account.getClientId(),
                    previous, role);
        }
        return previous;
    }

    /**
     * The accounts of a client, by email (the admin job).
     *
     * @throws IllegalArgumentException if no client has this name
     */
    public List<ConsoleAccount> accounts(String clientName) {
        Client client = clients.findByName(clientName)
                .orElseThrow(() -> new IllegalArgumentException("No client named '" + clientName + "'."));
        return accounts.findByClientIdOrderByEmail(client.getId());
    }
}
