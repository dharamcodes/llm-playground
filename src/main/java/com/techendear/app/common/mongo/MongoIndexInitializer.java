package com.techendear.app.common.mongo;

import com.mongodb.client.model.IndexOptions;
import com.techendear.app.common.constant.IndexOption;
import com.techendear.app.common.props.MongoIndexProps;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class MongoIndexInitializer implements ApplicationListener<ApplicationReadyEvent> {

    private final MongoTemplate mongoTemplate;
    private final MongoIndexProps mongoIndexProps;

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        initializeIndexes();
    }

    public void initializeIndexes() {
        for (MongoIndexProps.IndexDefinition definition : mongoIndexProps.getIndexes()) {
            Document keys = new Document();
            for (Map.Entry<String, IndexOption> entry : definition.getKeys().entrySet()) {
                keys.put(entry.getKey(), entry.getValue().getBsonDirection());
            }
            IndexOptions options =
                    new IndexOptions().name(definition.getName()).unique(definition.isUnique());
            mongoTemplate.getCollection(definition.getCollection()).createIndex(keys, options);
            log.info(
                    "Ensured MongoDB index collection={} name={} unique={}",
                    definition.getCollection(),
                    definition.getName(),
                    definition.isUnique());
        }
    }
}
