package com.example.realtimedevboard.workspace;

import com.example.realtimedevboard.board.Board;
import com.example.realtimedevboard.board.BoardRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Guest join requests. The guest side needs no account (permitted in SecurityConfig, still CSRF-protected);
 * it proves ownership of a request with the X-Join-Token header. The owner side requires MANAGE_WORKSPACE.
 * Status is polled (guest every 2 s, owner every 5 s): simple, and works with several app instances.
 */
@RestController
class JoinRequestController {

    static final String TOKEN_HEADER = "X-Join-Token";
    static final int MAX_WAITING_PER_WORKSPACE = 5;
    private static final Pattern GUEST_NAME = Pattern.compile("[\\p{L}\\p{N} _.-]{2,32}");

    private final JoinRequestRepository requests;
    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final AppUserRepository users;
    private final BoardRepository boards;
    private final PasswordEncoder encoder;
    private final UserDetailsService userDetails;
    private final SecurityContextRepository securityContexts = new HttpSessionSecurityContextRepository();
    private final Clock clock = Clock.systemUTC();

    JoinRequestController(JoinRequestRepository requests, WorkspaceRepository workspaces, MembershipRepository memberships,
                          AppUserRepository users, BoardRepository boards, PasswordEncoder encoder,
                          UserDetailsService userDetails) {
        this.requests = requests;
        this.workspaces = workspaces;
        this.memberships = memberships;
        this.users = users;
        this.boards = boards;
        this.encoder = encoder;
        this.userDetails = userDetails;
    }

    record NewJoinRequest(@NotNull String name, @NotNull String code, Long boardId) {
    }

    record Created(Long id, String token, Instant expiresAt) {
    }

    record GuestStatus(JoinRequestStatus status, Instant expiresAt) {
    }

    record Waiting(Long id, String name, Instant createdAt) {
    }

    // ---------- guest side (no account) ----------

