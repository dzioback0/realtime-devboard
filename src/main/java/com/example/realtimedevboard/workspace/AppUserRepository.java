package com.example.realtimedevboard.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByUsername(String username);

    /** "Alice" and "alice" would look like the same person on a board, so names are unique ignoring case. */
    boolean existsByUsernameIgnoreCase(String username);
}
