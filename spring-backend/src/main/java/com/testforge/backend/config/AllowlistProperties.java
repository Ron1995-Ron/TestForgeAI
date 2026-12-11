package com.testforge.backend.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Hosts that DOM inspection may reach, in addition to the loopback hosts that are always allowed
 * (B-009, FR-022, C-35). Bound from {@code testforge.allowlist.hosts}.
 */
@ConfigurationProperties("testforge.allowlist")
public record AllowlistProperties(@DefaultValue List<String> hosts) {

    public AllowlistProperties {
        hosts = hosts == null ? List.of() : List.copyOf(hosts);
    }
}
