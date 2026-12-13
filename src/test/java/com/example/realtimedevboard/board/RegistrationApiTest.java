package com.example.realtimedevboard.board;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Vieša registracija: naujas naudotojas gauna savo FREE darbo erdvę kaip savininkas ir nieko iš kitų. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RegistrationApiTest {

    @LocalServerPort
    int port;

    /** Kaip naršyklė: pirma atidaro /register (tai išduoda XSRF-TOKEN slapuką), tada siunčia POST su žetonu. */
    private HttpResponse<String> register(String username, String password) throws Exception {
        TestSession anonymous = TestSession.anonymous(port);
        anonymous.send("GET", "/register", null);
        return anonymous.send("POST", "/api/register",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    @Test
    void newUserGetsOwnFreeWorkspaceAndCanLogIn() throws Exception {
        assertThat(register("dana", "dana-password").statusCode()).isEqualTo(201);

        String workspaces = TestSession.login(port, "dana", "dana-password").send("GET", "/api/workspaces", null).body();
        assertThat(workspaces).contains("dana workspace", "\"role\":\"OWNER\"", "\"plan\":\"FREE\"", "My first board")
                .doesNotContain("alice workspace", "bob workspace");
    }

    @Test
    void takenUsernameIsRejectedIgnoringCase() throws Exception {
        assertThat(register("alice", "another-password").statusCode()).isEqualTo(409);
        assertThat(register("ALICE", "another-password").statusCode()).isEqualTo(409);
    }

    @Test
    void invalidInputAndMissingCsrfAreRejected() throws Exception {
        assertThat(register("erik", "short").statusCode()).isEqualTo(400);
        assertThat(register("a b", "long-enough-password").statusCode()).isEqualTo(400);
        assertThat(register("erik", "x".repeat(73)).statusCode()).isEqualTo(400);
        // joks puslapis neatidarytas, todėl nėra CSRF žetono: kita svetainė negali kurti paskyrų lankytojo vardu
        assertThat(TestSession.anonymous(port).send("POST", "/api/register",
                "{\"username\":\"erik\",\"password\":\"long-enough-password\"}").statusCode()).isEqualTo(403);
    }
}
