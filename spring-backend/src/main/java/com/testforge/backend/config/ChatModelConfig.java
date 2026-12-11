package com.testforge.backend.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The single place that builds the Spring AI chat client for OpenRouter (B-038, C-29, C-30).
 *
 * <p>The {@link ChatModel} itself comes from the OpenAI-compatible starter. Its base URL
 * ({@code https://openrouter.ai/api/v1}), the model slug (one property, {@code spring.ai.openai.chat.options.model}),
 * the 60 s timeout, and the retry cap of 2 all come from {@code application.yml}. No override exists.
 *
 * <p>A missing key does not stop startup (FR-032). {@link OpenRouterKeyStatus} records only whether a
 * key is present. The value is never stored, logged, or returned.
 */
@Configuration(proxyBeanMethods = false)
public class ChatModelConfig {

    /** The one chat client for grounded answers and the agent. Constructed nowhere else (C-29). */
    @Bean
    ChatClient groundedChatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }

    @Bean
    OpenRouterKeyStatus openRouterKeyStatus(Environment env) {
        String key = env.getProperty("spring.ai.openai.api-key");
        return new OpenRouterKeyStatus(key != null && !key.isBlank());
    }

    /** Whether a key is configured. Carries no key value. */
    public record OpenRouterKeyStatus(boolean configured) {}
}
