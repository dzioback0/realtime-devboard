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
 * Prisijungimas, tenant izoliacija (REST + WebSocket) ir realaus laiko sinchronizacija su tikru serveriu ir demo duomenimis.
 * Docker nereikia: Run endpoint'ai kviečiami tik ten, kur užklausa sustoja prieš sandbox'ą (nėra prieigos, nėra teisės
 * arba tai ne kodo blokas).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class BoardApiTest {

    /** Demo slaptažodis (application-test.properties nustato priešdėlį "demopass"). */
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

    // Sluoksniai: naujas elementas atsiranda viršuje; senesnį iškėlus į priekį, jis atsiduria virš naujojo,
    // ir visi lentos žiūrovai naują sluoksnį gauna per socket'ą.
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
        // svečias gali redaguoti, todėl gali ir iškelti elementus į priekį; svetimas negali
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
        // senesni klientai kalbos nesiunčia: kodo blokas tada yra Java
        assertThat(alice.send("POST", elements, code + "}").body()).contains("\"language\":\"JAVA\"");
        assertThat(alice.send("POST", elements, code + ",\"language\":\"COBOL\"}").statusCode()).isEqualTo(400);
        // kalbą turi tik kodo blokai
        assertThat(alice.send("POST", elements,
                "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"language\":\"PYTHON\"}").body())
                .contains("\"language\":null");
    }

    // Nauja lenta paslėpta nuo svečių: jiems jos nėra (404, nėra sąraše, nėra socket'o),
    // kol savininkas jos nepasidalija. Paslėpus vėl, svečio socket'as iškart atjungiamas.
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

    // Darbo erdvės nustatymas: tik savininkas sprendžia, ar svečiai gali vykdyti kodą jo darbo erdvėje.
    // Run kviečiamas TEXT elementui, todėl po teisių patikros užklausa sustoja ties 400, be Docker.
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
            assertThat(carol.send("POST", runText, null).statusCode()).isEqualTo(400); // praėjo teisių patikrą
            // nustatymas prideda tik RUN, nieko daugiau
            assertThat(carol.send("POST", "/api/workspaces/" + alphaWorkspace + "/boards", "{\"name\":\"x\"}").statusCode())
                    .isEqualTo(403);
        } finally {
            alice.send("PUT", setting, "{\"allowed\":false}");
        }
        assertThat(carol.send("POST", runText, null).statusCode()).isEqualTo(403);
    }

    // Aplikacija be būsenos: prisijungimo sesija yra eilutė duomenų bazėje (Spring Session JDBC), ne šios JVM atmintyje
    @Test
    void loginSessionIsStoredInTheDatabase() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        assertThat(alice.send("GET", "/api/me", null).statusCode()).isEqualTo(200);
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", Integer.class, "alice");
        assertThat(rows).isPositive();
    }

    // Rolės vienoje darbo erdvėje: svečias gali žiūrėti ir redaguoti, bet negali vykdyti kodo ar kurti lentų;
    // savininkas gali. Docker nereikia: svečio Run atmetamas prieš vykdymą.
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

    // Darbo erdvės konfigūracija: planą keičia tik savininkas; pašaliniai net nemato darbo erdvės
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

    // Projektavimo dokumento scenarijus „Darbo erdvės“: kito tenant'o lentos negalima skaityti, keisti ar vykdyti, net su teisingais id
    @Test
    void otherWorkspaceIsInaccessibleViaRest() throws Exception {
        TestSession alice = TestSession.demo(port, "alice");
        String element = "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"content\":\"hacked\"}";

        assertThat(alice.send("GET", "/api/boards/" + betaBoard, null).statusCode()).isEqualTo(404);
        assertThat(alice.send("POST", "/api/boards/" + betaBoard + "/elements", element).statusCode()).isEqualTo(404);
        assertThat(alice.send("PUT", "/api/boards/" + betaBoard + "/elements/" + betaElement, element).statusCode()).isEqualTo(404);
        // savos lentos id + svetimo elemento id irgi neturi veikti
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
        // kitos svetainės puslapis negali atidaryti socket'o su naudotojo slapuku
        assertThatThrownBy(() -> alice.connect(alphaBoard, "http://evil.example")).isInstanceOf(CompletionException.class);

        // alice prenumeruoja tik savo lentą: bob pakeitimai Beta lentoje jos niekada nepasiekia
        TestSession.Socket aliceSocket = alice.connect(alphaBoard, null);
        TestSession bob = TestSession.demo(port, "bob");
        TestSession.Socket bobSocket = bob.connect(betaBoard, null);
        assertThat(bob.send("POST", "/api/boards/" + betaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":5,\"y\":5,\"width\":100,\"height\":50,\"content\":\"beta change\"}").statusCode())
                .isEqualTo(201);
        // kontrolė: pakeitimas tikrai buvo išsiųstas (bob jį gauna), jis tik neturi pasiekti alice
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

        // perkėlimas + dydžio keitimas + formos keitimas + užrašas figūros viduje
        alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + id,
                "{\"type\":\"SHAPE\",\"x\":300,\"y\":20,\"width\":250,\"height\":180,\"content\":\"API\",\"shape\":\"CIRCLE\"}");
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS))
                .contains("\"x\":300", "\"width\":250", "\"shape\":\"CIRCLE\"", "\"content\":\"API\"");
        // išsaugota: naujas įkėlimas (puslapio perkrovimas) mato pakeitimą
        assertThat(carol.send("GET", "/api/boards/" + alphaBoard, null).body()).contains("\"width\":250", "\"content\":\"API\"");

        // figūros forma tikrinama
        assertThat(alice.send("PUT", "/api/boards/" + alphaBoard + "/elements/" + id,
                "{\"type\":\"SHAPE\",\"x\":1,\"y\":1,\"width\":100,\"height\":50,\"shape\":\"STAR\"}").statusCode()).isEqualTo(400);
        assertThat(alice.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"SHAPE\",\"x\":1,\"y\":1,\"width\":100,\"height\":50}").statusCode()).isEqualTo(400);

        assertThat(alice.send("DELETE", "/api/boards/" + alphaBoard + "/elements/" + id, null).statusCode()).isEqualTo(204);
        assertThat(carolSocket.messages.poll(5, TimeUnit.SECONDS)).contains("\"delete\"", "\"id\":" + id);

        // rodyklė: pradžios taškas (x, y) ir galo taškas (endX, endY)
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

        // rodyklės galai prisikabina tik prie tos pačios lentos ne rodyklės elementų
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
        // mūsų pačių atmetimai turi priežastį (ApiErrors), kad puslapis galėtų ją paaiškinti žmogui
        assertThat(notCode.body()).contains("\"message\":\"Only code elements can be run\"");

        TestSession noCsrf = TestSession.demo(port, "alice");
        noCsrf.sendCsrf = false;
        assertThat(noCsrf.send("POST", "/api/boards/" + alphaBoard + "/elements",
                "{\"type\":\"TEXT\",\"x\":1,\"y\":1,\"width\":100,\"height\":50}").statusCode()).isEqualTo(403);
    }
}
