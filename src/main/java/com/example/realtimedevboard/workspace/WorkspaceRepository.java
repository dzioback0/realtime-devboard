package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Workspaces are looked up through {@link MembershipRepository}, or by their secret invite code. */
public interface WorkspaceRepository extends JpaRepository<Workspace, Long> {

    Optional<Workspace> findByInviteCode(String inviteCode);
}
