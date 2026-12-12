package com.example.realtimedevboard.workspace;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole role table in one place: role x permission -> allowed. */
class WorkspaceRoleTest {

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
            "OWNER,  VIEW,             true",
            "OWNER,  EDIT,             true",
            "OWNER,  RUN,              true",
            "OWNER,  MANAGE_BOARDS,    true",
            "OWNER,  MANAGE_WORKSPACE, true",
            "MEMBER, VIEW,             true",
            "MEMBER, EDIT,             true",
            "MEMBER, RUN,              true",
            "MEMBER, MANAGE_BOARDS,    true",
            "MEMBER, MANAGE_WORKSPACE, false",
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
