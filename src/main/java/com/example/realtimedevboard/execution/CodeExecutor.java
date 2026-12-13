package com.example.realtimedevboard.execution;

import java.time.Duration;

/**
 * Strategy: one implementation per language. ExecutionService picks it by {@link #language()};
 * adding a language means adding one class, not changing the service.
 */
public interface CodeExecutor {

    Language language();

    /** @param runTimeout already capped by ExecutionService at the sandbox limit */
    ExecutionResult execute(String code, Duration runTimeout);
}
