package com.techendear.app.core.ai;

import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.json.JsonMapper;

@RequiredArgsConstructor
public class SpringAiChatClientAdapter implements ChatClientPort {

    /**
     * LLMs frequently emit markdown-style escapes (such as \+, \-, \$, \') or trailing commas
     * inside JSON snippets quoted from resumes; tolerate them rather than failing the stage.
     */
    private static final JsonMapper LLM_JSON_MAPPER =
            JsonMapper.builder()
                    .enable(JsonReadFeature.ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER)
                    .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                    .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
                    .build();

    private final ChatClient chatClient;
    private final String provider;

    @Override
    public <T> T generateStructured(String systemPrompt, String userPrompt, Class<T> responseType) {
        Objects.requireNonNull(responseType, "responseType must not be null");
        BeanOutputConverter<T> converter = new BeanOutputConverter<>(responseType, LLM_JSON_MAPPER);
        String formattedUserPrompt =
                userPrompt
                        + "\n\nRespond ONLY with a valid JSON object adhering strictly to this schema:\n"
                        + converter.getFormat();

        try {
            String rawResponse =
                    chatClient
                            .prompt()
                            .system(systemPrompt)
                            .user(formattedUserPrompt)
                            .call()
                            .content();
            String jsonPayload = extractJsonObject(rawResponse);
            T converted = converter.convert(jsonPayload);
            if (converted == null) {
                throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
            }
            return converted;
        } catch (ServerException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ServerException(ErrorType.AI_PROVIDER_ERROR, ex);
        }
    }

    @Override
    public String providerName() {
        return provider;
    }

    static String extractJsonObject(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
        }
        return raw.substring(start, end + 1).trim();
    }
}
