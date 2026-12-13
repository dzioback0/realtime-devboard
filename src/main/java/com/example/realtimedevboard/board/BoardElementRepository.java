package com.example.realtimedevboard.board;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BoardElementRepository extends JpaRepository<BoardElement, Long> {

    List<BoardElement> findByBoardIdOrderById(Long boardId);

    Optional<BoardElement> findByIdAndBoardId(Long id, Long boardId);

    /** The highest layer on the board; 0 for an empty board. */
    @Query("select coalesce(max(e.z), 0) from BoardElement e where e.board.id = :boardId")
    int topLayer(@Param("boardId") Long boardId);
}
