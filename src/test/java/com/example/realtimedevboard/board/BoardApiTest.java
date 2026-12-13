package com.example.realtimedevboard.board;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Auth, tenant isolation (REST + WebSocket) and realtime sync against a real server with seeded demo data.
 * No Docker needed: run endpoints are only called for boards the caller must NOT access.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BoardApiTest {

    /** Demo password (application-test.properties sets the prefix "demopass"). */
    static String password(String username) {
        return "demopass" + username;
    }

    @LocalServerPort
    int port;
    @Autowired
    BoardRepository boards;
    @Autowired
    BoardElementRepository elements;
    @Autowired
    JdbcTemplate jdbc;

    long alphaBoard;
    long betaBoard;
    long betaElement;
    long betaWorkspace;
    long alphaWorkspace;
    long alphaCode;

    @BeforeEach
    void ids() {
        alphaBoard = boards.findAll().stream().filter(b -> b.getName().equals("Alpha board")).findFirst().orElseThrow().getId();
        Board beta = boards.findAll().stream().filter(b -> b.getName().equals("Beta secret board")).findFirst().orElseThrow();
        betaBoard = beta.getId();
        betaElement = elements.findByBoardIdOrderById(betaBoard).getFirst().getId();
        betaWorkspace = boards.findAccessible(betaBoard, "bob").orElseThrow().getWorkspace().getId();
        alphaWorkspace = boards.findAccessible(alphaBoard, "alice").orElseThrow().getWorkspace().getId();
        alphaCode = elements.findByBoardIdOrderById(alphaBoard).stream().filter(e -> e.getType() == ElementType.CODE)
                .findFirst().orElseThrow().getId();
    }

    @Test
    void anonymousApiCallsGet401AndHealthIsPublic() throws Exception {
        TestSession anon = TestSession.anonymous(port);
        assertThat(anon.send("GET", "/api/workspaces", null).statusCode()).isEqualTo(401);
        assertThat(anon.send("GET", "/api/health", null).body()).contains("UP");
        assertThatThrownBy(() -> TestSession.login(port, "alice", "wrong")).hasMessageContaining("Login failed");
    }

    // Layers: a new element starts on top; bringing an older one to the front puts it above it,
    // and everyone watching the board gets the new layer through the socket.
    @Test
    void grabbedElementComesToTheFrontForEveryone() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        TestSession carol = TestSession.demo(port, "carol");
        String elementsPath = "/api/boards/" + alphaBoard + "/elements";
        String text = "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50}";
        String first = alice.send("POST", elementsPath, text).body();
        String second = alice.send("POST", elementsPath, text).body();
        int firstZ = Integer.parseInt(first.replaceAll(".*\"z\":(\\d+).*", "$1"));
        int secondZ = Integer.parseInt(second.replaceAll(".*\"z\":(\\d+).*", "$1"));
        assertThat(secondZ).isGreaterThan(firstZ);

        TestSession.Socket carolSocket = carol.connect(alphaBoard, null);
        String firstId = first.replaceAll(".*?\"id\":(\\d+).*", "$1");
        var front = alice.send("POST", elementsPath + "/" + firstId + "/front", null);
        assertThat(front.statusCode()).isEqualTo(200);
        int frontZ = Integer.parseInt(front.body().replaceAll(".*\"z\":(\\d+).*", "$1"));
        assertThat(frontZ).isGreaterThan(secondZ);
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"z\":" + frontZ);
        // a guest may edit, so may also bring things to the front; a stranger may not
        assertThat(TestSession.demo(port, "bob").send("POST", elementsPath + "/" + firstId + "/front", null)
                .statusCode()).isEqualTo(404);
    }

    @Test
    void codeBlockKeepsItsLanguage() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        String elements = "/api/boards/" + alphaBoard + "/elements";
        String code = "{\"type\":\"CODE\",\"x\":1,\"y\":1,\"width\":300,\"height\":200,\"content\":\"print(1)\"";

        var python = alice.send("POST", elements, code + ",\"language\":\"PYTHON\"}");
        assertThat(python.statusCode()).isEqualTo(201);
        assertThat(python.body()).contains("\"language\":\"PYTHON\"");
        // older clients send no language: a code block is Java
        assertThat(alice.send("POST", elements, code + "}").body()).contains("\"language\":\"JAVA\"");
        assertThat(alice.send("POST", elements, code + ",\"language\":\"COBOL\"}").statusCode()).isEqualTo(400);
        // only code blocks have a language
        assertThat(alice.send("POST", elements,
                "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"language\":\"PYTHON\"}").body())
                .contains("\"language\":null");
    }

    // A new board is hidden from guests: for them it does not exist (404, not in the list, no socket)
    // until the owner shares it. Hiding it again disconnects the guest's socket at once.
    @Test
    void guestSeesOnlyBoardsSharedWithGuests() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        TestSession carol = TestSession.demo(port, "carol");
        var created = alice.send("POST", "/api/workspaces/" + alphaWorkspace + "/boards", "{\"name\":\"Members only\"}");
        long hidden = Long.parseLong(created.body().replaceAll(".*\"id\":(\\d+).*", "$1"));

        assertThat(carol.send("GET", "/api/boards/" + hidden, null).statusCode()).isEqualTo(404);
        assertThat(carol.send("GET", "/api/workspaces", null).body()).doesNotContain("Members only").contains("Alpha board");
        assertThatThrownBy(() -> carol.connect(hidden, null)).isInstanceOf(CompletionException.class);
        assertThat(carol.send("PUT", "/api/boards/" + alphaBoard + "/guest-visible", "{\"visible\":false}").statusCode())
                .isEqualTo(403);

        assertThat(alice.send("PUT", "/api/boards/" + hidden + "/guest-visible", "{\"visible\":true}").statusCode()).isEqualTo(200);
        assertThat(carol.send("GET", "/api/boards/" + hidden, null).body()).contains("\"guestVisible\":true");
        TestSession.Socket carolSocket = carol.connect(hidden, null);

        assertThat(alice.send("PUT", "/api/boards/" + hidden + "/guest-visible", "{\"visible\":false}").statusCode()).isEqualTo(200);
        assertThat(carolSocket.closed.poll(5, TimeUnit.SECONDS)).isEqualTo(4403);
        assertThat(carol.send("GET", "/api/boards/" + hidden, null).statusCode()).isEqualTo(404);
    }

    // Per-tenant setting: only the owner decides whether guests may run code in the workspace.
    // A TEXT element is "run" so the request stops at 400 after the permission check, without Docker.
    @Test
    void ownerDecidesWhetherGuestsMayRunCode() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        TestSession carol = TestSession.demo(port, "carol");
        long text = elements.findByBoardIdOrderById(alphaBoard).stream().filter(e -> e.getType() == ElementType.TEXT)
                .findFirst().orElseThrow().getId();
        String runText = "/api/boards/" + alphaBoard + "/elements/" + text + "/run";
        String setting = "/api/workspaces/" + alphaWorkspace + "/guests-may-run";

        assertThat(carol.send("POST", runText, null).statusCode()).isEqualTo(403);
        assertThat(carol.send("PUT", setting, "{\"allowed\":true}").statusCode()).isEqualTo(403);
        try {
            assertThat(alice.send("PUT", setting, "{\"allowed\":true}").statusCode()).isEqualTo(200);
            assertThat(carol.send("GET", "/api/boards/" + alphaBoard, null).body()).contains("\"guestsMayRun\":true");
            assertThat(carol.send("POST", runText, null).statusCode()).isEqualTo(400); // past the permission check
            // the setting adds RUN only, nothing else
            assertThat(carol.send("POST", "/api/workspaces/" + alphaWorkspace + "/boards", "{\"name\":\"x\"}").statusCode())
                    .isEqualTo(403);
        } finally {
            alice.send("PUT", setting, "{\"allowed\":false}");
        }
        assertThat(carol.send("POST", runText, null).statusCode()).isEqualTo(403);
    }

    // Stateless app: the logged-in session is a database row (Spring Session JDBC), not memory of this JVM
    @Test
    void loginSessionIsStoredInTheDatabase() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        assertThat(alice.send("GET", "/api/me", null).statusCode()).isEqualTo(200);
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", Integer.class, "alice");
        assertThat(rows).isPositive();
    }

    // Roles inside one workspace: a guest may look and edit but not run code or create boards;
    // the owner may. No Docker needed: the guest's run is refused before execution.
    @Test
    void roleDecidesWhatAGuestMayDo() throws Exception {
        TestSession carol = TestSession.demo(port, "carol");
        assertThat(carol.send("GET", "/api/workspaces", null).body()).contains("\"role\":\"GUEST\"");
        assertThat(carol.send("GET", "/api/boards/" + alphaBoard, null).statusCode()).isEqualTo(200);
        assertThat(carol.send("POST", "/api/boards/" + alphaBoard + "/elements/" + alphaCode + "/run", null).statusCode())
                .isEqualTo(403);
        assertThat(carol.send("POST", "/api/workspaces/" + alphaWorkspace + "/boards", "{\"name\":\"Guest board\"}").statusCode())
                .isEqualTo(403);
        TestSession alice = TestSession.demo(port, "alice");
        assertThat(alice.send("GET", "/api/workspaces", null).body()).contains("\"role\":\"OWNER\"");
        assertThat(alice.send("POST", "/api/workspaces/" + alphaWorkspace + "/boards", "{\"name\":\"Owner board\"}").statusCode())
                .isEqualTo(201);
    }

    // Per-tenant configuration: only the owner changes the workspace plan; outsiders do not even see the workspace
    @Test
    void onlyTheOwnerChangesThePlan() throws Exception {
        String plan = "/api/workspaces/" + alphaWorkspace + "/plan";
        String toFree = "{\"plan\":\"FREE\"}";
        TestSession alice = TestSession.demo(port, "alice");
        assertThat(alice.send("GET", "/api/workspaces", null).body()).contains("\"plan\":\"PRO\"");
        assertThat(TestSession.demo(port, "carol").send("PUT", plan, toFree).statusCode()).isEqualTo(403);
        assertThat(TestSession.demo(port, "bob").send("PUT", plan, toFree).statusCode()).isEqualTo(404);

        assertThat(alice.send("PUT", plan, toFree).statusCode()).isEqualTo(200);
        assertThat(alice.send("GET", "/api/boards/" + alphaBoard, null).body()).contains("\"plan\":\"FREE\"");
        assertThat(alice.send("PUT", plan, "{\"plan\":\"PRO\"}").statusCode()).isEqualTo(200);
    }

    @Test
    void userSeesOnlyOwnWorkspaces() throws Exception {
        String alice = TestSession.demo(port, "alice").send("GET", "/api/workspaces", null).body();
        assertThat(alice).contains("alice workspace", "Alpha board").doesNotContain("bob workspace", "Beta secret");
        String bob = TestSession.demo(port, "bob").send("GET", "/api/workspaces", null).body();
        assertThat(bob).contains("bob workspace").doesNotContain("alice workspace");
    }

    // Scenario 12: another tenant's board cannot be read, changed or executed, even with valid ids
    @Test
    void otherWorkspaceIsInaccessibleViaRest() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        String element = "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"content\":\"hacked\"}";

        assertThat(alice.send("GET", "/api/boards/" + betaBoard, null).statusCode()).isEqualTo(404);
        assertThat(alice.send("POST", "/api/boards/" + betaBoard + "/elements", element).statusCode()).isEqualTo(404);
        assertThat(alice.send("PUT", "/api/boards/" + betaBoard + "/elements/" + betaElement, element).statusCode()).isEqualTo(404);
        // own board id + foreign element id must not work either
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + betaElement, element).statusCode()).isEqualTo(404);
        assertThat(alice.send("POST", "/api/boards/" + betaBoard + "/elements/" + betaElement + "/run", null).statusCode()).isEqualTo(404);
        assertThat(alice.send("DELETE", "/api/boards/" + betaBoard + "/elements/" + betaElement, null).statusCode()).isEqualTo(404);
        assertThat(alice.send("POST", "/api/workspaces/" + betaWorkspace + "/boards", "{\"name\":\"x\"}").statusCode()).isEqualTo(404);

        assertThat(elements.findById(betaElement).orElseThrow().getContent()).isEqualTo("Beta only");
        assertThat(TestSession.demo(port, "bob").send("GET", "/api/boards/" + betaBoard, null).statusCode()).isEqualTo(200);
    }

    @Test
    void otherWorkspaceIsInaccessibleViaWebSocket() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        assertThatThrownBy(() -> alice.connect(betaBoard, null)).isInstanceOf(CompletionException.class);
        assertThatThrownBy(() -> TestSession.anonymous(port).connect(alphaBoard, null)).isInstanceOf(CompletionException.class);
        // cross-site page cannot open a socket with the user's cookie
        assertThatThrownBy(() -> alice.connect(alphaBoard, "http://evil.example")).isInstanceOf(CompletionException.class);

        // alice is subscribed to her own board only: bob's changes on Beta never reach her
        TestSession.Socket aliceSocket = alice.connect(alphaBoard, null);
        TestSession bob = TestSession.demo(port, "bob");
        TestSession.Socket bobSocket = bob.connect(betaBoard, null);
        assertThat(bob.send("POST", "/api/boards/" + betaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":5,\"y\":5,\"width\":100,\"height\":50,\"content\":\"beta change\"}").statusCode())
                .isEqualTo(201);
        // control: the change was really published (bob gets it), it just must not reach alice
        assertThat(bobSocket.messages.poll(5, TimeUnit.SECONDS)).contains("beta change");
        assertThat(aliceSocket.messages.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void socketIsReadOnly() throws Exception {
        TestSession.Socket socket = TestSession.demo(port, "alice").connect(alphaBoard, null);
        socket.ws.sendText("{\"type\":\"delete\",\"id\":1}", true);
        assertThat(socket.closed.poll(5, TimeUnit.SECONDS)).isEqualTo(1008);
    }

    @Test
    void changesReachOtherMemberInRealtimeAndArePersisted() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        TestSession carol = TestSession.demo(port, "carol");
        TestSession.Socket carolSocket = carol.connect(alphaBoard, null);

        var created = alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"SHAPE\",\"x\":10,\"y\":20,\"width\":120,\"height\":80,\"content\":\"\",\"shape\":\"RECT\"}");
        assertThat(created.statusCode()).isEqualTo(201);
        String id = created.body().replaceAll(".*\"id\":(\\d+).*", "$1");
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"upsert\"", "\"shape\":\"RECT\"", "\"SHAPE\"");

        // move + resize + change kind + label inside the shape
        alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + id,
                "{\"type\":\"SHAPE\",\"x\":300,\"y\":20,\"width\":250,\"height\":180,\"content\":\"API\",\"shape\":\"CIRCLE\"}");
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS))
                .contains("\"x\":300", "\"width\":250", "\"shape\":\"CIRCLE\"", "\"content\":\"API\"");
        // persisted: a fresh load (page refresh) sees the change
        assertThat(carol.send("GET", "/api/boards/" + alphaBoard, null).body()).contains("\"width\":250", "\"content\":\"API\"");

        // shape kind is validated
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + id,
                "{\"type\":\"SHAPE\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"shape\":\"STAR\"}").statusCode()).isEqualTo(400);
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"SHAPE\",\"x\":1,\"y\":1,\"width\":100,\"height\":50}").statusCode()).isEqualTo(400);

        assertThat(alice.send("DELETE", "/api/boards/" + alphaBoard + "/elements/" + id, null).statusCode()).isEqualTo(204);
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"delete\"", "\"id\":" + id);

        // arrow: start point (x, y) and end point (endX, endY)
        var arrow = alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"ARROW\",\"x\":10,\"y\":10,\"width\":20,\"height\":20,\"endX\":200,\"endY\":90}");
        assertThat(arrow.statusCode()).isEqualTo(201);
        String arrowId = arrow.body().replaceAll(".*\"id\":(\\d+).*", "$1");
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"ARROW\"", "\"endX\":200", "\"endY\":90");
        alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + arrowId,
                "{\"type\":\"ARROW\",\"x\":10,\"y\":10,\"width\":20,\"height\":20,\"endX\":400,\"endY\":5}");
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"endX\":400", "\"endY\":5");
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"ARROW\",\"x\":10,\"y\":10,\"width\":20,\"height\":20}").statusCode()).isEqualTo(400);
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"ARROW\",\"x\":10,\"y\":10,\"width\":20,\"height\":20,\"endX\":-1,\"endY\":5}").statusCode()).isEqualTo(400);

        // arrow ends attach only to non-arrow elements of the same board
        String rect = alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"SHAPE\",\"x\":500,\"y\":500,\"width\":100,\"height\":60,\"shape\":\"RECT\"}").body()
                .replaceAll(".*\"id\":(\\d+).*", "$1");
        String attach = "{\"type\":\"ARROW\",\"x\":10,\"y\":10,\"width\":20,\"height\":20,\"endX\":500,\"endY\":530,\"endId\":%s}";
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + arrowId, attach.formatted(rect)).body())
                .contains("\"endId\":" + rect, "\"startId\":null");
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + arrowId, attach.formatted(betaElement))
                .statusCode()).as("attach to another workspace's element").isEqualTo(400);
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + arrowId, attach.formatted(arrowId))
                .statusCode()).as("attach to an arrow").isEqualTo(400);
        assertThat(elements.findById(Long.valueOf(arrowId)).orElseThrow().getEndId()).isEqualTo(Long.valueOf(rect));
    }

    @Test
    void invalidInputAndMissingCsrfAreRejected() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":-5,\"y\":1,\"width\":100,\"height\":50}").statusCode()).isEqualTo(400);
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"content\":\"" + "x".repeat(70_000) + "\"}")
                .statusCode()).isEqualTo(400);
        long textElement = elements.findByBoardIdOrderById(alphaBoard).getFirst().getId();
        var notCode = alice.send("POST", "/api/boards/" + alphaBoard + "/elements/" + textElement + "/run", null);
        assertThat(notCode.statusCode()).isEqualTo(400);
        // our own refusals carry their reason (ApiErrors), so the page can explain them to the person
        assertThat(notCode.body()).contains("\"message\":\"Only code elements can be run\"");

        TestSession noCsrf = TestSession.demo(port, "alice");
        noCsrf.sendCsrf = false;
        assertThat(noCsrf.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50}").statusCode()).isEqualTo(403);
    }
}
