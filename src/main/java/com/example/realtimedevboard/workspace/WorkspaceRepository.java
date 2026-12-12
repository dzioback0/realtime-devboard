package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

/** Workspaces are looked up through {@link MembershipRepository}, never by id alone. */
public interface WorkspaceRepository extends JpaRepository<Workspace, Long> {
}
