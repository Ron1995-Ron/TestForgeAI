package com.testforge.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Composition root for the TestForge AI RAG and agentic backend (plan.md, Architecture).
 * Contains no business logic.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class TestForgeBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(TestForgeBackendApplication.class, args);
    }
}
