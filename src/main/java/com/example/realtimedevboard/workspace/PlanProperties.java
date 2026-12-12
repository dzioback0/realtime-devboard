package com.example.realtimedevboard.workspace;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** What each plan allows (devboard.plans.free.*, devboard.plans.pro.*). Changing a plan needs no code change. */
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
