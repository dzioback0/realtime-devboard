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

    /** Demo plan switch: there is no payment integration, the owner simply picks the plan. */
    public void changePlan(Plan plan) {
        this.plan = plan;
    }
}
