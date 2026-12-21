package com.thanhdatpb.listingguard.api.console;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "account")
public class ConsoleAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 254)
    private String email;

    @Column(name = "display_name", length = 120)
    private String displayName;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    /** ADR-031: only an ADMIN changes the client's shared settings from the console. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ConsoleRole role = ConsoleRole.MEMBER;

    /** BCrypt, or null until a password is set (ADR-103). */
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** ADR-108: raised each time the password is set; a session signed in under an older value is signed out. */
    @Column(name = "session_epoch", nullable = false)
    private int sessionEpoch;

    protected ConsoleAccount() {
    }

    public ConsoleAccount(String email, UUID clientId) {
        this(email, clientId, ConsoleRole.MEMBER);
    }

    public ConsoleAccount(String email, UUID clientId, ConsoleRole role) {
        this.email = email;
        this.clientId = clientId;
        this.role = role;
    }

    public ConsoleRole getRole() {
        return role;
    }

    public void setRole(ConsoleRole role) {
        this.role = role;
    }

    public int getSessionEpoch() {
        return sessionEpoch;
    }

    String getPasswordHash() {
        return passwordHash;
    }

    /** Sets the password and, with it, ends every session that signed in before. */
    void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
        this.sessionEpoch++;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public UUID getClientId() {
        return clientId;
    }
}
