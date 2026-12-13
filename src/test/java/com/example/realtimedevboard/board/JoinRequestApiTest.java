package com.example.realtimedevboard.board;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Join as a guest: a visitor without an account asks with the workspace's invite code, an owner decides,
 * and an approved visitor is logged in as a GUEST of that workspace only.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class JoinRequestApiTest {

    static final String PASSWORD = BoardApiTest.PASSWORD;
    static final String TOKEN_HEADER = "X-Join-Token";
    static final Pattern INVITE_CODE = Pattern.compile("\"inviteCode\":\"([^\"]+)\"");
    static final Pattern ID = Pattern.compile("\"id\":(\\d+)");
    static final Pattern TOKEN = Pattern.compile("\"token\":\"([^\"]+)\"");

    @LocalServerPort
    int port;
    @Autowired
    BoardRepository boards;
    @Autowired
    BoardElementRepository elements;

    long alphaBoard;
    long alphaWorkspace;
    long alphaCode;
    long betaBoard;

    @BeforeEach
    void ids() {
        alphaBoard = boards.findAll().stream().filter(b -> b.getName().equals("Alpha board")).findFirst().orElseThrow().getId();
        betaBoard = boards.findAll().stream().filter(b -> b.getName().equals("Beta secret board")).findFirst().orElseThrow().getId();
        alphaWorkspace = boards.findAccessible(alphaBoard, "alice").orElseThrow().getWorkspace().getId();
        alphaCode = elements.findByBoardIdOrderById(alphaBoard).stream().filter(e -> e.getType() == ElementType.CODE)
                .findFirst().orElseThrow().getId();
    }

    @Test
    void ownerApprovesAndTheGuestBecomesAGuestOfThatWorkspaceOnly() throws Exception {
        TestSession alice = TestSession.login(port, "alice", PASSWORD);
        String code = inviteCode(alice, alphaBoard);
        // only the owner is given the code
        assertThat(TestSession.login(port, "adam", PASSWORD).send("GET", "/api/boards/" + alphaBoard, null).body())
                .contains("\"inviteCode\":null");

        TestSession tom = visitor();
        // pasted with spaces and capital letters, as people do
        HttpResponse<String> created = ask(tom, "Tom", " " + code.toUpperCase() + " ", alphaBoard);
        assertThat(created.statusCode()).isEqualTo(201);
        String request = "/api/join-requests/" + find(ID, created.body());
        String token = find(TOKEN, created.body());

        assertThat(tom.send("GET", request, null, TOKEN_HEADER, token).body()).contains("PENDING");
        assertThat(tom.send("GET", request, null, TOKEN_HEADER, "someone-else").statusCode()).isEqualTo(404);
        assertThat(tom.send("POST", request + "/claim", null, TOKEN_HEADER, token).statusCode()).isEqualTo(409);
        assertThat(alice.send("GET", "/api/workspaces/" + alphaWorkspace + "/join-requests", null).body()).contains("Tom");

        assertThat(TestSession.login(port, "adam", PASSWORD).send("POST", request + "/approve", null).statusCode()).isEqualTo(403);
        assertThat(TestSession.login(port, "bob", PASSWORD).send("POST", request + "/approve", null).statusCode()).isEqualTo(404);
        assertThat(alice.send("POST", request + "/approve", null).statusCode()).isEqualTo(200);
        assertThat(alice.send("POST", request + "/approve", null).statusCode()).isEqualTo(409);

        assertThat(tom.send("GET", request, null, TOKEN_HEADER, token).body()).contains("APPROVED");
        HttpResponse<String> claimed = tom.send("POST", request + "/claim", null, TOKEN_HEADER, token);
        assertThat(claimed.statusCode()).isEqualTo(200);
        assertThat(claimed.body()).contains("\"boardId\":" + alphaBoard);

        assertThat(tom.send("GET", "/api/me", null).body()).contains("Tom (guest)");
        assertThat(tom.send("GET", "/api/workspaces", null).body()).contains("Team Alpha", "\"role\":\"GUEST\"")
                .doesNotContain("Team Beta");
        assertThat(tom.send("POST", "/api/boards/" + alphaBoard + "/elements/" + alphaCode + "/run", null).statusCode())
                .isEqualTo(403);
        assertThat(tom.send("POST", request + "/claim", null, TOKEN_HEADER, token).statusCode()).isEqualTo(409);
    }

    @Test
    void declinedCancelledUnknownAndTooManyRequests() throws Exception {
        TestSession bob = TestSession.login(port, "bob", PASSWORD);
        String code = inviteCode(bob, betaBoard);
        TestSession visitor = visitor();

        assertThat(ask(visitor, "Zed", "nope-nope", null).statusCode()).isEqualTo(404);
        assertThat(ask(visitor, "alice", code, null).statusCode()).isEqualTo(409); // a registered user's name
        assertThat(ask(visitor, "x", code, null).statusCode()).isEqualTo(400);

        HttpResponse<String> dora = ask(visitor, "Dora", code, null);
        String doraRequest = "/api/join-requests/" + find(ID, dora.body());
        assertThat(bob.send("POST", doraRequest + "/decline", null).statusCode()).isEqualTo(200);
        assertThat(visitor.send("GET", doraRequest, null, TOKEN_HEADER, find(TOKEN, dora.body())).body()).contains("DECLINED");

        HttpResponse<String> carl = ask(visitor, "Carl", code, null);
        String carlRequest = "/api/join-requests/" + find(ID, carl.body());
        assertThat(visitor.send("DELETE", carlRequest, null, TOKEN_HEADER, find(TOKEN, carl.body())).statusCode()).isEqualTo(204);
        assertThat(visitor.send("GET", carlRequest, null, TOKEN_HEADER, find(TOKEN, carl.body())).body()).contains("CANCELLED");
        assertThat(bob.send("POST", carlRequest + "/approve", null).statusCode()).isEqualTo(409);

        for (int i = 1; i <= 5; i++) {
            assertThat(ask(visitor, "Spam " + i, code, null).statusCode()).isEqualTo(201);
        }
        assertThat(ask(visitor, "Spam 6", code, null).statusCode()).isEqualTo(429);
    }

    @Test
    void onlyTheOwnerReplacesTheInviteCodeAndTheOldOneStopsWorking() throws Exception {
        TestSession alice = TestSession.login(port, "alice", PASSWORD);
        String old = inviteCode(alice, alphaBoard);
        String replace = "/api/workspaces/" + alphaWorkspace + "/invite-code";

        assertThat(TestSession.login(port, "adam", PASSWORD).send("POST", replace, null).statusCode()).isEqualTo(403);
        assertThat(alice.send("POST", replace, null).statusCode()).isEqualTo(200);
        assertThat(inviteCode(alice, alphaBoard)).isNotEqualTo(old);
        assertThat(ask(visitor(), "Nina", old, null).statusCode()).isEqualTo(404);
    }

    private String inviteCode(TestSession owner, long boardId) throws Exception {
        return find(INVITE_CODE, owner.send("GET", "/api/boards/" + boardId, null).body());
    }

    /** A visitor without an account opens /join first (that issues the CSRF cookie), like the browser does. */
    private TestSession visitor() throws Exception {
        TestSession visitor = TestSession.anonymous(port);
        visitor.send("GET", "/join", null);
        return visitor;
    }

    private static HttpResponse<String> ask(TestSession visitor, String name, String code, Long boardId) throws Exception {
        String board = boardId == null ? "" : ",\"boardId\":" + boardId;
        return visitor.send("POST", "/api/join-requests", "{\"name\":\"" + name + "\",\"code\":\"" + code + "\"" + board + "}");
    }

    private static String find(Pattern pattern, String body) {
        Matcher m = pattern.matcher(body);
        assertThat(m.find()).as(body).isTrue();
        return m.group(1);
    }
}
