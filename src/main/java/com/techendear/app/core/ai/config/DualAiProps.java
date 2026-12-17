package com.techendear.app.core.ai.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.ai")
public class DualAiProps {

    private ExtractionProps extraction = new ExtractionProps();
    private AnalysisProps analysis = new AnalysisProps();

    @Getter
    @Setter
    public static class ExtractionProps {

        private String baseUrl = "http://127.0.0.1:11434";
        private String model = "gemma3:270m";
        private double temperature = 0.1;
    }

    @Getter
    @Setter
    public static class AnalysisProps {

        private String provider = "google-genai";
        private String googleApiKey = "";
        private String googleModel = "gemini-3.5-flash-lite";
        private String openaiApiKey = "";
        private String openaiModel = "gpt-5-mini";
        private double temperature = 0.2;
    }
}
