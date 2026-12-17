package com.techendear.app.rag.service.mapper;

import com.techendear.app.common.config.DefaultMapperConfig;
import com.techendear.app.common.mapper.BaseMapper;
import com.techendear.app.common.mapper.MapperType;
import com.techendear.app.rag.model.entity.ResumeAnnotationEntity;
import com.techendear.app.rag.model.entity.UserRagProfileEntity;
import com.techendear.app.rag.model.response.AnnotationResponse;
import com.techendear.app.rag.model.response.UserRagProfileResponse;
import org.mapstruct.Mapper;

@Mapper(config = DefaultMapperConfig.class)
public interface RagServiceMapper extends BaseMapper {

    AnnotationResponse toAnnotationResponse(ResumeAnnotationEntity entity);

    UserRagProfileResponse toUserProfileResponse(UserRagProfileEntity entity);

    @Override
    default MapperType mapperType() {
        return MapperType.RAG_KNOWLEDGE;
    }
}
