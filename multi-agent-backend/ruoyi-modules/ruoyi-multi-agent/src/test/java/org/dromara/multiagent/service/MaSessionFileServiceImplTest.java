package org.dromara.multiagent.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.multiagent.controller.MaInternalFileController;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.MaSessionFile;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.dromara.multiagent.mapper.MaSessionFileMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.dromara.multiagent.service.impl.MaSessionFileServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MaSessionFileServiceImplTest {
    private static final String KEY = "multi-agent/u10/s1/input/unique_report.pdf";
    private static final String SIGNED_URL = "https://storage.example/report.pdf?X-Amz-Signature=test-secret";
    private static final String PATH = "/multiAgent/internal/file/presign/100";
    private static final String TOKEN_HEADER = "X-Internal-User-Token";
    private final MaSessionFileMapper files = mock(MaSessionFileMapper.class);
    private final MaSessionMapper sessions = mock(MaSessionMapper.class);
    private final MaSessionFileServiceImpl service = new MaSessionFileServiceImpl(files, mock(IMaSessionService.class),
        sessions, mock(MaMessageMapper.class));
    private final MaSessionFile file = new MaSessionFile();
    private final MaSession session = new MaSession();
    private final InternalUserClaims claims = new InternalUserClaims(10L, null, List.of(), "session-a", "trace-a");

    @BeforeEach
    void setup() {
        session.setId(1L); session.setUserId(10L); session.setSessionKey("session-a");
        file.setId(100L); file.setSessionId(1L); file.setUserId(10L);
        file.setDirection("INPUT"); file.setFileName("report.pdf"); file.setStoragePath("oss://archive/" + KEY);
        when(files.selectById(100L)).thenReturn(file);
        when(sessions.selectById(1L)).thenReturn(session);
    }

    @ParameterizedTest
    @CsvSource({",300", "-2147483648,60", "59,60", "60,60", "165,165", "300,300", "301,300", "2147483647,300"})
    void signsOnlyTheStoredObjectAndClampsTtl(Integer requested, int expected) {
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("archive")).thenReturn(client);
            when(client.presignGetUrl(KEY, Duration.ofSeconds(expected))).thenReturn(SIGNED_URL);
            assertEquals(Map.of("url", SIGNED_URL, "fileName", "report.pdf", "expiresInSeconds", expected),
                service.presignInternal(100L, claims, requested));
            verify(client).presignGetUrl(KEY, Duration.ofSeconds(expected));
            verifyNoMoreInteractions(client);
        }
    }

    @Test
    void outputFileAuditContainsIdentityAndTtlButNoSignedUrl() {
        String outputKey = "multi-agent/u10/s1/output/unique_report.pdf";
        file.setDirection("OUTPUT"); file.setStoragePath("oss://archive/" + outputKey);
        OssClient client = mock(OssClient.class);
        Logger logger = (Logger) LoggerFactory.getLogger(MaSessionFileServiceImpl.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("archive")).thenReturn(client);
            when(client.presignGetUrl(outputKey, Duration.ofSeconds(300))).thenReturn(SIGNED_URL);
            assertEquals(SIGNED_URL, service.presignInternal(100L, claims, null).get("url"));
            assertEquals(List.of("按需签发短期文件下载链接 userId=10, sessionId=1, fileId=100, ttlSeconds=300"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
    }

    @Test
    void rejectsMissingIdentityAndFileIdBeforeAccessingStorage() {
        assertThrows(ServiceException.class, () -> service.presignInternal(null, claims, null));
        assertThrows(ServiceException.class, () -> service.presignInternal(100L, null, null));
        assertThrows(ServiceException.class, () -> service.presignInternal(100L,
            new InternalUserClaims(null, null, List.of(), "session-a", "trace-a"), null));
        assertThrows(ServiceException.class, () -> service.presignInternal(100L,
            new InternalUserClaims(10L, null, List.of(), null, "trace-a"), null));
        verifyNoInteractions(files, sessions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing-file", "foreign-file", "missing-session", "foreign-session", "wrong-key", "wrong-id"})
    void rejectsInvalidFileAndSessionOwnershipBeforeSigning(String scenario) {
        switch (scenario) {
            case "missing-file" -> when(files.selectById(100L)).thenReturn(null);
            case "foreign-file" -> file.setUserId(20L);
            case "missing-session" -> when(sessions.selectById(1L)).thenReturn(null);
            case "foreign-session" -> session.setUserId(20L);
            case "wrong-key" -> session.setSessionKey("session-b");
            case "wrong-id" -> session.setId(2L);
        }
        try (var factory = mockStatic(OssFactory.class)) {
            assertEquals("文件不存在或无权访问", assertThrows(ServiceException.class,
                () -> service.presignInternal(100L, claims, 100)).getMessage());
            factory.verifyNoInteractions();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"u20/s1/input/x", "u10/s2/input/x", "u10/s1/output/x", "u10/s1/input/../x"})
    void rejectsForeignOrUnsafeObjectKeys(String suffix) {
        file.setStoragePath("oss://archive/multi-agent/" + suffix);
        try (var factory = mockStatic(OssFactory.class)) {
            assertThrows(ServiceException.class, () -> service.presignInternal(100L, claims, null));
            factory.verifyNoInteractions();
        }
    }

    @Test
    void refusesLocalFilesEvenWhenDefaultStorageIsOss() {
        file.setStoragePath("/tmp/local/report.pdf");
        try (var factory = mockStatic(OssFactory.class)) {
            assertEquals("当前文件未存储在对象存储，不支持生成临时下载链接", assertThrows(ServiceException.class,
                () -> service.presignInternal(100L, claims, null)).getMessage());
            factory.verifyNoInteractions();
        }
    }

    @Test
    void presignEndpointRequiresSignedIdentityAndAcceptsOptionalIntegerTtl() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        var jwt = new InternalJwtService("test-internal-token-key-for-file-presign-123", 300, json);
        var mvc = MockMvcBuilders.standaloneSetup(new MaInternalFileController(jwt, service))
            .setMessageConverters(new JacksonJsonHttpMessageConverter(json)).build();
        String token = jwt.sign(claims);
        mvc.perform(post(PATH)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header(TOKEN_HEADER, "invalid")).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).header(TOKEN_HEADER, token).contentType("application/json").content("{\"ttlSeconds\":2.5}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(files, sessions);
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("archive")).thenReturn(client);
            String other = jwt.sign(new InternalUserClaims(20L, null, List.of(), "session-a", "trace-b"));
            mvc.perform(post(PATH).header(TOKEN_HEADER, other)).andExpect(status().isForbidden());
            factory.verifyNoInteractions();
            when(client.presignGetUrl(eq(KEY), any(Duration.class))).thenReturn(SIGNED_URL);
            mvc.perform(post(PATH).header(TOKEN_HEADER, token)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.data.url").value(SIGNED_URL))
                .andExpect(jsonPath("$.data.fileName").value("report.pdf"));
            mvc.perform(post(PATH).header(TOKEN_HEADER, token).contentType("application/json").content("{\"ttlSeconds\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.expiresInSeconds").value(60));
            verify(client).presignGetUrl(KEY, Duration.ofSeconds(300));
            verify(client).presignGetUrl(KEY, Duration.ofSeconds(60));
        }
    }

    @Test
    void signingFailureNeverEchoesStorageClientExceptions() {
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("archive")).thenReturn(client);
            when(client.presignGetUrl(eq(KEY), any())).thenThrow(new IllegalArgumentException(SIGNED_URL));
            var failure = assertThrows(ServiceException.class, () -> service.presignInternal(100L, claims, null));
            assertEquals("生成临时下载链接失败", failure.getMessage());
            assertNull(failure.getCause());
        }
    }
}
