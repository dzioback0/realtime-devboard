package com.example.realtimedevboard;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Mūsų pačių atmetimai (ResponseStatusException, pvz. „Your plan allows 2 program(s) at a time“) pasiekia klientą
 * kartu su priežastimi, kad puslapis galėtų paaiškinti žmogui, kas nutiko. Tik šie: netikėtų klaidų tekstus
 * Spring Boot pagal nutylėjimą slepia, ir taip lieka.
 */
@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        String reason = e.getReason() == null ? "" : e.getReason();
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("status", e.getStatusCode().value(), "message", reason));
    }
}
