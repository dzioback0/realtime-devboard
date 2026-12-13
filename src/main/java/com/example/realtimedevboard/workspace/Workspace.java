package com.example.realtimedevboard.workspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import org.hibernate.annotations.ColumnDefault;

/**
 * The tenant. Access to everything below it (boards, elements, runs) is decided by {@link Membership}:
 * whether you are a member, and with which {@link WorkspaceRole}. The {@link Plan} sets the workspace's own limits.
 */
@Entity
public class Workspace {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    @ColumnDefault("'FREE'")
    private Plan plan = Plan.FREE;

    /** Shared by the owner so a guest can ask to join (see JoinRequest). Random, so it cannot be guessed. */
    @Column(unique = true, length = 16)
    private String inviteCode = Secrets.inviteCode();

    /** Per-tenant setting: the owner may let guests run code (on the workspace's plan limits). */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean guestsMayRun;

    protected Workspace() {
    }

    public Workspace(String name) {
        this(name, Plan.FREE);
    }

    public Workspace(String name, Plan plan) {
        this.name = name;
        this.plan = plan;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Plan getPlan() {
        return plan;
    }

    public String getInviteCode() {
        return inviteCode;
    }

    /** The old code stops working at once (e.g. it was shared with the wrong people). */
    public void regenerateInviteCode() {
        this.inviteCode = Secrets.inviteCode();
    }

    public boolean isGuestsMayRun() {
        return guestsMayRun;
    }

    public void letGuestsRun(boolean allowed) {
        this.guestsMayRun = allowed;
    }

    /** The role's permissions plus what this workspace's settings add (today: guests may run code). */
    public boolean allows(WorkspaceRole role, Permission permission) {
        return role.allows(permission)
                || (role == WorkspaceRole.GUEST && permission == Permission.RUN && guestsMayRun);
    }

    /** Demo plan switch: there is no payment integration, the owner simply picks the plan. */
    public void changePlan(Plan plan) {
        this.plan = plan;
    }
}
