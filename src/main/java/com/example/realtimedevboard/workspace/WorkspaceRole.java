package com.example.realtimedevboard.workspace;

import java.util.EnumSet;
import java.util.Set;

import static com.example.realtimedevboard.workspace.Permission.EDIT;
import static com.example.realtimedevboard.workspace.Permission.VIEW;

/**
 * Naudotojo rolė vienoje darbo erdvėje (tas pats žmogus vienoje komandoje gali būti OWNER, kitoje GUEST).
 * Dvi rolės specialiai: savininkas valdo komandą, svečias laikinai įleidžiamas su kvietimo kodu.
 * Teisių lentelė yra tik čia, todėl naują rolę ar teisę pridėti yra viena eilutė, o ne if'ai po visą kodą.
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
