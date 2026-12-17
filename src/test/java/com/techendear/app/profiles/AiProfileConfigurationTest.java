package com.techendear.app.profiles;

import static org.assertj.core.api.Assertions.assertThat;

import com.techendear.app.core.ai.config.DualAiProps;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.ClassPathResource;

class AiProfileConfigurationTest {

    @Configuration
    @EnableConfigurationProperties(DualAiProps.class)
    static class PropsConfig {}

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PropsConfig.class);

    @Test
    void googleProfileConfiguresGeminiAnalysisModel() {
        runner.withInitializer(ctx -> addYaml(ctx, "application-google.yml"))
                .run(ctx -> {
                    DualAiProps props = ctx.getBean(DualAiProps.class);
                    assertThat(props.getAnalysis().getProvider()).isEqualTo("google-genai");
                    assertThat(props.getAnalysis().getGoogleModel())
                            .isEqualTo("gemini-3.5-flash-lite");
                });
    }

    @Test
    void ollamaProfileConfiguresLocalExtractionAndAnalysisModel() {
        runner.withInitializer(ctx -> addYaml(ctx, "application-ollama.yml"))
                .run(ctx -> {
                    DualAiProps props = ctx.getBean(DualAiProps.class);
                    assertThat(props.getExtraction().getModel()).isEqualTo("gemma3:270m");
                    assertThat(props.getAnalysis().getProvider()).isEqualTo("ollama");
                });
    }

    @Test
    void openaiProfileConfiguresOpenAiAnalysisModel() {
        runner.withInitializer(ctx -> addYaml(ctx, "application-openai.yml"))
                .run(ctx -> {
                    DualAiProps props = ctx.getBean(DualAiProps.class);
                    assertThat(props.getAnalysis().getProvider()).isEqualTo("openai");
                    assertThat(props.getAnalysis().getOpenaiModel()).isEqualTo("gpt-5-mini");
                });
    }

    private static void addYaml(
            org.springframework.context.ConfigurableApplicationContext ctx, String path) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(path));
        ctx.getEnvironment()
                .getPropertySources()
                .addFirst(new PropertiesPropertySource(path, yaml.getObject()));
    }
}
