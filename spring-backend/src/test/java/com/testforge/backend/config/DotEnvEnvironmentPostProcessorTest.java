package com.testforge.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

/**
 * Key loading from {@code .env} (C-30). {@link MockEnvironment} is used so the shell's real
 * {@code OPENROUTER_API_KEY} cannot change the result.
 */
class DotEnvEnvironmentPostProcessorTest {

    @TempDir
    Path dir;

    @Test
    void readsOnlyTheKeyAndHandlesCommentsExportAndQuotes() {
        Map<String, Object> values = new HashMap<>();
        DotEnvEnvironmentPostProcessor.parseLine("# a comment", values);
        DotEnvEnvironmentPostProcessor.parseLine("OTHER_SECRET=should-not-load", values);
        DotEnvEnvironmentPostProcessor.parseLine("export OPENROUTER_API_KEY=\"quoted-value\"", values);
        assertThat(values).containsOnlyKeys("OPENROUTER_API_KEY");
        assertThat(values.get("OPENROUTER_API_KEY")).isEqualTo("quoted-value");
    }

    @Test
    void emptyValueIsIgnored() {
        Map<String, Object> values = new HashMap<>();
        DotEnvEnvironmentPostProcessor.parseLine("OPENROUTER_API_KEY=", values);
        assertThat(values).isEmpty();
    }

    @Test
    void loadsTheKeyFromTheFirstCandidateThatExists() throws IOException {
        Path env = dir.resolve(".env");
        Files.writeString(env, "OPENROUTER_API_KEY=file-value\n");
        MockEnvironment environment = new MockEnvironment();

        new DotEnvEnvironmentPostProcessor(List.of(dir.resolve("missing.env"), env))
                .postProcessEnvironment(environment, null);

        assertThat(environment.getProperty("OPENROUTER_API_KEY")).isEqualTo("file-value");
    }

    @Test
    void aRealEnvironmentVariableWinsOverTheFile() throws IOException {
        Path env = dir.resolve(".env");
        Files.writeString(env, "OPENROUTER_API_KEY=file-value\n");
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(
                new MapPropertySource("systemEnvironment", Map.of("OPENROUTER_API_KEY", "env-value")));

        new DotEnvEnvironmentPostProcessor(List.of(env)).postProcessEnvironment(environment, null);

        assertThat(environment.getProperty("OPENROUTER_API_KEY")).isEqualTo("env-value");
    }

    @Test
    void missingFileLeavesTheKeyUnset() {
        MockEnvironment environment = new MockEnvironment();

        new DotEnvEnvironmentPostProcessor(List.of(dir.resolve("absent.env")))
                .postProcessEnvironment(environment, null);

        assertThat(environment.getProperty("OPENROUTER_API_KEY")).isNull();
    }
}
