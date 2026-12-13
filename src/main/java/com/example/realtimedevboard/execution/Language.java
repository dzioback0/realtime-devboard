package com.example.realtimedevboard.execution;

import java.util.Locale;
import java.util.Optional;

/** Languages the Code Execution Engine can run; each one has its own {@link CodeExecutor}. */
public enum Language {
    JAVA,
    PYTHON;

    /** "java", "Python", ... ; empty for anything unknown. */
    public static Optional<Language> parse(String name) {
        if (name == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(name.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
