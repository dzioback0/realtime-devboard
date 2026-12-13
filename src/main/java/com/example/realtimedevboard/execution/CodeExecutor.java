package com.example.realtimedevboard.execution;

import java.time.Duration;

/**
 * Strategy: viena implementacija kiekvienai kalbai. ExecutionService ją parenka pagal {@link #language()};
 * nauja kalba yra viena nauja klasė, servisą keisti nereikia.
 */
public interface CodeExecutor {

    Language language();

    /** @param runTimeout ExecutionService jau apribojo iki sandbox ribos */
    ExecutionResult execute(String code, Duration runTimeout);
}
