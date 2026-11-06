package com.barobom.backend.system;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposes a non-sensitive service identifier; dependency readiness is owned by Actuator. */
@RestController
@RequestMapping("/api/v1/system")
public class SystemController {
    @GetMapping("/info")
    public Map<String, String> info() {
        return Map.of("service", "barobom-backend", "version", "0.1.0");
    }
}
