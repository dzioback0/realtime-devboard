package com.example.realtimedevboard.execution;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.example.realtimedevboard.execution.DockerSandboxIT.docker;
import static org.assertj.core.api.Assertions.assertThat;

/** Python tikruose konteineriuose su tomis pačiomis ribomis kaip Java (visas Java rinkinys yra DockerSandboxIT). */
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
        ExecutionResult r = executor.execute("print('start', flush=True)\nwhile True:\n    pass\n", Duration.ofSeconds(2));
        assertThat(r.status()).as(r.toString()).isEqualTo(ExecutionStatus.TIMEOUT);
        assertThat(r.stdout()).contains("start"); // programa tikrai veikė, kol buvo sustabdyta
        assertThat(r.message()).contains("exceeded 2 s"); // tenant'o 2 s, ne sandbox'o 7 s
        assertThat(r.durationMs()).isBetween(2_000L, 15_000L);
    }

    @Test
    void noNetwork() {
        ExecutionResult r = run("""
                import socket
                print('interfaces', sorted(name for _, name in socket.if_nameindex()))
                for host in ('1.1.1.1', 'host.docker.internal', '172.17.0.1'):
                    try:
                        socket.create_connection((host, 80), timeout=2)
                        print('CONNECTED', host)
                    except OSError as e:
                        print('blocked', host, type(e).__name__)
                """);
        assertThat(r.status()).as(r.toString()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(r.stdout()).contains("interfaces ['lo']", "blocked 1.1.1.1", "blocked host.docker.internal",
                "blocked 172.17.0.1").doesNotContain("CONNECTED");
    }

    @Test
    void cannotWriteOutsideWork() {
        ExecutionResult r = run("""
                open('/work/ok.txt', 'w').write('temp')
                print('work ok', open('/work/ok.txt').read())
                for path in ('/usr/evil.txt', '/etc/evil.txt', '/evil.txt'):
                    try:
                        open(path, 'w').write('x')
                        print('WROTE', path)
                    except OSError as e:
                        print('denied', path, type(e).__name__)
                """);
        assertThat(r.status()).as(r.toString()).isEqualTo(ExecutionStatus.SUCCESS);
        assertThat(r.stdout()).contains("work ok temp", "denied /usr/evil.txt", "denied /etc/evil.txt", "denied /evil.txt")
                .doesNotContain("WROTE");
    }

    @Test
    void memoryLimitHolds() {
        ExecutionResult r = run("data = b'x' * (1024 * 1024 * 1024)\nprint(len(data))\n");
        assertThat(r.status()).isEqualTo(ExecutionStatus.MEMORY_LIMIT_EXCEEDED);
    }
}
