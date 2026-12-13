package com.example.realtimedevboard.workspace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * A guest lives as long as their session. Sessions end after 30 minutes without requests (or on log out) and
 * Spring Session removes them; this job then removes the guest's account, membership and join request.
 * What the guest drew on the board stays: elements do not belong to their author.
 */
@Component
class GuestCleanup {

    private static final Logger log = LoggerFactory.getLogger(GuestCleanup.class);

    /** An approved guest has this long to claim the request (log in); after that the approval is void. */
    static final Duration GRACE = JoinRequest.LIFETIME.plusMinutes(5);
    /** Declined, cancelled and expired requests are kept a while for the owner, then removed. */
    static final Duration KEEP_UNUSED = Duration.ofHours(1);

    private final JoinRequestRepository requests;
    private final MembershipRepository memberships;
    private final AppUserRepository users;
    private final JdbcTemplate jdbc;
    private final Clock clock = Clock.systemUTC();

    GuestCleanup(JoinRequestRepository requests, MembershipRepository memberships, AppUserRepository users,
                 JdbcTemplate jdbc) {
        this.requests = requests;
        this.memberships = memberships;
        this.users = users;
        this.jdbc = jdbc;
    }

    @Scheduled(initialDelayString = "${devboard.guests.cleanup-interval-ms:60000}",
            fixedDelayString = "${devboard.guests.cleanup-interval-ms:60000}")
    @Transactional
    public void scheduled() {
        int removed = removeGuestsWithoutSession();
        if (removed > 0) {
            log.info("Removed {} guest account(s) whose session had ended", removed);
        }
    }

    /** @return how many guest accounts were removed */
    @Transactional
    public int removeGuestsWithoutSession() {
        Instant now = clock.instant();
        int removed = 0;
        for (JoinRequest request : requests.findWithGuestCreatedBefore(now.minus(GRACE))) {
            AppUser guest = request.getGuest();
            if (hasLiveSession(guest.getUsername(), now)) {
                continue;
            }
            requests.delete(request);
            memberships.deleteByUser(guest);
            users.delete(guest);
            removed++;
        }
        requests.deleteUnusedCreatedBefore(now.minus(KEEP_UNUSED));
        return removed;
    }

    /** Spring Session JDBC keeps the logged-in user's name in PRINCIPAL_NAME; EXPIRY_TIME is epoch milliseconds. */
    private boolean hasLiveSession(String username, Instant now) {
        Integer live = jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ? AND EXPIRY_TIME > ?",
                Integer.class, username, now.toEpochMilli());
        return live != null && live > 0;
    }
}
