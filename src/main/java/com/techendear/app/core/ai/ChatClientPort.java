package com.techendear.app.core.ai;

public interface ChatClientPort {

    <T> T generateStructured(String systemPrompt, String userPrompt, Class<T> responseType);

    String providerName();
}
