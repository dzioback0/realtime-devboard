package com.example.realtimedevboard.workspace;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface JoinRequestRepository extends JpaRepository<JoinRequest, Long> {

    /** Eilutės užraktas: jei du savininkai paspaudžia tuo pačiu metu, jų veiksmai vykdomi vienas po kito ir laimi pirmas sprendimas. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from JoinRequest r where r.id = :id")
    Optional<JoinRequest> findForUpdate(@Param("id") Long id);

    @Query("""
            select r from JoinRequest r
            where r.workspace.id = :workspaceId and r.status = :pending and r.createdAt > :since
            order by r.id""")
    List<JoinRequest> findWaiting(@Param("workspaceId") Long workspaceId, @Param("pending") JoinRequestStatus pending,
                                  @Param("since") Instant since);
    /** Užklausos, kurios sukūrė svečio paskyrą pakankamai seniai (GuestCleanup tikrina, ar jos sesija dar gyva). */
    @Query("select r from JoinRequest r join fetch r.guest where r.createdAt < :before")
    List<JoinRequest> findWithGuestCreatedBefore(@Param("before") Instant before);

    @Modifying
    @Query("delete from JoinRequest r where r.guest is null and r.createdAt < :before")
    int deleteUnusedCreatedBefore(@Param("before") Instant before);
}
