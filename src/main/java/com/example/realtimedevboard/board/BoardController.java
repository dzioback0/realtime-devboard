package com.example.realtimedevboard.board;

import com.example.realtimedevboard.execution.ExecutionResult;
import com.example.realtimedevboard.execution.ExecutionService;
import com.example.realtimedevboard.execution.Language;
import com.example.realtimedevboard.execution.TenantQuota;
import com.example.realtimedevboard.workspace.Membership;
import com.example.realtimedevboard.workspace.MembershipRepository;
import com.example.realtimedevboard.workspace.Permission;
import com.example.realtimedevboard.workspace.Plan;
import com.example.realtimedevboard.workspace.PlanProperties;
import com.example.realtimedevboard.workspace.Workspace;
import com.example.realtimedevboard.workspace.WorkspaceRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every endpoint resolves the board through the caller's workspace memberships; a client-supplied id
 * of another tenant's board/workspace gives 404 (same as non-existent, so ids do not leak).
 * A member whose role lacks the permission for the action gets 403 (they already know the board exists).
 * Concurrent edits: last write wins per whole element; every change is broadcast to the board's sockets.
 */
@RestController
@RequestMapping("/api")
public class BoardController {

    static final Set<String> SHAPE_KINDS = Set.of("RECT", "CIRCLE");

    private final MembershipRepository memberships;
    private final BoardRepository boards;
    private final BoardElementRepository elements;
    private final ExecutionService execution;
    private final BoardSocketHandler sockets;
    private final PlanProperties plans;

    public BoardController(MembershipRepository memberships, BoardRepository boards, BoardElementRepository elements,
                           ExecutionService execution, BoardSocketHandler sockets, PlanProperties plans) {
        this.memberships = memberships;
        this.boards = boards;
        this.elements = elements;
        this.execution = execution;
        this.sockets = sockets;
        this.plans = plans;
    }

    record BoardSummary(Long id, String name) {
    }

    record WorkspaceView(Long id, String name, WorkspaceRole role, Plan plan, List<BoardSummary> boards) {
    }

    /** inviteCode is null for everyone but the owner. */
    record BoardView(Long id, String name, Long workspaceId, String workspaceName, WorkspaceRole role, Plan plan,
                     String inviteCode, boolean guestVisible, boolean guestsMayRun, List<BoardElement> elements) {
    }

    record GuestVisibility(@NotNull Boolean visible) {
    }

    record GuestRunning(@NotNull Boolean allowed) {
    }

    /** A board the caller may use, its (already loaded) workspace, and the caller's role there. */
    private record Access(Board board, Workspace workspace, WorkspaceRole role) {
    }

    record PlanChange(@NotNull Plan plan) {
    }

    record NewBoard(@NotBlank @Size(max = 100) String name) {
    }

    record ElementRequest(@NotNull ElementType type,
                          @Min(0) @Max(10_000) int x, @Min(0) @Max(10_000) int y,
                          @Min(20) @Max(4_000) int width, @Min(20) @Max(4_000) int height,
                          @Size(max = BoardElement.MAX_CONTENT) String content,
                          String shape,
                          @Min(0) @Max(10_000) Integer endX, @Min(0) @Max(10_000) Integer endY,
                          Long startId, Long endId,
                          Language language) {
    }

    @GetMapping("/me")
    Map<String, String> me(Principal user) {
        return Map.of("username", user.getName());
    }

    @GetMapping("/workspaces")
    @Transactional(readOnly = true)
    List<WorkspaceView> myWorkspaces(Principal user) {
        return memberships.findMine(user.getName()).stream()
                .map(m -> {
                    Workspace w = m.getWorkspace();
                    boolean guest = m.getRole() == WorkspaceRole.GUEST;
                    return new WorkspaceView(w.getId(), w.getName(), m.getRole(), w.getPlan(), boards.findByWorkspaceIdOrderById(w.getId())
                            .stream().filter(b -> !guest || b.isGuestVisible())
                            .map(b -> new BoardSummary(b.getId(), b.getName())).toList());
                })
                .toList();
    }

