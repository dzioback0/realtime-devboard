package com.example.realtimedevboard.execution;

import com.example.realtimedevboard.execution.DockerSandboxExecutor.Step;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Python-specific decisions without Docker; the shared limits are tested in DockerJavaExecutorTest. */
class DockerPythonExecutorTest {

    private final DockerPythonExecutor executor = new DockerPythonExecutor(DockerJavaExecutorTest.LIMITS, "python:3.13-slim");

    private static Step finished(int exit, String stderr) {
        return new Step(exit, "", stderr, false, false);
    }

    @Test
    void syntaxErrorIsACompilationError() {
        String stderr = "  File \"/work/main.py\", line 1\n    print(\n         ^\nSyntaxError: '(' was never closed\n";
        assertThat(executor.classifyCompile(finished(1, stderr), 0, 10).status()).isEqualTo(ExecutionStatus.COMPILATION_ERROR);
        assertThat(executor.classifyCompile(finished(1, "IndentationError: unexpected indent"), 0, 10).status())
                .isEqualTo(ExecutionStatus.COMPILATION_ERROR);
    }

    @Test
    void validSyntaxGoesOnToRun() {
        assertThat(executor.classifyCompile(finished(0, ""), 0, 10)).isNull();
    }

    @Test
    void otherFailureOfTheSyntaxCheckIsTheSandboxsFault() {
        assertThat(executor.classifyCompile(finished(127, "python3: not found"), 0, 10).status())
                .isEqualTo(ExecutionStatus.EXECUTION_ERROR);
    }

    @Test
    void exceptionIsARuntimeErrorAndMemoryErrorIsAMemoryLimit() {
        assertThat(executor.classifyRun(finished(1, "ZeroDivisionError: division by zero"), 0, 10).status())
                .isEqualTo(ExecutionStatus.RUNTIME_ERROR);
        assertThat(executor.classifyRun(finished(1, "MemoryError"), 0, 10).status())
                .isEqualTo(ExecutionStatus.MEMORY_LIMIT_EXCEEDED);
    }

    @Test
    void runsIsolatedWithoutWritingBytecode() {
        assertThat(executor.runCommand()).containsSubsequence("python3", "-I", "-B", "-u", "/work/main.py");
        assertThat(executor.containerCommand("x")).contains("python:3.13-slim", "--read-only", "--network");
    }
}
