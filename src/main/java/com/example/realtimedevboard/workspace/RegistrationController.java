package com.example.realtimedevboard.workspace;

import com.example.realtimedevboard.board.Board;
import com.example.realtimedevboard.board.BoardElement;
import com.example.realtimedevboard.board.BoardElementRepository;
import com.example.realtimedevboard.board.BoardRepository;
import com.example.realtimedevboard.board.ElementType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Public registration (POST /api/register, CSRF-protected like every other POST). A new user gets a workspace of
 * their own as OWNER on the FREE plan, with a starter board, and then logs in on /login as usual.
 */
@RestController
class RegistrationController {

    /** BCrypt only looks at the first 72 bytes of a password; longer ones are refused, not silently cut. */
    static final int MAX_PASSWORD_BYTES = 72;

    private final AppUserRepository users;
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final BoardRepository boards;
    private final BoardElementRepository elements;
    private final PasswordEncoder encoder;

    RegistrationController(AppUserRepository users, WorkspaceRepository workspaces, MembershipRepository memberships,
                           BoardRepository boards, BoardElementRepository elements, PasswordEncoder encoder) {
        this.users = users;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.boards = boards;
        this.elements = elements;
        this.encoder = encoder;
    }

    record Registration(@NotNull @Pattern(regexp = "[A-Za-z0-9_.-]{3,32}") String username,
                        @NotNull @Size(min = 8) String password) {
    }

    @PostMapping("/api/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, String> register(@Valid @RequestBody Registration request) {
        if (request.password().getBytes(UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is too long");
        }
        if (users.existsByUsernameIgnoreCase(request.username())) {
            throw taken();
        }
        AppUser user;
        try {
            user = users.saveAndFlush(new AppUser(request.username(), encoder.encode(request.password())));
        } catch (DataIntegrityViolationException e) {
            throw taken(); // two registrations with the same name at the same moment: the unique column decides
        }
        Workspace workspace = workspaces.save(new Workspace(request.username() + " workspace", Plan.FREE));
        memberships.save(new Membership(workspace, user, WorkspaceRole.OWNER));
        Board board = boards.save(new Board(workspace, "My first board"));
        elements.save(new BoardElement(board, ElementType.CODE, 40, 40, 460, 300, DemoData.HELLO));
        return Map.of("username", user.getUsername());
    }

    private static ResponseStatusException taken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This username is already taken.");
    }
}
