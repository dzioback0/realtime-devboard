package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByUsername(String username);

    /** „Alice“ ir „alice“ lentoje atrodytų kaip tas pats žmogus, todėl vardai unikalūs nepaisant raidžių dydžio. */
    boolean existsByUsernameIgnoreCase(String username);
}
