package com.techendear.app.agent.prompt;

import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.constant.ErrorType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class AgentPromptLoader {

    public static final String AGENT1_EXTRACTION = "prompts/agent1-developer-extraction.st";
    public static final String AGENT2_HR = "prompts/agent2-hr-screening.st";
    public static final String AGENT3_HIRING_MANAGER = "prompts/agent3-hiring-manager-technical.st";

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public String load(String classpathLocation) {
        return cache.computeIfAbsent(classpathLocation, AgentPromptLoader::read);
    }

    private static String read(String location) {
        try (InputStream in = new ClassPathResource(location).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException ex) {
            throw new ServerException(ErrorType.INTERNAL_SERVER_ERROR, ex);
        }
    }
}