    @PostMapping("/api/join-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Created create(@Valid @RequestBody NewJoinRequest body) {
        String name = body.name().strip();
        if (!GUEST_NAME.matcher(name).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use 2-32 letters, digits or spaces");
        }
        // The code is a random secret, so saying "no such code" does not let anyone list workspaces
        Workspace workspace = workspaces.findByInviteCode(Secrets.normalizeCode(body.code()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown invite code"));
        if (users.existsByUsernameIgnoreCase(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This name belongs to a registered user");
        }
        Instant now = clock.instant();
        if (requests.findWaiting(workspace.getId(), JoinRequestStatus.PENDING, now.minus(JoinRequest.LIFETIME)).size()
                >= MAX_WAITING_PER_WORKSPACE) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests are waiting for this team");
        }
        Long boardId = body.boardId() == null ? null : boards.findById(body.boardId())
                .filter(b -> b.getWorkspace().getId().equals(workspace.getId()))
                .map(Board::getId).orElse(null);
        String token = Secrets.token();
        JoinRequest request = requests.save(new JoinRequest(workspace, name, Secrets.sha256(token), boardId, now));
        return new Created(request.getId(), token, request.expiresAt());
    }

    @GetMapping("/api/join-requests/{id}")
    @Transactional(readOnly = true)
    GuestStatus status(@PathVariable Long id, @RequestHeader(value = TOKEN_HEADER, required = false) String token) {
        JoinRequest request = guestsOwn(requests.findById(id).orElse(null), token);
        return new GuestStatus(request.statusAt(clock.instant()), request.expiresAt());
    }

    @DeleteMapping("/api/join-requests/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void cancel(@PathVariable Long id, @RequestHeader(value = TOKEN_HEADER, required = false) String token) {
        JoinRequest request = guestsOwn(requests.findForUpdate(id).orElse(null), token);
        if (request.statusAt(clock.instant()) == JoinRequestStatus.PENDING) {
            request.changeStatus(JoinRequestStatus.CANCELLED);
        }
    }

    /**
     * An approved guest becomes logged in as their guest account: the same thing a successful form login does,
     * done by hand. The session id changes (no session fixation), and a request can be claimed once only.
     */
    @PostMapping("/api/join-requests/{id}/claim")
    @Transactional
    Map<String, Long> claim(@PathVariable Long id, @RequestHeader(value = TOKEN_HEADER, required = false) String token,
                            HttpServletRequest http, HttpServletResponse response) {
        JoinRequest request = guestsOwn(requests.findForUpdate(id).orElse(null), token);
        if (request.statusAt(clock.instant()) != JoinRequestStatus.APPROVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The request is not approved");
        }
        request.changeStatus(JoinRequestStatus.CLAIMED);

        UserDetails guest = userDetails.loadUserByUsername(request.getGuest().getUsername());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(guest, null, guest.getAuthorities()));
        SecurityContextHolder.setContext(context);
        http.getSession(true);
        http.changeSessionId();
        securityContexts.saveContext(context, http, response);

        Long boardId = request.getBoardId() != null ? request.getBoardId()
                : boards.findByWorkspaceIdOrderById(request.getWorkspace().getId()).stream()
                .findFirst().map(Board::getId).orElse(null);
        return boardId == null ? Map.of() : Map.of("boardId", boardId);
    }

    /** Wrong id or wrong token: the same 404, so nobody can probe other people's requests. */
    private static JoinRequest guestsOwn(JoinRequest request, String token) {
        if (request == null || !request.ownedBy(token)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return request;
    }

    // ---------- owner side ----------

    @GetMapping("/api/workspaces/{workspaceId}/join-requests")
    @Transactional(readOnly = true)
    List<Waiting> waiting(@PathVariable Long workspaceId, Principal user) {
        requireOwner(workspaceId, user);
        return requests.findWaiting(workspaceId, JoinRequestStatus.PENDING, clock.instant().minus(JoinRequest.LIFETIME))
                .stream().map(r -> new Waiting(r.getId(), r.getGuestName(), r.getCreatedAt())).toList();
    }

    @PostMapping("/api/join-requests/{id}/approve")
    @Transactional
    Map<String, JoinRequestStatus> approve(@PathVariable Long id, Principal user) {
        JoinRequest request = decidable(id, user);
        AppUser guest = users.save(new AppUser(guestUsername(request.getGuestName()), encoder.encode(Secrets.token())));
        memberships.save(new Membership(request.getWorkspace(), guest, WorkspaceRole.GUEST));
        request.approve(guest);
        return Map.of("status", JoinRequestStatus.APPROVED);
    }

    @PostMapping("/api/join-requests/{id}/decline")
    @Transactional
    Map<String, JoinRequestStatus> decline(@PathVariable Long id, Principal user) {
        decidable(id, user).changeStatus(JoinRequestStatus.DECLINED);
        return Map.of("status", JoinRequestStatus.DECLINED);
    }

    @PostMapping("/api/workspaces/{workspaceId}/invite-code")
    @Transactional
    Map<String, String> newInviteCode(@PathVariable Long workspaceId, Principal user) {
        Workspace workspace = requireOwner(workspaceId, user).getWorkspace();
        workspace.regenerateInviteCode();
        return Map.of("inviteCode", workspace.getInviteCode());
    }

    /** Locked, still PENDING, and the caller owns its workspace (a stranger gets 404, a member 403). */
    private JoinRequest decidable(Long id, Principal user) {
        JoinRequest request = requests.findForUpdate(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        requireOwner(request.getWorkspace().getId(), user);
        if (request.statusAt(clock.instant()) != JoinRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The request was already decided or has expired");
        }
        return request;
    }

    private Membership requireOwner(Long workspaceId, Principal user) {
        Membership membership = memberships.findByWorkspace_IdAndUser_Username(workspaceId, user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!membership.getRole().allows(Permission.MANAGE_WORKSPACE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owner decides join requests");
        }
        return membership;
    }

    /** "Tom (guest)", or "Tom (guest 2)" if that is taken. Registered names cannot contain spaces, so no clash. */
    private String guestUsername(String name) {
        String base = name + " (guest";
        String candidate = base + ")";
        for (int n = 2; users.existsByUsernameIgnoreCase(candidate); n++) {
            candidate = base + " " + n + ")";
        }
        return candidate;
    }
}
