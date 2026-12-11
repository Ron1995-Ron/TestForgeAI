package com.testforge.backend.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.testforge.backend.chat.AgentService;
import com.testforge.backend.support.DeterministicEmbeddingModel;
import com.testforge.backend.tools.GeneratedTestSet;
import com.testforge.backend.tools.TestFramework;
import com.testforge.backend.tools.TestRunner.RunOutcome;
import com.testforge.backend.tools.TestRunner.TestCaseResult;
import com.testforge.backend.tools.TestRunner.TestRunResult;
import com.testforge.backend.tools.TestRunner.TestStatus;
import com.testforge.backend.tools.ToolBudget.ToolCallRecord;
import com.testforge.backend.tools.ToolBudget.ToolOutcome;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Response mapping for TEST_GENERATION (B-058): 422 when no valid set exists, and the contract body when a set
 * and its run exist. The agent itself is mocked here. Its validation and budget behaviour is tested in
 * {@code AgentServiceTest}.
 */
@SpringBootTest(properties = {
        "spring.autoconfigure.exclude=org.springframework.ai.vectorstore.chroma.autoconfigure.ChromaVectorStoreAutoConfiguration",
        "spring.ai.openai.api-key=test-key-not-real"
})
@AutoConfigureMockMvc
class ChatControllerTestGenerationResultTest {

    private static final String BODY = "{\"mode\":\"TEST_GENERATION\",\"message\":\"login\","
            + "\"targetUrl\":\"http://127.0.0.1:9/login.html\",\"featureName\":\"login\",\"framework\":\"JUNIT5\"}";

    @MockitoBean
    private AgentService agent;

    @Autowired
    private MockMvc mvc;

    @Test
    void noValidSetIsValidationFailed() throws Exception {
        when(agent.generate(any())).thenReturn(new AgentService.Result("", null, null,
                List.of(new ToolCallRecord("runGeneratedTest", "featureName=Login", ToolOutcome.VALIDATION_FAILED)),
                false, List.of()));

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void passingRunReturnsTheContractBody() throws Exception {
        GeneratedTestSet set = new GeneratedTestSet("Login", TestFramework.JUNIT5,
                "com.testforge.automation", "package com.testforge.automation;\n", "package com.testforge.automation;\n");
        TestRunResult run = new TestRunResult(RunOutcome.PASSED,
                List.of(new TestCaseResult("LoginTest", "loads", TestStatus.PASS, "")),
                "BUILD SUCCESS", 1234L, true, null);
        when(agent.generate(any())).thenReturn(new AgentService.Result("Generated and ran.", set, run,
                List.of(new ToolCallRecord("inspectDom", "url=http://127.0.0.1:9/login.html", ToolOutcome.OK)),
                false, List.of()));

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("TEST_GENERATION"))
                .andExpect(jsonPath("$.abstained").value(false))
                .andExpect(jsonPath("$.toolCalls[0].tool").value("inspectDom"))
                .andExpect(jsonPath("$.toolCalls[0].outcome").value("OK"))
                .andExpect(jsonPath("$.generatedTests.featureName").value("Login"))
                .andExpect(jsonPath("$.generatedTests.framework").value("JUNIT5"))
                .andExpect(jsonPath("$.testRun.outcome").value("PASSED"))
                .andExpect(jsonPath("$.testRun.tests[0].status").value("PASS"))
                .andExpect(jsonPath("$.testRun.workspaceRemoved").value(true))
                .andExpect(jsonPath("$.testRun.reason").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void failedRunReturnsItsReason() throws Exception {
        GeneratedTestSet set = new GeneratedTestSet("Login", TestFramework.JUNIT5,
                "com.testforge.automation", "package com.testforge.automation;\n", "package com.testforge.automation;\n");
        TestRunResult run = new TestRunResult(RunOutcome.FAILED,
                List.of(new TestCaseResult("LoginTest", "loads", TestStatus.FAIL, "expected heading")),
                "Tests run: 1, Failures: 1", 900L, true, "1 of 1 tests failed or errored.");
        when(agent.generate(any())).thenReturn(new AgentService.Result("Ran.", set, run, List.of(), false, List.of()));

        mvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.testRun.outcome").value("FAILED"))
                .andExpect(jsonPath("$.testRun.reason").value("1 of 1 tests failed or errored."));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeInfrastructure {

        @Bean
        @Primary
        DeterministicEmbeddingModel embeddingModel() {
            return new DeterministicEmbeddingModel(1536);
        }

        @Bean
        @Primary
        VectorStore vectorStore(EmbeddingModel embeddingModel) {
            return SimpleVectorStore.builder(embeddingModel).build();
        }
    }
}
