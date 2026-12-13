package com.example.realtimedevboard.execution;

import java.util.Locale;
import java.util.Optional;

/** Kalbos, kurias Code Execution Engine gali vykdyti; kiekviena turi savo {@link CodeExecutor}. */
public enum Language {
    JAVA,
    PYTHON;

    /** "java", "Python", ... ; nežinomai kalbai tuščias. */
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
