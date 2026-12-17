package com.techendear.app.exception.config;

import com.techendear.app.exception.constant.ErrorType;
import java.util.Objects;
import java.util.Properties;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

@Configuration
public class MessageConfig {

    private final Properties messageProperties;

    public MessageConfig() {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource("messages/message.yml"));
        this.messageProperties =
                Objects.requireNonNullElseGet(factory.getObject(), Properties::new);
    }

    public String getMessage(ErrorType errorType) {
        if (errorType == null) {
            return "An unexpected internal server error occurred";
        }
        return messageProperties.getProperty(
                "messages." + errorType.getCode(), "An unexpected internal server error occurred");
    }
}
