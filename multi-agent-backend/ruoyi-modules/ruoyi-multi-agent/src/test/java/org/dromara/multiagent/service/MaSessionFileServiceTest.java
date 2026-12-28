package org.dromara.multiagent.service;

import cn.hutool.extra.spring.SpringUtil;
import io.github.linpeilie.Converter;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.multiagent.controller.MaInternalFileController;
import org.dromara.multiagent.domain.*;
import org.dromara.multiagent.domain.bo.MaFileOutputBo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaSessionFileServiceImpl;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.io.OutputStream;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MaSessionFileServiceTest {
    @TempDir
    Path root;
    private final MaSessionFileMapper files = mock(MaSessionFileMapper.class);
    private final IMaSessionService ownership = mock(IMaSessionService.class);
    private final MaSessionMapper sessions = mock(MaSessionMapper.class);
    private final MaMessageMapper messages = mock(MaMessageMapper.class);
    private final MaSessionFileServiceImpl service = new MaSessionFileServiceImpl(files, ownership, sessions, messages);
    private final MaSession session = new MaSession();
    private final AtomicReference<MaSessionFile> stored = new AtomicReference<>();
    private final InternalUserClaims claims = new InternalUserClaims(10L, null, List.of(), "session-a", "trace-a");
    private MockedStatic<LoginHelper> login;

    @BeforeAll
    static void converterContext() {
        StaticApplicationContext context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.refresh();
        new SpringUtil().setApplicationContext(context);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "file-test"), MaSession.class);
    }

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "localStorageDir", root.toString());
        ReflectionTestUtils.setField(service, "storageMode", "local");
        session.setId(1L); session.setUserId(10L); session.setSessionKey("session-a");
        when(ownership.requireOwned(1L)).thenReturn(session);
        when(sessions.selectById(1L)).thenReturn(session);
        when(sessions.selectOne(any())).thenReturn(session);
        when(sessions.update(isNull(), any())).thenReturn(1);
        when(files.insert(any(MaSessionFile.class))).thenAnswer(call -> {
            MaSessionFile file = call.getArgument(0); file.setId(100L); stored.set(file); return 1;
        });
        when(files.selectById(100L)).thenAnswer(call -> stored.get());
        login = mockStatic(LoginHelper.class); login.when(LoginHelper::getUserId).thenReturn(10L);
    }

    @AfterEach
    void closeLogin() { login.close(); }

    @Test
    void uploadsToOssAndProxiesOwnedDownloadWithoutPublicUrl() throws Exception {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        AtomicReference<byte[]> uploadedBytes = new AtomicReference<>();
        when(client.upload(anyString(), any(Path.class))).thenAnswer(call -> {
            uploadedBytes.set(Files.readAllBytes(call.getArgument(1)));
            return null;
        });
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            doAnswer(call -> { ((OutputStream) call.getArgument(1)).write("hello".getBytes(StandardCharsets.UTF_8)); return null; })
                .when(client).download(anyString(), any(OutputStream.class));
            var vo = service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)));
            String key = stored.get().getStoragePath().substring("oss://minio/".length());
            assertTrue(key.startsWith("multi-agent/u10/s1/input/"));
            verify(client).upload(eq(key), any(Path.class));
            assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), uploadedBytes.get());
            assertFalse(JsonMapper.builder().build().writeValueAsString(vo).contains("oss://"));
            MockHttpServletResponse response = new MockHttpServletResponse();
            service.download(100L, response);
            assertEquals("hello", response.getContentAsString());
            assertNull(response.getHeader("Location"));
            verify(client).download(eq(key), any(OutputStream.class));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void removesOssObjectOnlyWhenTransactionRollsBack(boolean rollback) {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            TransactionSynchronizationManager.initSynchronization();
            try {
                service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
                String key = stored.get().getStoragePath().substring("oss://minio/".length());
                assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
                for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                    synchronization.afterCompletion(rollback ? TransactionSynchronization.STATUS_ROLLED_BACK : TransactionSynchronization.STATUS_COMMITTED);
                }
                verify(client, rollback ? times(1) : never()).delete(key);
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
        }
    }

    @Test
    void cleansOssUploadWhenDatabaseInsertFails() {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        when(files.insert(any(MaSessionFile.class))).thenThrow(new ServiceException("database failed"));
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            assertThrows(ServiceException.class, () -> service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1})));
            verify(client).delete(startsWith("multi-agent/u10/s1/input/"));
        }
    }

    @Test
    void rejectsOssDownloadForOtherUsersOrForeignObjectKeys() {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
            login.when(LoginHelper::getUserId).thenReturn(20L);
            assertThrows(ServiceException.class, () -> service.download(100L, new MockHttpServletResponse()));
            assertThrows(ServiceException.class, () -> service.downloadInternal(100L,
                new InternalUserClaims(20L, null, List.of(), "session-a", "trace-a"), new MockHttpServletResponse()));
            login.when(LoginHelper::getUserId).thenReturn(10L);
            stored.get().setStoragePath("oss://minio/multi-agent/u20/s1/input/foreign.txt");
            assertThrows(ServiceException.class, () -> service.download(100L, new MockHttpServletResponse()));
            verify(client, never()).download(anyString(), any(OutputStream.class));
        }
    }

    @Test
    void storesGatewayOutputInOssAndDownloadsWithInternalIdentity() throws Exception {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            doAnswer(call -> { ((OutputStream) call.getArgument(1)).write("artifact".getBytes(StandardCharsets.UTF_8)); return null; })
                .when(client).download(anyString(), any(OutputStream.class));
            assertEquals("OUTPUT", service.saveOutput(output(), claims).getDirection());
            String key = stored.get().getStoragePath().substring("oss://minio/".length());
            assertTrue(key.startsWith("multi-agent/u10/s1/output/"));
            MockHttpServletResponse response = new MockHttpServletResponse();
            service.downloadInternal(100L, claims, response);
            assertEquals("artifact", response.getContentAsString());
            assertEquals("report.txt", service.prepareInputFiles(session, List.of(100L), "http://localhost").getFirst().get("fileName"));
        }
    }

    @Test
    void emptyOssConfigUsesDefaultClientAndPersistsItsStableKey() {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        ReflectionTestUtils.setField(service, "ossConfigKey", "");
        OssClient client = mock(OssClient.class); when(client.clientId()).thenReturn("default-minio");
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(OssFactory::instance).thenReturn(client);
            service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
            assertTrue(stored.get().getStoragePath().startsWith("oss://default-minio/multi-agent/u10/s1/input/"));
            factory.verify(OssFactory::instance);
        }
    }

    @Test
    void historicalLocalFileStillDownloadsAfterSwitchToOss() {
        service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{7}));
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        try (var factory = mockStatic(OssFactory.class)) {
            MockHttpServletResponse response = new MockHttpServletResponse(); service.download(100L, response);
            assertArrayEquals(new byte[]{7}, response.getContentAsByteArray());
            factory.verifyNoInteractions();
        }
    }

    @Test
    void uploadsAndDownloadsOwnedFileWithSafeHeaders() throws Exception {
        var vo = service.upload(1L, new MockMultipartFile("file", "销售 明细.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)));
        assertEquals("INPUT", vo.getDirection()); assertEquals(5L, vo.getFileSize());
        assertTrue(Path.of(stored.get().getStoragePath()).startsWith(root.toRealPath().resolve("10/1")));
        MockHttpServletResponse response = new MockHttpServletResponse(); service.download(100L, response);
        assertEquals("hello", response.getContentAsString());
        assertTrue(response.getHeader("Content-Disposition").contains("filename*="));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
    }

    @Test
    void blocksOtherUsersFromUploadAndDownload() {
        when(ownership.requireOwned(2L)).thenThrow(new ServiceException("会话不存在或无权访问"));
        assertThrows(ServiceException.class, () -> service.upload(2L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1})));
        MaSessionFile foreign = new MaSessionFile(); foreign.setUserId(20L); foreign.setSessionId(2L); stored.set(foreign);
        assertThrows(ServiceException.class, () -> service.download(100L, new MockHttpServletResponse()));
        verify(files, never()).insert(any(MaSessionFile.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../a.txt", "a/b.txt", "a\\b.txt", ".", "..", "a\n.txt", ""})
    void rejectsTraversalAndInvalidNames(String name) {
        assertThrows(ServiceException.class, () -> service.upload(1L, new MockMultipartFile("file", name, "text/plain", new byte[]{1})));
        verify(files, never()).insert(any(MaSessionFile.class));
    }

    @Test
    void rejectsFilesLargerThan50MbBeforeReadingStream() throws Exception {
        var file = mock(org.springframework.web.multipart.MultipartFile.class);
        when(file.getSize()).thenReturn(MaSessionFileServiceImpl.MAX_FILE_SIZE + 1);
        assertThrows(ServiceException.class, () -> service.upload(1L, file));
        verify(file, never()).getInputStream();
    }

    @Test
    void internalDownloadRequiresMatchingUserAndSessionKey() {
        service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
        assertThrows(ServiceException.class, () -> service.downloadInternal(100L,
            new InternalUserClaims(20L, null, List.of(), "session-a", "trace-a"), new MockHttpServletResponse()));
        assertThrows(ServiceException.class, () -> service.downloadInternal(100L,
            new InternalUserClaims(10L, null, List.of(), "session-b", "trace-a"), new MockHttpServletResponse()));
        MockHttpServletResponse response = new MockHttpServletResponse(); service.downloadInternal(100L, claims, response);
        assertEquals(1, response.getContentAsByteArray().length);
    }

    @Test
    void inputFilesCannotReferenceAnotherSession() {
        service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
        var inputs = service.prepareInputFiles(session, List.of(100L), "http://localhost:8080");
        assertEquals("http://localhost:8080/multiAgent/internal/file/download/100", inputs.getFirst().get("downloadUrl"));
        stored.get().setSessionId(2L);
        assertThrows(ServiceException.class, () -> service.prepareInputFiles(session, List.of(100L), "http://localhost:8080"));
    }

    @Test
    void rejectsSymlinkFilesAndStoragePathsOutsideOwnedDirectory() throws Exception {
        service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1}));
        Path outside = Files.writeString(root.resolve("outside.txt"), "secret");
        Path link = root.resolve("10/1/link.txt"); Files.createSymbolicLink(link, outside);
        stored.get().setStoragePath(link.toString());
        assertThrows(ServiceException.class, () -> service.download(100L, new MockHttpServletResponse()));
        stored.get().setStoragePath(outside.toString());
        assertThrows(ServiceException.class, () -> service.download(100L, new MockHttpServletResponse()));
    }

    @Test
    void savesGatewayOutputWithIntegrityCheckAndReturnsFileId() throws Exception {
        MaFileOutputBo bo = output();
        JsonMapper json = JsonMapper.builder().build();
        InternalJwtService jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, json);
        MaInternalFileController controller = new MaInternalFileController(jwt, service);
        var response = controller.output(jwt.sign(claims), bo);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("100", response.getBody().getData().get("fileId"));
        assertEquals("OUTPUT", stored.get().getDirection());
        assertEquals("artifact", Files.readString(Path.of(stored.get().getStoragePath())));
        MockHttpServletResponse download = new MockHttpServletResponse(); controller.download(100L, jwt.sign(claims), download);
        assertEquals("artifact", download.getContentAsString());
    }

    @Test
    void rejectsForgedCallbackIdentityHashOrPath() throws Exception {
        MaFileOutputBo wrongUser = output(); wrongUser.setUserId(20L);
        assertThrows(ServiceException.class, () -> service.saveOutput(wrongUser, claims));
        MaFileOutputBo bo = output(); bo.setSha256("0".repeat(64)); MaFileOutputBo wrongHash = bo;
        assertThrows(ServiceException.class, () -> service.saveOutput(wrongHash, claims));
        bo = output(); bo.setSandboxPath("/workspace/outputs/../secret.txt"); MaFileOutputBo wrongPath = bo;
        assertThrows(ServiceException.class, () -> service.saveOutput(wrongPath, claims));
        verify(files, never()).insert(any(MaSessionFile.class));
    }

    @Test
    void rejectsMissingInternalJwtBeforeStorageAccess() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        var jwt = new InternalJwtService("dev-multi-agent-internal-jwt-secret-change-me-32bytes", 300, json);
        var controller = new MaInternalFileController(jwt, service);
        assertEquals(401, controller.output(null, output()).getStatusCode().value());
        MockHttpServletResponse response = new MockHttpServletResponse(); controller.download(100L, null, response);
        assertEquals(401, response.getStatus());
        verifyNoInteractions(files);
    }

    @Test
    void doesNotWriteFilesAfterSessionWasDeleted() throws Exception {
        when(sessions.update(isNull(), any())).thenReturn(0);
        assertThrows(ServiceException.class, () -> service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1})));
        verify(files, never()).insert(any(MaSessionFile.class));
        try (var paths = Files.walk(root)) { assertEquals(0, paths.filter(Files::isRegularFile).count()); }
    }

    @Test
    void removesPhysicalFileWhenDatabaseWriteFails() throws Exception {
        when(files.insert(any(MaSessionFile.class))).thenThrow(new ServiceException("database failed"));
        assertThrows(ServiceException.class, () -> service.upload(1L, new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1})));
        try (var paths = Files.walk(root)) { assertEquals(0, paths.filter(Files::isRegularFile).count()); }
    }

    private MaFileOutputBo output() throws Exception {
        byte[] bytes = "artifact".getBytes(StandardCharsets.UTF_8);
        MaFileOutputBo bo = new MaFileOutputBo(); bo.setSessionId("session-a"); bo.setUserId(10L); bo.setTraceId("trace-a");
        bo.setFileName("report.txt"); bo.setSandboxPath("/workspace/outputs/report.txt"); bo.setContentType("text/plain");
        bo.setSize((long) bytes.length); bo.setSha256(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        bo.setContentBase64(Base64.getEncoder().encodeToString(bytes)); return bo;
    }
}
