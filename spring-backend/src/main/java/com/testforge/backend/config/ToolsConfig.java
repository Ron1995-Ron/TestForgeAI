package com.testforge.backend.config;

import com.testforge.backend.tools.AllowlistGuard;
import com.testforge.backend.tools.BrowserLauncher;
import com.testforge.backend.tools.DomInspector;
import com.testforge.backend.tools.PlaywrightBrowserLauncher;
import com.testforge.backend.tools.PlaywrightTools;
import com.testforge.backend.tools.TestRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the US4 tool beans (B-050 to B-055). The allowlist, the browser launcher, the DOM inspector, the
 * test runner, and the {@code @Tool} class are all created here so each has one instance and one set of
 * limits (C-35, C-36, C-37).
 */
@Configuration(proxyBeanMethods = false)
public class ToolsConfig {

    @Bean
    AllowlistGuard allowlistGuard(AllowlistProperties properties) {
        return new AllowlistGuard(properties);
    }

    /** Headless Chromium. The driver environment is allowlisted, so the API key never reaches it. */
    @Bean
    BrowserLauncher browserLauncher() {
        return PlaywrightBrowserLauncher.fromEnvironment(System.getenv());
    }

    @Bean
    DomInspector domInspector(AllowlistGuard guard, BrowserLauncher launcher, AgentProperties agent) {
        return new DomInspector(guard, launcher, agent.maxDomBytes());
    }

    @Bean
    TestRunner testRunner(RunnerProperties runner) {
        return new TestRunner(runner);
    }

    @Bean
    PlaywrightTools playwrightTools(AllowlistGuard guard, DomInspector inspector, TestRunner runner) {
        return new PlaywrightTools(guard, inspector, runner);
    }
}
