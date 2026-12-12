package com.example.realtimedevboard.execution;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Entry point of the Code Execution Engine: language check, request size and concurrency limits.
 * Two concurrency limits apply: the whole server (max-concurrent) and, when a {@link TenantQuota} is given,
 * the tenant's own plan limit, so one team cannot take every slot.
 */
@Service
public class ExecutionService {

    private final DockerJavaExecutor javaExecutor;
    private final ExecutionProperties limits;
    private final Semaphore slots;
    /** Per tenant; the key includes the limit, so after a plan change new runs count against a fresh semaphore. */
    private final Map<String, Semaphore> tenantSlots = new ConcurrentHashMap<>();

    public ExecutionService(DockerJavaExecutor javaExecutor, ExecutionProperties limits) {
        this.javaExecutor = javaExecutor;
        this.limits = limits;
        this.slots = new Semaphore(limits.maxConcurrent());
    }

    /** Without a tenant quota: only the server-wide limits apply. */
    public ExecutionResult execute(String language, String code) {
        return execute(language, code, null);
    }

    public ExecutionResult execute(String language, String code, TenantQuota quota) {
        if (!"java".equalsIgnoreCase(language)) {
            return ExecutionResult.of(ExecutionStatus.UNSUPPORTED_LANGUAGE, "Only Java is supported, got: " + language);
        }
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Code is empty");
        }
        if (code.getBytes(UTF_8).length > limits.maxCodeBytes()) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Code exceeds " + limits.maxCodeBytes() + " bytes");
        }
        Semaphore tenant = quota == null ? null
                : tenantSlots.computeIfAbsent(quota.tenant() + "#" + quota.maxConcurrent(), k -> new Semaphore(quota.maxConcurrent()));
        if (tenant != null && !tenant.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Your plan allows " + quota.maxConcurrent() + " program(s) at a time, try again shortly");
        }
        if (!slots.tryAcquire()) {
            if (tenant != null) {
                tenant.release();
            }
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many programs running, try again shortly");
        }
        try {
            return javaExecutor.execute(code, runTimeout(quota));
        } finally {
            slots.release();
            if (tenant != null) {
                tenant.release();
            }
        }
    }

    /** A plan can only make the run time shorter than the sandbox limit, never longer. */
    Duration runTimeout(TenantQuota quota) {
        if (quota == null || quota.runTimeout().compareTo(limits.runTimeout()) > 0) {
            return limits.runTimeout();
        }
        return quota.runTimeout();
    }
}
