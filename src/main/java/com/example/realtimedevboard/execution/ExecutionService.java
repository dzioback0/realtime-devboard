package com.example.realtimedevboard.execution;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Code Execution Engine įėjimo taškas: kalbos patikra, užklausos dydžio ir lygiagretumo ribos.
 * Galioja dvi lygiagretumo ribos: viso serverio (max-concurrent) ir, jei duotas {@link TenantQuota},
 * paties tenant'o plano riba, kad viena komanda negalėtų užimti visų vietų.
 */
@Service
public class ExecutionService {

    private final Map<Language, CodeExecutor> executors = new EnumMap<>(Language.class);
    private final ExecutionProperties limits;
    private final Semaphore slots;
    /** Kiekvienam tenant'ui atskirai; rakte yra ir riba, todėl pakeitus planą nauji paleidimai skaičiuojami naujame semafore. */
    private final Map<String, Semaphore> tenantSlots = new ConcurrentHashMap<>();

    /** Spring perduoda visus CodeExecutor bean'us (Java, Python, ...). */
    public ExecutionService(List<CodeExecutor> executors, ExecutionProperties limits) {
        executors.forEach(e -> this.executors.put(e.language(), e));
        this.limits = limits;
        this.slots = new Semaphore(limits.maxConcurrent());
    }

    /** Be tenant'o kvotos: galioja tik viso serverio ribos. */
    public ExecutionResult execute(String language, String code) {
        return execute(language, code, null);
    }

    public ExecutionResult execute(String language, String code, TenantQuota quota) {
        CodeExecutor executor = Language.parse(language).map(executors::get).orElse(null);
        if (executor == null) {
            return ExecutionResult.of(ExecutionStatus.UNSUPPORTED_LANGUAGE,
                    "Supported languages: " + executors.keySet() + ", got: " + language);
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
            return executor.execute(code, runTimeout(quota));
        } finally {
            slots.release();
            if (tenant != null) {
                tenant.release();
            }
        }
    }

    /** Planas gali vykdymo laiką tik sutrumpinti (palyginti su sandbox riba), bet niekada nepailgina. */
    Duration runTimeout(TenantQuota quota) {
        if (quota == null || quota.runTimeout().compareTo(limits.runTimeout()) > 0) {
            return limits.runTimeout();
        }
        return quota.runTimeout();
    }
}
