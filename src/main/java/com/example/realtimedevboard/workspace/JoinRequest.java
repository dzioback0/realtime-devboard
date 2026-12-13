package com.example.realtimedevboard.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;

/**
 * "Guest Tom wants to join alice workspace": created by an anonymous visitor with the workspace's invite code,
 * decided by an owner. The visitor proves it is their request with a random token; only its hash is stored.
 */
@Entity
@Table(name = "join_request")
public class JoinRequest {

    static final Duration LIFETIME = Duration.ofMinutes(5);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private Workspace workspace;

    @Column(nullable = false, length = 40)
    private String guestName;

    @Column(nullable = false, length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private JoinRequestStatus status = JoinRequestStatus.PENDING;

    @Column(nullable = false)
    private Instant createdAt;

    /** Board the guest lands on (from the invite link), if it belongs to the workspace. */
    private Long boardId;

    /** The guest account, created when an owner approves. */
    @ManyToOne(fetch = FetchType.LAZY)
    private AppUser guest;

    protected JoinRequest() {
    }

    JoinRequest(Workspace workspace, String guestName, String tokenHash, Long boardId, Instant createdAt) {
        this.workspace = workspace;
        this.guestName = guestName;
        this.tokenHash = tokenHash;
        this.boardId = boardId;
        this.createdAt = createdAt;
    }

    /** PENDING turns into EXPIRED by time alone, without a background job. */
    JoinRequestStatus statusAt(Instant now) {
        if (status == JoinRequestStatus.PENDING && now.isAfter(expiresAt())) {
            return JoinRequestStatus.EXPIRED;
        }
        return status;
    }

    Instant expiresAt() {
        return createdAt.plus(LIFETIME);
    }

    boolean ownedBy(String token) {
        return Secrets.sameHash(tokenHash, token);
    }

    void approve(AppUser guestAccount) {
        this.status = JoinRequestStatus.APPROVED;
        this.guest = guestAccount;
    }

    void changeStatus(JoinRequestStatus status) {
        this.status = status;
    }

    Long getId() {
        return id;
    }

    Workspace getWorkspace() {
        return workspace;
    }

    String getGuestName() {
        return guestName;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Long getBoardId() {
        return boardId;
    }

    AppUser getGuest() {
        return guest;
    }
}
