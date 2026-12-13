package com.example.realtimedevboard.execution;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.example.realtimedevboard.execution.DockerSandboxIT.docker;
import static org.assertj.core.api.Assertions.assertThat;

/** Python in real containers with the same limits as Java (see DockerSandboxIT for the full Java set). */
class PythonSandboxIT {

    static final String IMAGE = "python:3.13-slim";
    static final DockerPythonExecutor executor = new DockerPythonExecutor(DockerJavaExecutorTest.LIMITS, IMAGE);

    @BeforeAll
    static void imageAvailable() throws Exception {
        assertThat(docker("version", "--format", "{{.Server.Version}}").exit()).isZero();
        if (docker("image", "inspect", IMAGE).exit() != 0) {
            assertThat(docker("pull", IMAGE).exit()).as("pull " + IMAGE).isZero();
        }
    }

    @AfterEach
    void noJobContainerLeftBehind() throws Exception {
        assertThat(docker("ps", "-aq", "--filter", "label=" + DockerSandboxExecutor.LABEL).out().strip()).isEmpty();
    }

    static ExecutionResult run(String code) {
        return executor.execute(code, DockerJavaExecutorTest.LIMITS.runTimeout());
    }

    @Test
    void helloWorld() {
        ExecutionResult r = run("print('Hello from Python')\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(r.stdout()).isEqualTo("Hello from Python\n");
    }

    @Test
    void syntaxErrorStopsBeforeRunning() {
        ExecutionResult r = run("print('side effect')\nprint(\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.COMPILATION_ERROR);
        assertThat(r.stdout()).isEmpty();
        assertThat(r.stderr()).contains("SyntaxError");
    }

    @Test
    void exceptionIsARuntimeError() {
        ExecutionResult r = run("print(1 / 0)\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.RUNTIME_ERROR);
        assertThat(r.stderr()).contains("ZeroDivisionError");
    }

    @Test
    void endlessLoopIsStoppedByTheTenantTimeout() {
        ExecutionResult r = executor.execute("while True:\n    pass\n", Duration.ofSeconds(2));
        assertThat(r.status()).isEqualTo(ExecutionStatus.TIMEOUT);
        assertThat(r.durationMs()).isLessThan(15_000);
    }

    @Test
    void noNetwork() {
        ExecutionResult r = run("import socket\nsocket.create_connection(('1.1.1.1', 80), timeout=2)\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.RUNTIME_ERROR);
        assertThat(r.stderr()).contains("OSError");
    }

    @Test
    void cannotWriteOutsideWork() {
        ExecutionResult r = run("open('/usr/x.txt', 'w').write('x')\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.RUNTIME_ERROR);
    }

    @Test
    void memoryLimitHolds() {
        ExecutionResult r = run("data = b'x' * (1024 * 1024 * 1024)\nprint(len(data))\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.MEMORY_LIMIT_EXCEEDED);
    }
}
