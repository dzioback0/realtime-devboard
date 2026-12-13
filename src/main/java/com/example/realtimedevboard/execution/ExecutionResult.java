package com.example.realtimedevboard.execution;

/**
 * @param exitCode paskutinio įvykdyto žingsnio (kompiliavimo / patikros arba vykdymo) exit kodas; null, jei žingsnis nesibaigė
 * @param message  žmogui suprantamas būsenos paaiškinimas (kuri riba, kuris etapas)
 */
public record ExecutionResult(ExecutionStatus status, String stdout, String stderr,
                              Integer exitCode, long durationMs, String message) {

    static ExecutionResult of(ExecutionStatus status, String message) {
        return new ExecutionResult(status, "", "", null, 0, message);
    }
}
