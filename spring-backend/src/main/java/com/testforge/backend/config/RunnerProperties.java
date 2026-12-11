package com.testforge.backend.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Generated-test execution limits bound from {@code testforge.runner.*} (FR-027, FR-028).
 */
@ConfigurationProperties("testforge.runner")
public record RunnerProperties(
        @DefaultValue("120s") Duration timeout,
        @DefaultValue("200000") int maxOutputChars) {

    public RunnerProperties {
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("testforge.runner.timeout must be positive");
        }
        if (maxOutputChars < 1) {
            throw new IllegalArgumentException("testforge.runner.max-output-chars must be positive");
        }
    }
}
