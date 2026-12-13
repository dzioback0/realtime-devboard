package com.example.realtimedevboard.board;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BoardRepository extends JpaRepository<Board, Long> {

    List<Board> findByWorkspaceIdOrderById(Long workspaceId);

    /** Vienintelis būdas naudotojui įkelti lentas: narystės patikra (o svečiui ir lentos
     * matomumas) yra pačioje užklausoje, todėl paslėpta lenta atrodo lygiai kaip svetima (404). */
    @Query("""
            select b from Board b
            where b.id = :id and exists (
                select m from Membership m where m.workspace = b.workspace and m.user.username = :username
                and (b.guestVisible = true
                     or m.role <> com.example.realtimedevboard.workspace.WorkspaceRole.GUEST))""")
    Optional<Board> findAccessible(@Param("id") Long id, @Param("username") String username);
}
