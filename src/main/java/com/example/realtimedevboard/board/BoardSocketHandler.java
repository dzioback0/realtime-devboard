package com.example.realtimedevboard.board;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.security.Principal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /ws/boards/{boardId}: server-to-client change notifications for one board.
 * The handshake is allowed only for members of the board's workspace (the subscription is fixed per
 * connection). The channel is read-only: all changes go through the authorized REST API,
 * so any client message closes the connection.
 */
@Component
public class BoardSocketHandler extends TextWebSocketHandler implements HandshakeInterceptor {

    private static final Logger log = LoggerFactory.getLogger(BoardSocketHandler.class);
    private static final String BOARD_ID = "boardId";
    /** Application-defined close code (4000-4999); the client then reloads its list of boards. */
    static final CloseStatus HIDDEN_FROM_GUESTS = new CloseStatus(4403, "Board is no longer shared with guests");

    private final BoardRepository boards;
    private final JsonMapper json;
    private final Map<Long, Map<String, WebSocketSession>> sessionsByBoard = new ConcurrentHashMap<>();

    public BoardSocketHandler(BoardRepository boards, JsonMapper json) {
        this.boards = boards;
        this.json = json;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                                   Map<String, Object> attributes) {
        Principal user = request.getPrincipal();
        String path = request.getURI().getPath();
        Long boardId;
        try {
            boardId = Long.valueOf(path.substring(path.lastIndexOf('/') + 1));
        } catch (NumberFormatException e) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        if (user == null || boards.findAccessible(boardId, user.getName()).isEmpty()) {
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(BOARD_ID, boardId);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler, Exception e) {
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, 5_000, 1024 * 1024);
        sessionsByBoard.computeIfAbsent(boardId(session), id -> new ConcurrentHashMap<>()).put(session.getId(), safe);
        // The board may have been hidden between the handshake and this point (closeSocketsWithoutAccess ran
        // before this socket was in the map): check once more now that it is registered.
        closeIfNoAccess(safe);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        session.close(CloseStatus.POLICY_VIOLATION.withReason("Read-only channel, use the REST API"));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Map<String, WebSocketSession> sessions = sessionsByBoard.get(boardId(session));
        if (sessions != null) {
            sessions.remove(session.getId());
        }
    }

    public void publish(Long boardId, Object event) {
        Map<String, WebSocketSession> sessions = sessionsByBoard.get(boardId);
        if (sessions == null) {
            return;
        }
        TextMessage message = new TextMessage(json.writeValueAsString(event));
        for (WebSocketSession session : sessions.values()) {
            try {
                session.sendMessage(message);
            } catch (IOException | RuntimeException e) {
                log.debug("Dropping message to closed socket {}: {}", session.getId(), e.getMessage());
            }
        }
    }

    /** After a board was hidden from guests: closes every socket whose user may no longer see the board.
     * Asks the same query as the handshake, so it needs no own idea of who is a guest. */
    public void closeSocketsWithoutAccess(Long boardId) {
        Map<String, WebSocketSession> sessions = sessionsByBoard.get(boardId);
        if (sessions != null) {
            sessions.values().forEach(this::closeIfNoAccess);
        }
    }

    private void closeIfNoAccess(WebSocketSession session) {
        Principal user = session.getPrincipal();
        if (user != null && boards.findAccessible(boardId(session), user.getName()).isPresent()) {
            return;
        }
        try {
            session.close(HIDDEN_FROM_GUESTS);
        } catch (IOException | RuntimeException e) {
            log.debug("Could not close socket {}: {}", session.getId(), e.getMessage());
        }
    }

    private static Long boardId(WebSocketSession session) {
        return (Long) session.getAttributes().get(BOARD_ID);
    }
}
