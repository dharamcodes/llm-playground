package com.techendear.app.core.rag.port;

import com.techendear.app.core.rag.model.VectorChunk;
import com.techendear.app.core.rag.model.VectorMatch;
import java.util.List;
import java.util.Map;

public interface VectorStorePort {

    void upsert(VectorChunk chunk);

    List<VectorMatch> search(
            String queryText, int maxResults, double minScore, Map<String, String> equalityFilters);

    void remove(String id);

    void removeAll();

    boolean isHealthy();
}
