package com.testforge.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Validates the Chroma vector-store configuration (B-012, C-33).
 *
 * <p>The {@code ChromaVectorStore} bean is created by Spring AI's
 * {@code ChromaVectorStoreAutoConfiguration} from {@code spring.ai.vectorstore.chroma.*}, which was
 * checked against the 2.0.1 jars. Defining a second store bean here would make the wiring ambiguous,
 * so this class only checks that the collection name is set. Its bytecode shows that adds are upserts
 * and that deletes take a list of IDs (research R-04).
 */
@Configuration(proxyBeanMethods = false)
public class VectorStoreConfig {

    private static final Logger log = LoggerFactory.getLogger(VectorStoreConfig.class);

    @Bean
    InitializingBean chromaCollectionCheck(Environment env) {
        return () -> {
            String collection = env.getProperty("spring.ai.vectorstore.chroma.collection-name");
            if (collection == null || collection.isBlank()) {
                throw new IllegalStateException("spring.ai.vectorstore.chroma.collection-name must be set");
            }
            log.info("Vector store: Chroma collection={}", collection);
        };
    }
}
