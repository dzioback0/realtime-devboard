package com.example.realtimedevboard.workspace;

import java.util.EnumSet;
import java.util.Set;

import static com.example.realtimedevboard.workspace.Permission.EDIT;
import static com.example.realtimedevboard.workspace.Permission.MANAGE_BOARDS;
import static com.example.realtimedevboard.workspace.Permission.RUN;
import static com.example.realtimedevboard.workspace.Permission.VIEW;

/**
 * A user's role in one workspace (the same person can be OWNER in one team and GUEST in another).
 * The permission table lives here only, so adding a role or a permission is one line, not ifs across the code.
 */
public enum WorkspaceRole {
    OWNER(EnumSet.allOf(Permission.class)),
    MEMBER(EnumSet.of(VIEW, EDIT, RUN, MANAGE_BOARDS)),
    GUEST(EnumSet.of(VIEW, EDIT));

    private final Set<Permission> permissions;

    WorkspaceRole(Set<Permission> permissions) {
        this.permissions = permissions;
    }

    public boolean allows(Permission permission) {
        return permissions.contains(permission);
    }
}