    @PostMapping("/workspaces/{workspaceId}/boards")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    BoardSummary createBoard(@PathVariable Long workspaceId, @Valid @RequestBody NewBoard request, Principal user) {
        Membership membership = memberships.findByWorkspace_IdAndUser_Username(workspaceId, user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        require(membership.getRole(), Permission.MANAGE_BOARDS);
        Board board = boards.save(new Board(membership.getWorkspace(), request.name().strip()));
        return new BoardSummary(board.getId(), board.getName());
    }

    /** Only the owner may change the plan; it applies from the next Run. */
    @PutMapping("/workspaces/{workspaceId}/plan")
    @Transactional
    Map<String, Plan> changePlan(@PathVariable Long workspaceId, @Valid @RequestBody PlanChange request, Principal user) {
        Membership membership = memberships.findByWorkspace_IdAndUser_Username(workspaceId, user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        require(membership.getRole(), Permission.MANAGE_WORKSPACE);
        membership.getWorkspace().changePlan(request.plan());
        return Map.of("plan", request.plan());
    }

    /** Per-tenant setting, owner only; applies from the next Run. */
    @PutMapping("/workspaces/{workspaceId}/guests-may-run")
    @Transactional
    Map<String, Boolean> guestsMayRun(@PathVariable Long workspaceId, @Valid @RequestBody GuestRunning request, Principal user) {
        Membership membership = memberships.findByWorkspace_IdAndUser_Username(workspaceId, user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        require(membership.getRole(), Permission.MANAGE_WORKSPACE);
        membership.getWorkspace().letGuestsRun(request.allowed());
        return Map.of("guestsMayRun", request.allowed());
    }

    /** Hiding a board also disconnects guests that are watching it, so they stop getting its changes at once. */
    @PutMapping("/boards/{boardId}/guest-visible")
    @Transactional
    Map<String, Boolean> guestVisible(@PathVariable Long boardId, @Valid @RequestBody GuestVisibility request, Principal user) {
        Board board = access(boardId, user, Permission.MANAGE_BOARDS).board();
        board.showToGuests(request.visible());
        if (!request.visible()) {
            // after the commit, so the sockets' access check already sees the board as hidden
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sockets.closeSocketsWithoutAccess(boardId);
                }
            });
        }
        return Map.of("guestVisible", request.visible());
    }

    @GetMapping("/boards/{boardId}")
    @Transactional(readOnly = true)
    BoardView board(@PathVariable Long boardId, Principal user) {
        Access access = access(boardId, user, Permission.VIEW);
        Board board = access.board();
        Workspace workspace = access.workspace();
        String inviteCode = access.role().allows(Permission.MANAGE_WORKSPACE) ? workspace.getInviteCode() : null;
        return new BoardView(board.getId(), board.getName(), workspace.getId(), workspace.getName(), access.role(),
                workspace.getPlan(), inviteCode, board.isGuestVisible(), workspace.isGuestsMayRun(),
                elements.findByBoardIdOrderById(boardId));
    }

    @PostMapping("/boards/{boardId}/elements")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    BoardElement addElement(@PathVariable Long boardId, @Valid @RequestBody ElementRequest r, Principal user) {
        Board board = access(boardId, user, Permission.EDIT).board();
        requireValidKindFields(r.type(), r);
        BoardElement element = new BoardElement(board, r.type(), 0, 0, 20, 20, null);
        element.useLanguage(r.language()); // only on create: a Java block does not turn into a Python one
        element.moveToLayer(elements.topLayer(boardId) + 1); // a new element starts on top
        apply(element, r, boardId);
        elements.save(element);
        sockets.publish(boardId, Map.of("type", "upsert", "element", element));
        return element;
    }

    @PutMapping("/boards/{boardId}/elements/{elementId}")
    @Transactional
    BoardElement updateElement(@PathVariable Long boardId, @PathVariable Long elementId,
                               @Valid @RequestBody ElementRequest r, Principal user) {
        BoardElement element = accessibleElement(boardId, elementId, user, Permission.EDIT);
        requireValidKindFields(element.getType(), r);
        apply(element, r, boardId);
        sockets.publish(boardId, Map.of("type", "upsert", "element", element));
        return element;
    }

