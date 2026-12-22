package com.ndrrescue.web;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness endpoint for Render and the external pingers.
 * Deliberately has no dependencies: it must never touch the database (that would wake Neon
 * on every ping and burn CU-hours) or any other external system.
 */
@RestController
class HealthController {

    private static final Map<String, String> UP = Map.of("status", "up");

    @GetMapping("/health")
    ResponseEntity<Map<String, String>> health() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(UP);
    }
}
