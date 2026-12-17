package com.techendear.app.core.rag.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.rag")
public class RagProps {

    private boolean enabled = true;
    private boolean seedOnStartup = true;
    private boolean autoHarvestEnabled = true;
    private int maxAutoHarvestedPerRoleTier = 50;
    private ChromaProps chroma = new ChromaProps();
    private EmbeddingProps embedding = new EmbeddingProps();
    private RetrievalProps retrieval = new RetrievalProps();

    @Getter
    @Setter
    public static class ChromaProps {

        private String baseUrl = "http://127.0.0.1:8000";
        private String globalCollection = "resume_exemplars_global";
        private String userCollection = "resume_personalization_user";
        private int timeoutSeconds = 10;
    }

    @Getter
    @Setter
    public static class EmbeddingProps {

        private String provider = "in-process";
        private String ollamaBaseUrl = "http://127.0.0.1:11434";
        private String ollamaModel = "nomic-embed-text";
    }

    @Getter
    @Setter
    public static class RetrievalProps {

        private int topKGood = 3;
        private int topKPoor = 3;
        private int topKUser = 2;
        private double minScore = 0.55;
        private int maxContextChars = 4500;
    }
}
