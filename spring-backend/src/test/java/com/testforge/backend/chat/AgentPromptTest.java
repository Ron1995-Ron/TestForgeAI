package com.testforge.backend.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Offline guard for the agent prompt (B-056, FR-024, C-11 to C-16). The generated Test class must read the page
 * address from the system property the runner sets, and no source may hardcode a URL. The live check in
 * {@code AgentTestGenerationLiveIT} confirms the model follows the rule.
 */
class AgentPromptTest {

    private static String prompt() throws IOException {
        return new ClassPathResource("prompts/agent-system.st").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void promptTellsTheTestToReadTheAddressFromTheSystemProperty() throws IOException {
        assertThat(prompt()).contains("System.getProperty(\"testforge.baseUrl\")");
    }

    @Test
    void promptForbidsLiteralAddressesInGeneratedSources() throws IOException {
        assertThat(prompt())
                .contains("Neither source contains a literal host name, IP address, port")
                .contains("Do not declare any other URL constant.")
                .contains("The runner sets no other system property and no environment variable");
    }
}
