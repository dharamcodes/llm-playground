package com.techendear.app.core.rag.config;

import com.techendear.app.core.rag.port.LangChain4jVectorStoreAdapter;
import com.techendear.app.core.rag.port.VectorStorePort;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.store.embedding.chroma.ChromaApiVersion;
import dev.langchain4j.store.embedding.chroma.ChromaEmbeddingStore;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LangChain4jRagConfig {

    @Bean
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel embeddingModel(RagProps ragProps) {
        String provider =
                ragProps.getEmbedding().getProvider() == null
                        ? "in-process"
                        : ragProps.getEmbedding().getProvider().trim().toLowerCase(Locale.ROOT);
        if ("ollama".equals(provider)) {
            return OllamaEmbeddingModel.builder()
                    .baseUrl(ragProps.getEmbedding().getOllamaBaseUrl())
                    .modelName(ragProps.getEmbedding().getOllamaModel())
                    .timeout(Duration.ofSeconds(15))
                    .build();
        }
        return new AllMiniLmL6V2QuantizedEmbeddingModel();
    }

    @Bean("globalExemplarVectorStore")
    @ConditionalOnMissingBean(name = "globalExemplarVectorStore")
    public VectorStorePort globalExemplarVectorStore(
            EmbeddingModel embeddingModel, RagProps ragProps) {
        return chromaPort(
                embeddingModel,
                ragProps.getChroma().getBaseUrl(),
                ragProps.getChroma().getGlobalCollection(),
                ragProps.getChroma().getTimeoutSeconds());
    }

    @Bean("userPersonalizationVectorStore")
    @ConditionalOnMissingBean(name = "userPersonalizationVectorStore")
    public VectorStorePort userPersonalizationVectorStore(
            EmbeddingModel embeddingModel, RagProps ragProps) {
        return chromaPort(
                embeddingModel,
                ragProps.getChroma().getBaseUrl(),
                ragProps.getChroma().getUserCollection(),
                ragProps.getChroma().getTimeoutSeconds());
    }

    private VectorStorePort chromaPort(
            EmbeddingModel embeddingModel, String baseUrl, String collection, int timeoutSeconds) {
        Duration timeout = Duration.ofSeconds(Math.max(2, timeoutSeconds));
        return new LangChain4jVectorStoreAdapter(
                embeddingModel,
                () ->
                        ChromaEmbeddingStore.builder()
                                .apiVersion(ChromaApiVersion.V2)
                                .baseUrl(baseUrl)
                                .collectionName(collection)
                                .timeout(timeout)
                                .build(),
                () -> probeChromaHeartbeat(baseUrl));
    }

    static boolean probeChromaHeartbeat(String baseUrl) {
        try {
            String trimmed =
                    baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            HttpClient client =
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(trimmed + "/api/v2/heartbeat"))
                            .timeout(Duration.ofSeconds(2))
                            .GET()
                            .build();
            HttpResponse<Void> response =
                    client.send(request, HttpResponse.BodyHandlers.discarding());
            return response.statusCode() >= 200 && response.statusCode() < 300;
        } catch (Exception _) {
            return false;
        }
    }
}
