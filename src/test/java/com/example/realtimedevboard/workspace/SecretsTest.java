package com.example.realtimedevboard.workspace;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretsTest {

    @Test
    void inviteCodesAreReadableAndRandom() {
        String code = Secrets.inviteCode();
        assertThat(code).matches("[a-hj-km-np-z2-9]{4}-[a-hj-km-np-z2-9]{4}");
        assertThat(Secrets.inviteCode()).isNotEqualTo(code);
        assertThat(Secrets.normalizeCode("  K7F2-X9QA ")).isEqualTo("k7f2-x9qa");
    }

    @Test
    void onlyTheHashOfATokenIsKeptAndItMatchesOnlyThatToken() {
        String token = Secrets.token();
        String hash = Secrets.sha256(token);
        assertThat(hash).hasSize(64).doesNotContain(token);
        assertThat(Secrets.sameHash(hash, token)).isTrue();
        assertThat(Secrets.sameHash(hash, token + "x")).isFalse();
    }
}
