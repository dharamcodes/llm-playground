package com.techendear.app.common.mapper;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class MapperFactory {

    private final Map<MapperType, BaseMapper> mappers;

    public MapperFactory(List<BaseMapper> registeredMappers) {
        Map<MapperType, BaseMapper> map = new EnumMap<>(MapperType.class);
        for (BaseMapper mapper : registeredMappers) {
            map.put(mapper.mapperType(), mapper);
        }
        this.mappers = Map.copyOf(map);
    }

    public <T extends BaseMapper> T getMapper(MapperType type, Class<T> mapperClass) {
        BaseMapper mapper = mappers.get(type);
        if (mapper == null) {
            throw new IllegalArgumentException("No mapper registered for type: " + type);
        }
        return mapperClass.cast(mapper);
    }
}
