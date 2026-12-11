package com.testforge.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

/**
 * B-065: the server binds to loopback on port 8090 (FR-033, C-37). Offline: the YAML is read from the classpath,
 * so no context and no network are needed. Every profile file is checked too, so a profile cannot widen the bind.
 */
class BindAddressTest {

    static final String LOOPBACK = "127.0.0.1";
    static final String PORT = "8090";

    @Test
    void defaultConfigBindsToLoopbackOnPort8090() {
        Properties props = load("application.yml");

        assertThat(props.getProperty("server.address")).isEqualTo(LOOPBACK);
        assertThat(props.getProperty("server.port")).isEqualTo(PORT);
    }

    @Test
    void profileCannotOverrideTheLoopbackAddress() {
        Properties fallback = load("application-fallback.yml");

        // A profile may omit the setting (inherit loopback) but must not set any other address.
        if (fallback.containsKey("server.address")) {
            assertThat(fallback.getProperty("server.address")).isEqualTo(LOOPBACK);
        }
        if (fallback.containsKey("server.port")) {
            assertThat(fallback.getProperty("server.port")).isEqualTo(PORT);
        }
    }

    private static Properties load(String resource) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(resource));
        Properties props = yaml.getObject();
        assertThat(props).as("%s must parse", resource).isNotNull();
        return props;
    }
}
