package com.example.realtimedevboard.workspace;

import com.example.realtimedevboard.board.Board;
import com.example.realtimedevboard.board.BoardElement;
import com.example.realtimedevboard.board.BoardElementRepository;
import com.example.realtimedevboard.board.BoardRepository;
import com.example.realtimedevboard.board.ElementType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sukuria dvi darbo erdves (po savininką, o alice erdvėje dar ir svečią) tenant izoliacijos ir rolių demonstracijai,
 * tik tuščioje duomenų bazėje (esamų duomenų niekada neperrašo). Slaptažodis yra DEMO_PASSWORD_PREFIX + vartotojo vardas,
 * pvz. demopassalice: lengva įvesti demonstracijoje, o nenustačius priešdėlio demo paskyros visai nekuriamos.
 */
@Component
public class DemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoData.class);
    static final String HELLO = """
            public class Main {
                public static void main(String[] args) {
                    System.out.println("Hello");
                }
            }
            """;

    private final AppUserRepository users;
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final BoardRepository boards;
    private final BoardElementRepository elements;
    private final PasswordEncoder encoder;
    private final String demoPasswordPrefix;

    public DemoData(AppUserRepository users, WorkspaceRepository workspaces, MembershipRepository memberships,
                    BoardRepository boards,
                    BoardElementRepository elements, PasswordEncoder encoder,
                    @Value("${devboard.demo-password-prefix:}") String demoPasswordPrefix) {
        this.users = users;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.boards = boards;
        this.elements = elements;
        this.encoder = encoder;
        this.demoPasswordPrefix = demoPasswordPrefix;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        if (demoPasswordPrefix.isBlank()) {
            log.warn("DEMO_PASSWORD_PREFIX is not set: demo accounts were not created");
            return;
        }
        AppUser alice = users.save(demoUser("alice"));
        AppUser bob = users.save(demoUser("bob"));
        AppUser carol = users.save(demoUser("carol"));

        Workspace alpha = workspaces.save(new Workspace("alice workspace", Plan.PRO));
        Workspace beta = workspaces.save(new Workspace("bob workspace", Plan.FREE));
        memberships.save(new Membership(alpha, alice, WorkspaceRole.OWNER));
        memberships.save(new Membership(alpha, carol, WorkspaceRole.GUEST));
        memberships.save(new Membership(beta, bob, WorkspaceRole.OWNER));

        Board alphaBoard = new Board(alpha, "Alpha board");
        alphaBoard.showToGuests(true);
        boards.save(alphaBoard);
        boards.save(new Board(alpha, "Alpha internal")); // paslėpta nuo svečio carol
        elements.save(new BoardElement(alphaBoard, ElementType.TEXT, 40, 40, 260, 90, "Paspausk Run ant Java bloko"));
        elements.save(new BoardElement(alphaBoard, ElementType.CODE, 40, 160, 460, 300, HELLO));
        Board betaBoard = boards.save(new Board(beta, "Beta secret board"));
        elements.save(new BoardElement(betaBoard, ElementType.TEXT, 40, 40, 260, 90, "Beta only"));
        log.info("Demo data created: alice workspace PRO (alice owner, carol guest), bob workspace FREE (bob owner)");
    }

    private AppUser demoUser(String username) {
        return new AppUser(username, encoder.encode(demoPasswordPrefix + username));
    }
}
