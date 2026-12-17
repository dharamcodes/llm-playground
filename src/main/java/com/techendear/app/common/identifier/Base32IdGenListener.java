package com.techendear.app.common.identifier;

import java.lang.reflect.Field;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.mapping.event.AbstractMongoEventListener;
import org.springframework.data.mongodb.core.mapping.event.BeforeConvertEvent;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;

@Component
@RequiredArgsConstructor
public class Base32IdGenListener extends AbstractMongoEventListener<Object> {

    private final MongoBase32IdGen idGenerator;

    @Override
    public void onBeforeConvert(BeforeConvertEvent<Object> event) {
        Object source = event.getSource();
        Base32IdGen idGenAnnotation = source.getClass().getAnnotation(Base32IdGen.class);
        if (idGenAnnotation == null) {
            return;
        }
        ReflectionUtils.doWithFields(
                source.getClass(),
                field ->
                        assignIfBlank(
                                field, source, event.getCollectionName(), idGenAnnotation.prefix()),
                field ->
                        field.isAnnotationPresent(Identifier.class)
                                && field.getType() == String.class);
    }

    private void assignIfBlank(Field field, Object target, String collectionName, String prefix) {
        ReflectionUtils.makeAccessible(field);
        String existing = (String) ReflectionUtils.getField(field, target);
        if (existing == null || existing.isBlank()) {
            ReflectionUtils.setField(field, target, idGenerator.nextId(collectionName, prefix));
        }
    }
}
