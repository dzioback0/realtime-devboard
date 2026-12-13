package com.example.realtimedevboard.board;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BoardRepository extends JpaRepository<Board, Long> {

    List<Board> findByWorkspaceIdOrderById(Long workspaceId);

    /** The only way boards are loaded for a user: the membership check (and, for a guest, the board's
     * visibility) is part of the query, so a hidden board looks exactly like a foreign one (404). */
    @Query("""
            select b from Board b
            where b.id = :id and exists (
                select m from Membership m where m.workspace = b.workspace and m.user.username = :username
                and (b.guestVisible = true
                     or m.role <> com.example.realtimedevboard.workspace.WorkspaceRole.GUEST))""")
    Optional<Board> findAccessible(@Param("id") Long id, @Param("username") String username);
}
