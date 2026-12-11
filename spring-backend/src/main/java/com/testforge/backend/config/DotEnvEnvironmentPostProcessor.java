package com.testforge.backend.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Reads {@code OPENROUTER_API_KEY} from an uncommitted {@code .env} file when the environment does not
 * provide it (C-30, CLAUDE.md "OpenRouter Setup Rules").
 *
 * <p>Only that one variable is loaded, so the rest of the file never reaches the environment. The source
 * is added last, so a real environment variable always wins. The value is never logged. A missing or
 * unreadable file is ignored, and the key check then reports KEY_MISSING (FR-032).
 *
 * <p>Looked up in the working directory first, then its parent. The backend is usually started from
 * {@code spring-backend/}, and the repository-root {@code .env} is one level up.
 */
public class DotEnvEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String KEY = "OPENROUTER_API_KEY";
    static final String SOURCE_NAME = "dotenv";

    private static final Logger log = LoggerFactory.getLogger(DotEnvEnvironmentPostProcessor.class);
    private static final List<Path> DEFAULT_CANDIDATES = List.of(Path.of(".env"), Path.of("..", ".env"));

    private final List<Path> candidates;

    /** Used by Spring Boot through {@code META-INF/spring.factories}. */
    public DotEnvEnvironmentPostProcessor() {
        this(DEFAULT_CANDIDATES);
    }

    DotEnvEnvironmentPostProcessor(List<Path> candidates) {
        this.candidates = List.copyOf(candidates);
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Path file = candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
        if (file == null) {
            return;
        }
        Map<String, Object> values = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                parseLine(line, values);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("could not read the .env file errorType={}", e.getClass().getSimpleName());
            return;
        }
        if (values.isEmpty()) {
            return;
        }
        environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, values));
        log.info("{} loaded from a .env file (value not logged)", KEY);
    }

    /** Accepts {@code KEY=value}, optional {@code export } prefix, and single or double quotes. */
    static void parseLine(String raw, Map<String, Object> into) {
        String line = raw.strip();
        if (line.isEmpty() || line.startsWith("#")) {
            return;
        }
        if (line.startsWith("export ")) {
            line = line.substring("export ".length()).strip();
        }
        int eq = line.indexOf('=');
        if (eq <= 0) {
            return;
        }
        String name = line.substring(0, eq).strip();
        if (!KEY.equals(name)) {
            return;
        }
        String value = line.substring(eq + 1).strip();
        if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"))) {
            value = value.substring(1, value.length() - 1);
        }
        if (!value.isEmpty()) {
            into.put(KEY, value);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
