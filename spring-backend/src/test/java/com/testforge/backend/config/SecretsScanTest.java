package com.testforge.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * B-066: no OpenRouter key appears in the backend's sources or resources, and .env stays out of git (C-30, SC-009,
 * FR-032). Offline. Surefire runs tests in the module directory, so the paths below are relative to spring-backend/.
 */
class SecretsScanTest {

    // OpenRouter keys are "sk-or-v1-" followed by hex. Fixtures use non-hex text, so a hit is a real-looking key.
    static final Pattern KEY_SHAPE = Pattern.compile("sk-or-v1-[0-9a-f]{32,}");
    static final String ENV_KEY = "OPENROUTER_API_KEY";

    @Test
    void noKeyShapedValueAppearsInSourcesOrResources() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path file : scannedFiles()) {
            String text = read(file);
            if (text != null && KEY_SHAPE.matcher(text).find()) {
                hits.add(file.toString());
            }
        }
        assertThat(hits).as("files with a key-shaped value").isEmpty();
    }

    @Test
    void theValueOfTheEnvironmentKeyAppearsInNoScannedFile() throws IOException {
        String key = System.getenv(ENV_KEY);
        if (key == null || key.length() < 8) {
            // No key is set on this machine, so there is no value to search for. The shape check above still runs.
            return;
        }
        List<String> hits = new ArrayList<>();
        for (Path file : scannedFiles()) {
            String text = read(file);
            if (text != null && text.contains(key)) {
                hits.add(file.toString());
            }
        }
        assertThat(hits).as("files that contain the OPENROUTER_API_KEY value").isEmpty();
    }

    @Test
    void dotEnvIsIgnoredByGit() throws IOException {
        Path gitignore = Path.of("..", ".gitignore");
        assertThat(Files.exists(gitignore)).as("repository .gitignore").isTrue();
        List<String> lines = Files.readAllLines(gitignore);
        assertThat(lines.stream().map(String::trim)).contains(".env");
    }

    private static List<Path> scannedFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(Path.of("src"))) {
            walk.filter(Files::isRegularFile).forEach(files::add);
        }
        files.add(Path.of("pom.xml"));
        files.add(Path.of("compose.yaml"));
        return files;
    }

    private static String read(Path file) throws IOException {
        try {
            return Files.readString(file);
        } catch (MalformedInputException binary) {
            return null; // not text, so it cannot hold a readable key
        }
    }
}
