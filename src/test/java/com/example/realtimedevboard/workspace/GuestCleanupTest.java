package com.example.realtimedevboard.workspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A guest is removed once their session is gone; a guest with a live session, or a fresh one, stays. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT) // same context as the API tests
@ActiveProfiles("test")
class GuestCleanupTest {

    @Autowired
    GuestCleanup cleanup;
    @Autowired
    WorkspaceRepository workspaces;
    @Autowired
    AppUserRepository users;
    @Autowired
    MembershipRepository memberships;
    @Autowired
    JoinRequestRepository requests;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void guestWithoutSessionIsRemovedButNotOneWithASessionOrAFreshOne() {
        Workspace team = workspaces.save(new Workspace("Cleanup team"));
        Instant longAgo = Instant.now().minus(Duration.ofHours(2));
        AppUser gone = approvedGuest(team, "Gone (guest)", longAgo);
        AppUser active = approvedGuest(team, "Active (guest)", longAgo);
        AppUser fresh = approvedGuest(team, "Fresh (guest)", Instant.now());
        liveSessionOf(active.getUsername());
        JoinRequest declined = new JoinRequest(team, "Nope", Secrets.sha256(Secrets.token()), null, longAgo);
        declined.changeStatus(JoinRequestStatus.DECLINED);
        requests.save(declined);

        assertThat(cleanup.removeGuestsWithoutSession()).isEqualTo(1);

        assertThat(users.existsById(gone.getId())).isFalse();
        assertThat(users.existsById(active.getId())).isTrue();
        assertThat(users.existsById(fresh.getId())).isTrue();
        assertThat(memberships.findByWorkspace_IdAndUser_Username(team.getId(), gone.getUsername())).isEmpty();
        assertThat(memberships.findByWorkspace_IdAndUser_Username(team.getId(), active.getUsername())).isPresent();
        assertThat(requests.existsById(declined.getId())).isFalse();
    }

    private AppUser approvedGuest(Workspace team, String username, Instant requestedAt) {
        AppUser guest = users.save(new AppUser(username, "{noop}unused"));
        memberships.save(new Membership(team, guest, WorkspaceRole.GUEST));
        JoinRequest request = new JoinRequest(team, username, Secrets.sha256(Secrets.token()), null, requestedAt);
        request.approve(guest);
        requests.save(request);
        return guest;
    }

    /** What Spring Session JDBC stores for a logged-in user (only the columns the cleanup looks at matter). */
    private void liveSessionOf(String username) {
        long now = System.currentTimeMillis();
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO SPRING_SESSION (PRIMARY_ID, SESSION_ID, CREATION_TIME, LAST_ACCESS_TIME, "
                        + "MAX_INACTIVE_INTERVAL, EXPIRY_TIME, PRINCIPAL_NAME) VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, UUID.randomUUID().toString(), now, now, 1800, now + 1_800_000, username);
    }
}
