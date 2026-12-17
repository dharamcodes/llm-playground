package com.techendear.app.core.ai.config;

import com.google.genai.Client;
import com.techendear.app.core.ai.ChatClientPort;
import com.techendear.app.core.ai.SpringAiChatClientAdapter;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.setup.OpenAiSetup;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

@Configuration
public class DualAiProviderConfig {

    private static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
    private static final Duration OPENAI_TIMEOUT = Duration.ofSeconds(60);

    @Bean("extractionChatClient")
    @ConditionalOnMissingBean(name = "extractionChatClient")
    public ChatClientPort extractionChatClient(DualAiProps props) {
        OllamaChatModel ollamaModel =
                buildOllamaModel(
                        props.getExtraction().getBaseUrl(),
                        props.getExtraction().getModel(),
                        props.getExtraction().getTemperature());
        return new SpringAiChatClientAdapter(
                ChatClient.create(ollamaModel), "ollama:" + props.getExtraction().getModel());
    }

    @Bean("analysisChatClient")
    @ConditionalOnMissingBean(name = "analysisChatClient")
    public ChatClientPort analysisChatClient(DualAiProps props) {
        DualAiProps.AnalysisProps analysis = props.getAnalysis();
        String provider =
                analysis.getProvider() == null
                        ? "google-genai"
                        : analysis.getProvider().trim().toLowerCase(Locale.ROOT);

        return switch (provider) {
            case "ollama" -> {
                OllamaChatModel ollamaModel =
                        buildOllamaModel(
                                props.getExtraction().getBaseUrl(),
                                props.getExtraction().getModel(),
                                analysis.getTemperature());
                yield new SpringAiChatClientAdapter(
                        ChatClient.create(ollamaModel),
                        "ollama:" + props.getExtraction().getModel());
            }
            case "openai" -> buildOpenAiAnalysisPort(analysis);
            default -> buildGoogleGenAiAnalysisPort(analysis);
        };
    }

    private ChatClientPort buildGoogleGenAiAnalysisPort(DualAiProps.AnalysisProps analysis) {
        String providerLabel = "google-genai:" + analysis.getGoogleModel();
        if (analysis.getGoogleApiKey() == null || analysis.getGoogleApiKey().isBlank()) {
            return unconfiguredProviderPort(providerLabel);
        }
        Client genAiClient = Client.builder().apiKey(analysis.getGoogleApiKey()).build();
        GoogleGenAiChatOptions options =
                GoogleGenAiChatOptions.builder()
                        .model(analysis.getGoogleModel())
                        .temperature(analysis.getTemperature())
                        .build();
        GoogleGenAiChatModel model =
                GoogleGenAiChatModel.builder()
                        .genAiClient(genAiClient)
                        .options(options)
                        .toolCallingManager(
                                ToolCallingManager.builder()
                                        .observationRegistry(ObservationRegistry.NOOP)
                                        .build())
                        .retryTemplate(RetryUtils.DEFAULT_RETRY_TEMPLATE)
                        .observationRegistry(ObservationRegistry.NOOP)
                        .build();
        return new SpringAiChatClientAdapter(ChatClient.create(model), providerLabel);
    }

    private ChatClientPort buildOpenAiAnalysisPort(DualAiProps.AnalysisProps analysis) {
        String providerLabel = "openai:" + analysis.getOpenaiModel();
        if (analysis.getOpenaiApiKey() == null || analysis.getOpenaiApiKey().isBlank()) {
            return unconfiguredProviderPort(providerLabel);
        }
        OpenAiChatOptions options =
                OpenAiChatOptions.builder()
                        .model(analysis.getOpenaiModel())
                        .temperature(analysis.getTemperature())
                        .build();
        OpenAiChatModel model =
                OpenAiChatModel.builder()
                        .openAiClient(
                                OpenAiSetup.setupSyncClient(
                                        OPENAI_BASE_URL,
                                        analysis.getOpenaiApiKey(),
                                        null,
                                        null,
                                        null,
                                        null,
                                        false,
                                        false,
                                        analysis.getOpenaiModel(),
                                        OPENAI_TIMEOUT,
                                        2,
                                        null,
                                        Map.of(),
                                        ObservationRegistry.NOOP,
                                        null,
                                        List.of()))
                        .openAiClientAsync(
                                OpenAiSetup.setupAsyncClient(
                                        OPENAI_BASE_URL,
                                        analysis.getOpenaiApiKey(),
                                        null,
                                        null,
                                        null,
                                        null,
                                        false,
                                        false,
                                        analysis.getOpenaiModel(),
                                        OPENAI_TIMEOUT,
                                        2,
                                        null,
                                        Map.of(),
                                        ObservationRegistry.NOOP,
                                        null,
                                        List.of()))
                        .options(options)
                        .observationRegistry(ObservationRegistry.NOOP)
                        .build();
        return new SpringAiChatClientAdapter(ChatClient.create(model), providerLabel);
    }

    private OllamaChatModel buildOllamaModel(String baseUrl, String model, double temperature) {
        OllamaApi ollamaApi = OllamaApi.builder().baseUrl(baseUrl).build();
        OllamaChatOptions options =
                OllamaChatOptions.builder().model(model).temperature(temperature).build();
        return OllamaChatModel.builder()
                .ollamaApi(ollamaApi)
                .options(options)
                .observationRegistry(ObservationRegistry.NOOP)
                .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(1)))
                .build();
    }

    private ChatClientPort unconfiguredProviderPort(String providerLabel) {
        return new ChatClientPort() {
            @Override
            public <T> T generateStructured(
                    String systemPrompt, String userPrompt, Class<T> responseType) {
                throw new ServerException(ErrorType.AI_PROVIDER_ERROR);
            }

            @Override
            public String providerName() {
                return providerLabel + ":unconfigured";
            }
        };
    }
}
