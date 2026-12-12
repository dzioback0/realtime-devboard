package com.example.realtimedevboard.execution;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ExecutionServiceTest {

    private final DockerJavaExecutor executor = mock(DockerJavaExecutor.class);
    private final ExecutionService service = new ExecutionService(executor, DockerJavaExecutorTest.LIMITS);

    @Test
    void unsupportedLanguageIsNeverExecuted() {
        assertThat(service.execute("python", "print('x')").status()).isEqualTo(ExecutionStatus.UNSUPPORTED_LANGUAGE);
        verifyNoInteractions(executor);
    }

    @Test
    void oversizedCodeIsRejectedWith413() {
        assertThatThrownBy(() -> service.execute("java", "x".repeat(65537)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE));
        verifyNoInteractions(executor);
    }

    @Test
    void concurrentExecutionsAreLimited() throws Exception {
        CountDownLatch running = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        when(executor.execute(anyString(), any(Duration.class))).thenAnswer(inv -> {
            running.countDown();
            release.await();
            return ExecutionResult.of(ExecutionStatus.SUCCESS, "ok");
        });
        Thread a = Thread.ofVirtual().start(() -> service.execute("java", "a"));
        Thread b = Thread.ofVirtual().start(() -> service.execute("java", "b"));
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> service.execute("java", "c"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        release.countDown();
        a.join();
        b.join();
        when(executor.execute(anyString(), any(Duration.class))).thenReturn(ExecutionResult.of(ExecutionStatus.SUCCESS, "ok"));
        assertThat(service.execute("java", "d").status()).isEqualTo(ExecutionStatus.SUCCESS);
    }

    @Test
    void planCanShortenButNeverLengthenTheRunTimeout() {
        assertThat(service.runTimeout(null)).isEqualTo(Duration.ofSeconds(7));
        assertThat(service.runTimeout(new TenantQuota("workspace-1", Duration.ofSeconds(5), 1))).isEqualTo(Duration.ofSeconds(5));
        assertThat(service.runTimeout(new TenantQuota("workspace-1", Duration.ofSeconds(60), 1))).isEqualTo(Duration.ofSeconds(7));
    }

    @Test
    void tenantLimitIsCountedPerWorkspace() throws Exception {
        ExecutionResult ok = ExecutionResult.of(ExecutionStatus.SUCCESS, "ok");
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(executor.execute(eq("slow"), any(Duration.class))).thenAnswer(inv -> {
            running.countDown();
            release.await();
            return ok;
        });
        when(executor.execute(eq("fast"), any(Duration.class))).thenReturn(ok);
        TenantQuota free = new TenantQuota("workspace-1", Duration.ofSeconds(5), 1);

        Thread slow = Thread.ofVirtual().start(() -> service.execute("java", "slow", free));
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        // the same workspace has used its only slot
        assertThatThrownBy(() -> service.execute("java", "fast", free))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        // another workspace is not blocked by it (the server still has a free slot)
        assertThat(service.execute("java", "fast", new TenantQuota("workspace-2", Duration.ofSeconds(5), 1)).status())
                .isEqualTo(ExecutionStatus.SUCCESS);

        release.countDown();
        slow.join();
        assertThat(service.execute("java", "fast", free).status()).isEqualTo(ExecutionStatus.SUCCESS);
    }
}
