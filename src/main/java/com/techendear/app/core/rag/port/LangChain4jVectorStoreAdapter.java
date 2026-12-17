package com.techendear.app.core.rag.port;

import com.techendear.app.core.rag.model.VectorChunk;
import com.techendear.app.core.rag.model.VectorMatch;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.MetadataFilterBuilder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Domain-agnostic LangChain4j adapter backed by a lazily initialized {@link EmbeddingStore}
 * (ChromaDB V2 in production, or InMemoryEmbeddingStore in hermetic unit tests).
 */
public class LangChain4jVectorStoreAdapter implements VectorStorePort {

    private final EmbeddingModel embeddingModel;
    private final Supplier<EmbeddingStore<TextSegment>> storeFactory;
    private final Supplier<Boolean> healthProbe;
    private volatile EmbeddingStore<TextSegment> cachedStore;

    public LangChain4jVectorStoreAdapter(
            EmbeddingModel embeddingModel,
            Supplier<EmbeddingStore<TextSegment>> storeFactory,
            Supplier<Boolean> healthProbe) {
        this.embeddingModel = embeddingModel;
        this.storeFactory = storeFactory;
        this.healthProbe = healthProbe;
    }

    @Override
    public void upsert(VectorChunk chunk) {
        if (chunk == null || chunk.text() == null || chunk.text().isBlank()) {
            return;
        }
        try {
            EmbeddingStore<TextSegment> store = getOrInitStore();
            TextSegment segment = TextSegment.from(chunk.text(), toMetadata(chunk.metadata()));
            Embedding embedding = embeddingModel.embed(segment).content();
            store.addAll(List.of(chunk.id()), List.of(embedding), List.of(segment));
        } catch (RuntimeException ex) {
            cachedStore = null;
            throw new ServerException(ErrorType.RAG_STORE_ERROR, ex);
        }
    }

    @Override
    public List<VectorMatch> search(
            String queryText,
            int maxResults,
            double minScore,
            Map<String, String> equalityFilters) {
        if (queryText == null || queryText.isBlank() || maxResults <= 0) {
            return List.of();
        }
        try {
            EmbeddingStore<TextSegment> store = getOrInitStore();
            Embedding queryEmbedding = embeddingModel.embed(queryText).content();
            EmbeddingSearchRequest.EmbeddingSearchRequestBuilder requestBuilder =
                    EmbeddingSearchRequest.builder()
                            .queryEmbedding(queryEmbedding)
                            .maxResults(maxResults)
                            .minScore(minScore);
            Filter filter = buildEqualityFilter(equalityFilters);
            if (filter != null) {
                requestBuilder.filter(filter);
            }
            EmbeddingSearchResult<TextSegment> result = store.search(requestBuilder.build());
            return result.matches().stream().map(this::toVectorMatch).toList();
        } catch (RuntimeException ex) {
            cachedStore = null;
            throw new ServerException(ErrorType.RAG_STORE_ERROR, ex);
        }
    }

    @Override
    public void remove(String id) {
        if (id == null || id.isBlank()) {
            return;
        }
        try {
            getOrInitStore().remove(id);
        } catch (RuntimeException ex) {
            cachedStore = null;
            throw new ServerException(ErrorType.RAG_STORE_ERROR, ex);
        }
    }

    @Override
    public void removeAll() {
        try {
            getOrInitStore().removeAll();
        } catch (RuntimeException ex) {
            cachedStore = null;
            throw new ServerException(ErrorType.RAG_STORE_ERROR, ex);
        }
    }

    @Override
    public boolean isHealthy() {
        try {
            return Boolean.TRUE.equals(healthProbe.get());
        } catch (RuntimeException _) {
            return false;
        }
    }

    private EmbeddingStore<TextSegment> getOrInitStore() {
        EmbeddingStore<TextSegment> local = cachedStore;
        if (local == null) {
            synchronized (this) {
                local = cachedStore;
                if (local == null) {
                    local = storeFactory.get();
                    cachedStore = local;
                }
            }
        }
        return local;
    }

    private static Metadata toMetadata(Map<String, String> values) {
        Metadata metadata = new Metadata();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                metadata.put(entry.getKey(), entry.getValue());
            }
        }
        return metadata;
    }

    private static Filter buildEqualityFilter(Map<String, String> equalityFilters) {
        if (equalityFilters == null || equalityFilters.isEmpty()) {
            return null;
        }
        Filter combined = null;
        for (Map.Entry<String, String> entry : equalityFilters.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            Filter next =
                    MetadataFilterBuilder.metadataKey(entry.getKey()).isEqualTo(entry.getValue());
            combined = combined == null ? next : Filter.and(combined, next);
        }
        return combined;
    }

    private VectorMatch toVectorMatch(EmbeddingMatch<TextSegment> match) {
        TextSegment embedded = match.embedded();
        Map<String, String> meta = new LinkedHashMap<>();
        if (embedded != null && embedded.metadata() != null) {
            for (Map.Entry<String, Object> entry : embedded.metadata().toMap().entrySet()) {
                if (entry.getValue() != null) {
                    meta.put(entry.getKey(), String.valueOf(entry.getValue()));
                }
            }
        }
        return new VectorMatch(
                match.embeddingId(),
                match.score() == null ? 0.0 : match.score(),
                embedded == null ? "" : embedded.text(),
                meta);
    }
}
