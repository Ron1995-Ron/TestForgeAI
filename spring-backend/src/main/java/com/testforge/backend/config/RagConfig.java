package com.testforge.backend.config;

import java.util.function.Function;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

/**
 * Grounding wiring for {@code QuestionAnswerAdvisor} (B-039, FR-016, FR-017, C-34).
 *
 * <p>The advisor is not a singleton. Its search threshold is the per-request margin cutoff
 * (plan.md "Abstention and relevance", part 2), so {@link #groundedAdvisorFactory} returns a factory
 * that builds one advisor per request from that request's {@link SearchRequest}. The grounding template
 * is {@code prompts/grounded-qa.st}. Its placeholders are {@code {query}} and
 * {@code {question_answer_context}}, and it contains no other braces.
 */
@Configuration(proxyBeanMethods = false)
public class RagConfig {

    /** Explicit order for the single grounding advisor in the chat chain. */
    public static final int ADVISOR_ORDER = 0;

    static final String TEMPLATE_PATH = "prompts/grounded-qa.st";

    @Bean
    public static PromptTemplate groundedPromptTemplate() {
        return new PromptTemplate(new ClassPathResource(TEMPLATE_PATH));
    }

    @Bean
    public Function<SearchRequest, QuestionAnswerAdvisor> groundedAdvisorFactory(VectorStore vectorStore,
                                                                          PromptTemplate template) {
        return request -> QuestionAnswerAdvisor.builder(vectorStore)
                .searchRequest(request)
                .promptTemplate(template)
                .order(ADVISOR_ORDER)
                .build();
    }
}
