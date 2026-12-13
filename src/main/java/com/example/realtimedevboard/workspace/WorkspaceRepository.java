package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Darbo erdvės ieškomos per {@link MembershipRepository} arba pagal slaptą kvietimo kodą. */
public interface WorkspaceRepository extends JpaRepository<Workspace, Long> {

    Optional<Workspace> findByInviteCode(String inviteCode);
}
