package com.example.realtimedevboard.workspace;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Visa rolių lentelė vienoje vietoje: rolė x teisė -> leidžiama. */
class WorkspaceRoleTest {

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "OWNER,  VIEW,             true",
            "OWNER,  EDIT,             true",
            "OWNER,  RUN,              true",
            "OWNER,  MANAGE_BOARDS,    true",
            "OWNER,  MANAGE_WORKSPACE, true",
            "GUEST,  VIEW,             true",
            "GUEST,  EDIT,             true",
            "GUEST,  RUN,              false",
            "GUEST,  MANAGE_BOARDS,    false",
            "GUEST,  MANAGE_WORKSPACE, false"
    })
    void roleGrantsExactlyItsPermissions(WorkspaceRole role, Permission permission, boolean allowed) {
        assertThat(role.allows(permission)).isEqualTo(allowed);
    }
}
