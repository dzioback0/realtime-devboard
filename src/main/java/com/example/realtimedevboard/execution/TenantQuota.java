package com.example.realtimedevboard.execution;

import java.time.Duration;

/**
 * Limits of one tenant (in this app: a workspace, decided by its plan). The execution engine only sees
 * a key and numbers, so it stays independent of workspaces, roles and plans.
 *
 * @param tenant         key the concurrency limit is counted per, e.g. "workspace-3"
 * @param runTimeout     run time limit; never more than the sandbox limit in application.properties
 * @param maxConcurrent  programs this tenant may run at the same time
 */
public record TenantQuota(String tenant, Duration runTimeout, int maxConcurrent) {
}
