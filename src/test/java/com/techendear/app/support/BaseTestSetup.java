package com.techendear.app.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.chromadb.ChromaDBContainer;
import org.testcontainers.mongodb.MongoDBContainer;

@SpringBootTest
@AutoConfigureMockMvc
@Import(HermeticAiTestConfig.class)
public abstract class BaseTestSetup {

    protected static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");
    protected static final ChromaDBContainer CHROMA =
            new ChromaDBContainer("chromadb/chroma:1.1.0");

    static {
        MONGO.start();
        CHROMA.start();
    }

    @Autowired protected MockMvc mockMvc;

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.mongodb.uri", () -> MONGO.getReplicaSetUrl("llm_playground_test"));
        registry.add("app.rag.chroma.base-url", CHROMA::getEndpoint);
        registry.add("spring.ai.mcp.server.enabled", () -> "false");
        registry.add("spring.main.allow-bean-definition-overriding", () -> "true");
    }
}
