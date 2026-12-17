package com.techendear.app.common.props;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.pipeline")
public class PipelineProps {

    private int maxConcurrentJobs = 16;

    private boolean idempotentReuseEnabled = true;

    private boolean recoveryOnStartupEnabled = true;
}
