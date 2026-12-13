package com.example.realtimedevboard;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Our own refusals (ResponseStatusException, e.g. "Your plan allows 2 program(s) at a time") reach the client with
 * their reason, so the page can tell the person what happened. Only these: Spring Boot's default error body keeps
 * the messages of unexpected exceptions hidden, and that stays so.
 */
@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        String reason = e.getReason() == null ? "" : e.getReason();
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("status", e.getStatusCode().value(), "message", reason));
    }
}
