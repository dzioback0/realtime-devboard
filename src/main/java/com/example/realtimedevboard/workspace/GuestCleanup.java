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
 * Svečias gyvuoja tiek, kiek jo sesija. Sesija baigiasi po 30 min. be užklausų (arba atsijungus), ir
 * Spring Session ją pašalina; tada ši užduotis ištrina svečio paskyrą, narystę ir prisijungimo užklausą.
 * Ką svečias nupiešė lentoje, lieka: elementai nepriklauso jų autoriui.
 */
@Component
class GuestCleanup {

    private static final Logger log = LoggerFactory.getLogger(GuestCleanup.class);

    /** Priimtas svečias turi tiek laiko atsiimti užklausą (prisijungti); vėliau leidimas nebegalioja. */
    static final Duration GRACE = JoinRequest.LIFETIME.plusMinutes(5);
    /** Atmestos, atšauktos ir pasibaigusios užklausos kurį laiką laikomos savininkui, paskui ištrinamos. */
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

    /** @return kiek svečių paskyrų ištrinta */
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

    /** Spring Session JDBC prisijungusio naudotojo vardą laiko PRINCIPAL_NAME; EXPIRY_TIME yra milisekundės nuo epochos. */
    private boolean hasLiveSession(String username, Instant now) {
        Integer live = jdbc.queryForObject(
                "SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ? AND EXPIRY_TIME > ?",
                Integer.class, username, now.toEpochMilli());
        return live != null && live > 0;
    }
}
