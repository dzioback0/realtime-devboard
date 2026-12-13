package com.example.realtimedevboard.workspace;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class JoinRequestTest {

    private final Instant created = Instant.parse("2026-12-14T15:00:00Z");
    private final JoinRequest request = new JoinRequest(new Workspace("Team"), "Tom", Secrets.sha256("token"), null, created);

    @Test
    void pendingRequestExpiresAfterFiveMinutesWithoutAnyJob() {
        assertThat(request.statusAt(created.plusSeconds(299))).isEqualTo(JoinRequestStatus.PENDING);
        assertThat(request.statusAt(created.plusSeconds(301))).isEqualTo(JoinRequestStatus.EXPIRED);
    }

    @Test
    void decidedRequestDoesNotExpireAndOnlyTheRightTokenOwnsIt() {
        request.changeStatus(JoinRequestStatus.DECLINED);
        assertThat(request.statusAt(created.plusSeconds(3600))).isEqualTo(JoinRequestStatus.DECLINED);
        assertThat(request.ownedBy("token")).isTrue();
        assertThat(request.ownedBy("other")).isFalse();
        assertThat(request.ownedBy(null)).isFalse();
    }
}
