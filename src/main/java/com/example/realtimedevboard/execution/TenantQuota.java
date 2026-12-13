package com.example.realtimedevboard.execution;

import java.time.Duration;

/**
 * Vieno tenant'o ribos (šioje aplikacijoje: darbo erdvės, pagal jos planą). Vykdymo modulis mato tik
 * raktą ir skaičius, todėl nepriklauso nuo darbo erdvių, rolių ir planų.
 *
 * @param tenant         raktas, pagal kurį skaičiuojama lygiagretumo riba, pvz. "workspace-3"
 * @param runTimeout     vykdymo laiko riba; niekada ne daugiau nei sandbox riba application.properties
 * @param maxConcurrent  kiek programų šis tenant'as gali vykdyti vienu metu
 */
public record TenantQuota(String tenant, Duration runTimeout, int maxConcurrent) {
}
