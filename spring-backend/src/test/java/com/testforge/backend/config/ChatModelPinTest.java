package com.testforge.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.web.ChatController.ChatRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Model pin (B-036, FR-020, C-29). The chat model is exactly {@code anthropic/claude-haiku-5.5}, it is
 * read from one property, and nothing in a request or a bean can change it.
 *
 * <p>Offline: the context starts with a blank key and Chroma autoconfig excluded, so nothing calls
 * OpenRouter (C-38).
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key="
})
class ChatModelPinTest {

    static final String SLUG = "anthropic/claude-haiku-5.5";
    static final String PROPERTY = "spring.ai.openai.chat.options.model";

    @Autowired
    private Environment env;

    @Autowired
    private ChatModel chatModel;

    /** Chroma is excluded here, so the service's VectorStore dependency is satisfied by a mock. */
    @MockitoBean
    private VectorStore vectorStore;

    @Test
    void slugIsExactlyTheApprovedModelInOneProperty() {
        assertThat(env.getProperty(PROPERTY)).isEqualTo(SLUG);
    }

    @Test
    void theRunningChatModelUsesTheSlug() {
        assertThat(chatModel).isInstanceOf(OpenAiChatModel.class);
        OpenAiChatOptions defaults = (OpenAiChatOptions) ((OpenAiChatModel) chatModel).getDefaultOptions();
        assertThat(defaults.getModel()).isEqualTo(SLUG);
    }

    @Test
    void requestCannotCarryAModelField() {
        String[] components = Arrays.stream(ChatRequest.class.getRecordComponents())
                .map(c -> c.getName().toLowerCase())
                .toArray(String[]::new);
        assertThat(components).noneMatch(n -> n.contains("model"));
    }

    @Test
    void slugAppearsOnlyInTheApplicationConfigurationAndNowhereInJavaSource() throws IOException {
        Path root = Path.of("src/main").toAbsolutePath();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String text = Files.readString(file);
                if (text.contains(SLUG)) {
                    assertThat(file.getFileName().toString())
                            .as("slug must be defined in one property only")
                            .isEqualTo("application.yml");
                }
            }
        }
    }
}
