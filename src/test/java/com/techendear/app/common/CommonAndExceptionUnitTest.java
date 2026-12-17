package com.techendear.app.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.techendear.app.application.service.mapper.ResumeServiceMapper;
import com.techendear.app.common.constant.IndexOption;
import com.techendear.app.common.identifier.Base32IdGen;
import com.techendear.app.common.identifier.Base32IdGenListener;
import com.techendear.app.common.identifier.Identifier;
import com.techendear.app.common.identifier.MongoBase32IdGen;
import com.techendear.app.common.mapper.BaseMapper;
import com.techendear.app.common.mapper.MapperFactory;
import com.techendear.app.common.mapper.MapperType;
import com.techendear.app.common.model.Base32IdSeq;
import com.techendear.app.common.mongo.MongoIndexInitializer;
import com.techendear.app.common.props.MongoIndexProps;
import com.techendear.app.common.util.LogSanitizerUtils;
import com.techendear.app.exception.AppException;
import com.techendear.app.exception.ExceptionAdvice;
import com.techendear.app.exception.ServerException;
import com.techendear.app.exception.config.MessageConfig;
import com.techendear.app.exception.constant.ErrorType;
import com.techendear.app.exception.model.AppErrorModel;
import com.techendear.app.exception.model.ServerErrorModel;
import com.techendear.app.resume.model.entity.ResumeJobEntity;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.mapping.event.BeforeConvertEvent;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

class CommonAndExceptionUnitTest {

    @Base32IdGen(prefix = "TST")
    static class AnnotatedDoc {
        @Identifier String docId;
    }

    @Test
    void logSanitizerStripsControlCharsAndTruncates() {
        assertThat(LogSanitizerUtils.sanitizeForLog(null)).isEqualTo("null");
        assertThat(LogSanitizerUtils.sanitizeForLog("hello\r\nworld\u001B[31m!"))
                .isEqualTo("hello__world_!");
        String longText = "x".repeat(300);
        assertThat(LogSanitizerUtils.sanitizeForLog(longText)).hasSize(243).endsWith("...");
    }

    @Test
    void base32IdGeneratorAndListenerPopulateMissingIdsOnly() {
        MongoOperations mongoOps = mock(MongoOperations.class);
        when(mongoOps.findAndModify(
                        any(Query.class),
                        any(Update.class),
                        any(FindAndModifyOptions.class),
                        eq(Base32IdSeq.class)))
                .thenReturn(new Base32IdSeq("1", "resume_jobs", 33L));

        MongoBase32IdGen idGen = new MongoBase32IdGen(mongoOps);
        String nextId = idGen.nextId("resume_jobs", "RES");
        assertThat(nextId).isEqualTo("RES-00000011");

        Base32IdGenListener listener = new Base32IdGenListener(idGen);
        AnnotatedDoc blankDoc = new AnnotatedDoc();
        listener.onBeforeConvert(new BeforeConvertEvent<>(blankDoc, "resume_jobs"));
        assertThat(blankDoc.docId).isEqualTo("TST-00000011");

        AnnotatedDoc populatedDoc = new AnnotatedDoc();
        populatedDoc.docId = "TST-EXISTING";
        listener.onBeforeConvert(new BeforeConvertEvent<>(populatedDoc, "resume_jobs"));
        assertThat(populatedDoc.docId).isEqualTo("TST-EXISTING");

        // Non-annotated object is ignored cleanly
        listener.onBeforeConvert(new BeforeConvertEvent<>("plain-string", "resume_jobs"));
    }

