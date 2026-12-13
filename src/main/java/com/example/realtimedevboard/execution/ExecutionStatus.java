package com.example.realtimedevboard.execution;

public enum ExecutionStatus {
    SUCCESS,
    COMPILATION_ERROR,
    RUNTIME_ERROR,
    TIMEOUT,
    MEMORY_LIMIT_EXCEEDED,
    OUTPUT_LIMIT_EXCEEDED,
    UNSUPPORTED_LANGUAGE,
    /** Sugedo sandbox infrastruktūra (nėra Docker, konteineris nepasileido...). Niekada nerodoma kaip sėkmė. */
    EXECUTION_ERROR
}
