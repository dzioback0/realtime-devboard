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
import jakarta.persistence.UniqueConstraint;

/**
 * Naudotojo narystė darbo erdvėje su role. Pakeičia paprastą naudotojo ir darbo erdvės jungimo lentelę:
 * jungimo lentelėje negalima laikyti papildomo rolės stulpelio, todėl ryšys tapo atskira esybe.
 */
@Entity
@Table(name = "membership", uniqueConstraints = @UniqueConstraint(columnNames = {"workspace_id", "user_id"}))
public class Membership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private Workspace workspace;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private AppUser user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private WorkspaceRole role;

    protected Membership() {
    }

    public Membership(Workspace workspace, AppUser user, WorkspaceRole role) {
        this.workspace = workspace;
        this.user = user;
        this.role = role;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public WorkspaceRole getRole() {
        return role;
    }
}
