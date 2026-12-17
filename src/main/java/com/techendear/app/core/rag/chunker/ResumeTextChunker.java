package com.techendear.app.core.rag.chunker;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class ResumeTextChunker {

    private static final int MAX_CHUNK_CHARS = 600;
    private static final int OVERLAP_CHARS = 80;

    private final DocumentSplitter splitter =
            DocumentSplitters.recursive(MAX_CHUNK_CHARS, OVERLAP_CHARS);

    public List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return splitter.split(Document.from(text)).stream()
                .map(TextSegment::text)
                .map(String::trim)
                .filter(chunk -> !chunk.isEmpty())
                .toList();
    }
}
