package com.techendear.app.common.props;

import com.techendear.app.common.constant.IndexOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.mongo")
public class MongoIndexProps {

    private List<IndexDefinition> indexes = new ArrayList<>();

    @Getter
    @Setter
    public static class IndexDefinition {

        private String collection;

        private String name;

        private boolean unique;

        private Map<String, IndexOption> keys = new LinkedHashMap<>();
    }
}
