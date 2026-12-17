package com.techendear.app.core.async;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PipelineVirtualThreadConfig {

    @Bean(name = "resumePipelineExecutor", destroyMethod = "close")
    public ExecutorService resumePipelineExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
