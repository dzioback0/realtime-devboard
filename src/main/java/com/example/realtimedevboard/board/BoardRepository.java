package com.example.realtimedevboard.board;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BoardRepository extends JpaRepository<Board, Long> {

    List<Board> findByWorkspaceIdOrderById(Long workspaceId);

    /** The only way boards are loaded for a user: the membership check is part of the query. */
    @Query("""
            select b from Board b
            where b.id = :id and exists (
                select m from Membership m where m.workspace = b.workspace and m.user.username = :username)""")
    Optional<Board> findAccessible(@Param("id") Long id, @Param("username") String username);
}