    @Test
    void mapperFactoryAndEntityDefensiveCopiesWork() {
        ResumeServiceMapper resumeMapper = Mappers.getMapper(ResumeServiceMapper.class);
        assertThat(resumeMapper.mapperType()).isEqualTo(MapperType.RESUME_WORKFLOW);
        MapperFactory factory = new MapperFactory(List.of(resumeMapper));
        assertThat(factory.getMapper(MapperType.RESUME_WORKFLOW, ResumeServiceMapper.class))
                .isSameAs(resumeMapper);

        MapperFactory emptyFactory = new MapperFactory(List.<BaseMapper>of());
        assertThatThrownBy(() ->
                        emptyFactory.getMapper(
                                MapperType.RESUME_WORKFLOW, ResumeServiceMapper.class))
                .isInstanceOf(IllegalArgumentException.class);

        ResumeJobEntity entity = new ResumeJobEntity();
        entity.setOptimizationAreas(null);
        entity.setStageAudits(null);
        assertThat(entity.getOptimizationAreas()).isEmpty();
        assertThat(entity.getStageAudits()).isEmpty();
        entity.addStageAudit(null);
        assertThatThrownBy(() -> entity.getStageAudits()).isInstanceOf(NullPointerException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mongoIndexInitializerCreatesDeclarativeCompoundIndexes() {
        MongoTemplate template = mock(MongoTemplate.class);
        MongoCollection<Document> collection = mock(MongoCollection.class);
        when(template.getCollection("resume_jobs")).thenReturn(collection);

        MongoIndexProps.IndexDefinition def = new MongoIndexProps.IndexDefinition();
        def.setCollection("resume_jobs");
        def.setName("idx_user_created");
        def.setUnique(false);
        Map<String, IndexOption> keys = new LinkedHashMap<>();
        keys.put("userId", IndexOption.ASC);
        keys.put("createdAt", IndexOption.DESC);
        def.setKeys(keys);

        MongoIndexProps props = new MongoIndexProps();
        props.setIndexes(List.of(def));

        MongoIndexInitializer initializer = new MongoIndexInitializer(template, props);
        initializer.initializeIndexes();

        verify(collection).createIndex(any(Document.class), any(IndexOptions.class));
    }

    @Test
    void messageConfigAndExceptionAdviceCoverAllCanonicalHandlers() throws NoSuchMethodException {
        MessageConfig messageConfig = new MessageConfig();
        for (ErrorType type : ErrorType.values()) {
            assertThat(messageConfig.getMessage(type)).isNotBlank();
        }
        assertThat(messageConfig.getMessage(null)).contains("unexpected internal server error");

        ExceptionAdvice advice = new ExceptionAdvice(messageConfig);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/resumes");

        ResponseEntity<AppErrorModel> appRes =
                advice.handleAppException(new AppException(ErrorType.RESUME_JOB_NOT_FOUND));
        assertThat(appRes.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(appRes.getBody().errorCode()).isEqualTo("E0004");

        ResponseEntity<ServerErrorModel> serverRes =
                advice.handleServerException(
                        new ServerException(ErrorType.AI_PROVIDER_ERROR), request);
        assertThat(serverRes.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(serverRes.getBody().uri()).isEqualTo("/api/v1/resumes");

        assertThat(
                        advice.handleValidationException(
                                        new MissingServletRequestParameterException("x", "String"))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0001");

        MethodParameter param =
                new MethodParameter(Object.class.getMethod("equals", Object.class), 0);
        assertThat(
                        advice.handleMissingHeader(
                                        new MissingRequestHeaderException("X-User-Id", param))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0040");
        assertThat(
                        advice.handleMissingHeader(
                                        new MissingRequestHeaderException("X-Other", param))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0001");

        assertThat(
                        advice.handleMissingPart(new MissingServletRequestPartException("file"))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0039");
        assertThat(
                        advice.handleMaxUploadSize(new MaxUploadSizeExceededException(5_000_000L))
                                .getStatusCode())
                .isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(
                        advice.handleUnsupportedMediaType(
                                        new HttpMediaTypeNotSupportedException("application/json"))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0038");
        assertThat(
                        advice.handleMethodNotSupported(
                                        new HttpRequestMethodNotSupportedException("DELETE"))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0016");
        assertThat(
                        advice.handleMessageNotReadable(
                                        new HttpMessageNotReadableException(
                                                "bad", (HttpInputMessage) null))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0037");
        assertThat(
                        advice.handleDuplicateKey(new DuplicateKeyException("dup"))
                                .getBody()
                                .errorCode())
                .isEqualTo("E0006");
        assertThat(
                        advice.handleUnexpectedException(new RuntimeException("boom"), request)
                                .getBody()
                                .errorCode())
                .isEqualTo("E0007");
    }
}
