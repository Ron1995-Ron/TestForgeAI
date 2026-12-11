package com.testforge.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Agent limits bound from {@code testforge.agent.*} (B-009, FR-023, FR-029).
 */
@ConfigurationProperties("testforge.agent")
public record AgentProperties(
        @DefaultValue("10") int maxToolCalls,
        @DefaultValue("32768") int maxDomBytes) {

    public AgentProperties {
        if (maxToolCalls < 1) {
            throw new IllegalArgumentException("testforge.agent.max-tool-calls must be at least 1");
        }
        if (maxDomBytes < 1024) {
            throw new IllegalArgumentException("testforge.agent.max-dom-bytes must be at least 1024");
        }
    }
}