    /** Puts the element above all others on the board; everyone gets the new layer through the socket.
     * The server picks the number (not the client), so two users never compute it from different states. */
    @PostMapping("/boards/{boardId}/elements/{elementId}/front")
    @Transactional
    BoardElement bringToFront(@PathVariable Long boardId, @PathVariable Long elementId, Principal user) {
        BoardElement element = accessibleElement(boardId, elementId, user, Permission.EDIT);
        // The client asks only when the element is not alone on top, so a click never needs a second check here.
        element.moveToLayer(elements.topLayer(boardId) + 1);
        sockets.publish(boardId, Map.of("type", "upsert", "element", element));
        return element;
    }

    @DeleteMapping("/boards/{boardId}/elements/{elementId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void deleteElement(@PathVariable Long boardId, @PathVariable Long elementId, Principal user) {
        elements.delete(accessibleElement(boardId, elementId, user, Permission.EDIT));
        sockets.publish(boardId, Map.of("type", "delete", "id", elementId));
    }

    /** Not transactional on purpose: execution may take ~25 s and must not hold a DB connection. */
    @PostMapping("/boards/{boardId}/elements/{elementId}/run")
    ExecutionResult run(@PathVariable Long boardId, @PathVariable Long elementId, Principal user) {
        Workspace workspace = access(boardId, user, Permission.RUN).workspace();
        BoardElement element = elements.findByIdAndBoardId(elementId, boardId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (element.getType() != ElementType.CODE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Only code elements can be run");
        }
        ExecutionResult result = execution.execute(element.getLanguage().name(), element.getContent(), quotaOf(workspace));
        // Reload: the code may have been edited while it ran; only the result columns are ours to change.
        elements.findByIdAndBoardId(elementId, boardId).ifPresent(fresh -> {
            fresh.recordRun(result);
            elements.save(fresh);
            sockets.publish(boardId, Map.of("type", "upsert", "element", fresh));
        });
        return result;
    }

    /** A SHAPE needs a known kind, an ARROW needs its end point; other types ignore these fields. */
    private static void requireValidKindFields(ElementType type, ElementRequest r) {
        // Set.of(...).contains(null) throws, hence the explicit null check
        if (type == ElementType.SHAPE && (r.shape() == null || !SHAPE_KINDS.contains(r.shape()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Shape must be one of " + SHAPE_KINDS);
        }
        if (type == ElementType.ARROW && (r.endX() == null || r.endY() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Arrow needs endX and endY");
        }
    }

    private void apply(BoardElement element, ElementRequest r, Long boardId) {
        ElementType type = element.getType();
        element.update(r.x(), r.y(), r.width(), r.height(), r.content(),
                type == ElementType.SHAPE ? r.shape() : null,
                type == ElementType.ARROW ? r.endX() : null,
                type == ElementType.ARROW ? r.endY() : null);
        boolean arrow = type == ElementType.ARROW;
        element.attach(arrow ? attachable(r.startId(), boardId) : null, arrow ? attachable(r.endId(), boardId) : null);
    }

    /** An arrow end may only point at a non-arrow element of the same board (never another tenant's element). */
    private Long attachable(Long targetId, Long boardId) {
        if (targetId == null) {
            return null;
        }
        return elements.findByIdAndBoardId(targetId, boardId).filter(t -> t.getType() != ElementType.ARROW)
                .map(BoardElement::getId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Arrow can only attach to an element of this board"));
    }

    /** Not a member: 404 (the board might as well not exist). A member without the permission: 403. */
    private Access access(Long boardId, Principal user, Permission needed) {
        Board board = boards.findAccessible(boardId, user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Membership membership = memberships.findByWorkspace_IdAndUser_Username(board.getWorkspace().getId(), user.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        Workspace workspace = membership.getWorkspace();
        if (!workspace.allows(membership.getRole(), needed)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Role " + membership.getRole() + " may not " + needed);
        }
        return new Access(board, workspace, membership.getRole());
    }

    /** The workspace's plan, translated into the execution engine's terms. */
    private TenantQuota quotaOf(Workspace workspace) {
        PlanProperties.PlanLimits limits = plans.of(workspace.getPlan());
        return new TenantQuota("workspace-" + workspace.getId(), limits.runTimeout(), limits.maxConcurrent());
    }

    private static void require(WorkspaceRole role, Permission needed) {
        if (!role.allows(needed)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Role " + role + " may not " + needed);
        }
    }

    private BoardElement accessibleElement(Long boardId, Long elementId, Principal user, Permission needed) {
        access(boardId, user, needed);
        return elements.findByIdAndBoardId(elementId, boardId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
