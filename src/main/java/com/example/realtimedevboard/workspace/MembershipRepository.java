package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MembershipRepository extends JpaRepository<Membership, Long> {

    /** The user's workspaces with the user's role in each; the workspace is fetched in the same query. */
    @Query("select m from Membership m join fetch m.workspace where m.user.username = :username order by m.workspace.id")
    List<Membership> findMine(@Param("username") String username);

    @Modifying
    @Query("delete from Membership m where m.user = :user")
    int deleteByUser(@Param("user") AppUser user);

    /** The workspace is fetched too: Run reads its plan outside a transaction. */
    @Query("select m from Membership m join fetch m.workspace where m.workspace.id = :workspaceId and m.user.username = :username")
    Optional<Membership> findByWorkspace_IdAndUser_Username(@Param("workspaceId") Long workspaceId, @Param("username") String username);
}
