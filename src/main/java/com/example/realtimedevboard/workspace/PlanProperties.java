package com.example.realtimedevboard.workspace;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Ką leidžia kiekvienas planas (devboard.plans.free.*, devboard.plans.pro.*). Planui pakeisti kodo keisti nereikia. */
@ConfigurationProperties("devboard.plans")
public record PlanProperties(PlanLimits free, PlanLimits pro) {

    public record PlanLimits(Duration runTimeout, int maxConcurrent) {
    }

    public PlanLimits of(Plan plan) {
        return switch (plan) {
            case FREE -> free;
            case PRO -> pro;
        };
    }
}
