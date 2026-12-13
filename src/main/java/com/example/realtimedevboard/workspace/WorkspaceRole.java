package com.example.realtimedevboard.workspace;

import java.util.EnumSet;
import java.util.Set;

import static com.example.realtimedevboard.workspace.Permission.EDIT;
import static com.example.realtimedevboard.workspace.Permission.VIEW;

/**
 * A user's role in one workspace (the same person can be OWNER in one team and GUEST in another).
 * Two roles on purpose: the owner runs the team, a guest is let in with an invite code for a while.
 * The permission table lives here only, so adding a role or a permission is one line, not ifs across the code.
 */
public enum WorkspaceRole {
    OWNER(EnumSet.allOf(Permission.class)),
    GUEST(EnumSet.of(VIEW, EDIT));

    private final Set<Permission> permissions;

    WorkspaceRole(Set<Permission> permissions) {
        this.permissions = permissions;
    }

    public boolean allows(Permission permission) {
        return permissions.contains(permission);
    }
}
