package org.dromara.multiagent.service;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.extra.spring.SpringUtil;
import io.github.linpeilie.Converter;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.bo.*;
import org.dromara.multiagent.domain.vo.SkillFileTreeVo;
import org.dromara.multiagent.mapper.*;
import org.dromara.multiagent.service.impl.MaSkillServiceImpl;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.BeanUtils;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SkillPackageServiceTest {
    @TempDir Path directory;
    private final MaSkillMapper mapper = mock(MaSkillMapper.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SkillPackageService service = new SkillPackageService(mapper, json);
    private MaSkill saved;

    @BeforeAll
    static void conversionContext() {
        var context = new StaticApplicationContext();
        context.getBeanFactory().registerSingleton("converter", new Converter());
        context.refresh(); new SpringUtil().setApplicationContext(context);
    }

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "storageMode", "local");
        ReflectionTestUtils.setField(service, "localStorageDir", directory.toString());
        saved = new MaSkill();
        saved.setId(1L); saved.setSkillKey("test-skill"); saved.setSkillName("测试"); saved.setVersion("1.0.0");
        saved.setSkillMdContent("# 原技能\n\n说明"); saved.setStatus("0"); saved.setScopeType("ALL");
        when(mapper.selectById(1L)).thenAnswer(call -> copy());
        when(mapper.selectOne(any())).thenAnswer(call -> copy());
        when(mapper.updateById(any(MaSkill.class))).thenAnswer(call -> { saved = call.getArgument(0); return 1; });
        when(mapper.insert(any(MaSkill.class))).thenAnswer(call -> { saved = call.getArgument(0); saved.setId(1L); return 1; });
    }

    private MaSkill copy() {
        if (saved == null) { return null; }
        MaSkill skill = new MaSkill(); BeanUtils.copyProperties(saved, skill); return skill;
    }

    static byte[] zip(Map<String, byte[]> entries) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private MockMultipartFile upload(Map<String, byte[]> entries) throws IOException {
        return new MockMultipartFile("file", "cn-web-search-2.4.0.zip", "application/zip", zip(entries));
    }

    private SkillFileEditBo edit(String path, String content) {
        var bo = new SkillFileEditBo(); bo.setPath(path); bo.setContent(content); return bo;
    }

    @Test
    void flatZipExtractsYamlMetaRequirementsAndCanonicalDigestWithoutStorageWrites() throws Exception {
        String markdown = """
            ---
            name: CN_Web Search
            title: Front title
            version: 2.4.0
            description: 搜索网页
            when_to_use: 需要联网时
            ---
            # 中文网页搜索

            第一段说明。
            """;
        var result = service.inspect(upload(Map.of("skill.MD", markdown.getBytes(StandardCharsets.UTF_8),
            "_meta.json", "{\"slug\":\"fallback\",\"version\":\"8.0\"}".getBytes(),
            "scripts/search.py", "print('ok')".getBytes(), "requirements.txt", "# comment\nrequests>=2\n\npyyaml".getBytes(),
            "__MACOSX/._junk", new byte[0], ".DS_Store", new byte[0])));
        assertEquals("cn-web-search", result.getSkillKey());
        assertEquals("中文网页搜索", result.getSkillName()); assertEquals("2.4.0", result.getVersion());
        assertEquals("搜索网页", result.getDescription()); assertEquals("需要联网时", result.getWhenToUse());
        assertTrue(result.isHasScripts()); assertEquals("MEDIUM", result.getSuggestedRiskLevel());
        assertEquals(List.of("requests>=2", "pyyaml"), result.getRequirements());
        assertEquals(4, result.getFiles().size()); assertEquals(64, result.getPackageSha256().length());
        assertTrue(result.getFiles().stream().anyMatch(f -> f.path().equals("SKILL.md") && f.text()));
        assertEquals(1L, result.getExistingSkillId()); assertEquals("1.0.0", result.getExistingVersion());
        verify(mapper, never()).insert(any(MaSkill.class)); verify(mapper, never()).updateById(any(MaSkill.class));
        try (var paths = Files.list(directory)) { assertEquals(0, paths.count()); }
    }

    @Test
    void stripsWrapperAndUsesMetaFallback() throws Exception {
        var parsed = service.parse(zip(Map.of("my-skill/", new byte[0], "my-skill/SKILL.md", "正文段落".getBytes(StandardCharsets.UTF_8),
            "my-skill/_meta.json", "{\"slug\":\"meta-slug\",\"version\":\"3.2\"}".getBytes())), "x.zip");
        assertEquals(Set.of("SKILL.md", "_meta.json"), parsed.entries().keySet());
        assertEquals("meta-slug", parsed.inspect().getSkillKey()); assertEquals("3.2", parsed.inspect().getVersion());
        assertEquals("正文段落", parsed.inspect().getDescription()); assertEquals("LOW", parsed.inspect().getSuggestedRiskLevel());
        assertArrayEquals(parsed.zip(), service.parse(parsed.zip(), "x.zip").zip());
        assertEquals("my-skill", service.parse(zip(Map.of("my-skill/SKILL.md", "# Title".getBytes())), "x.zip").inspect().getSkillKey());
        assertEquals("cn-web-search-2-4-0", service.parse(zip(Map.of("SKILL.md", "body".getBytes())), "cn-web-search-2.4.0.zip").inspect().getSkillKey());
    }

    @Test
    void rejectsMultipleSkillsAndMissingRootWithSpecifiedMessages() throws Exception {
        byte[] multiple = zip(Map.of("a/SKILL.md", new byte[0], "b/SKILL.md", new byte[0]));
        assertEquals("当前仅支持导入单个 Skill 压缩包，检测到多个 SKILL.md",
            assertThrows(ServiceException.class, () -> service.parse(multiple, "x.zip")).getMessage());
        byte[] missing = zip(Map.of("README.md", new byte[0]));
        assertEquals("压缩包根目录缺少必需的 SKILL.md 文件",
            assertThrows(ServiceException.class, () -> service.parse(missing, "x.zip")).getMessage());
        assertThrows(ServiceException.class, () -> service.parse(new byte[]{1,2,3}, "x.zip"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../escape.py", "/absolute.py", "a/../../bad", "a\\bad.py", "C:bad.py", "a//bad", "./bad", "a/\0bad"})
    void rejectsUnsafeZipPaths(String path) throws Exception {
        byte[] bytes = zip(Map.of("SKILL.md", "# skill".getBytes(), path, "text".getBytes()));
        assertThrows(ServiceException.class, () -> service.parse(bytes, "x.zip"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a.exe", "a.dll", "a.so", "a.dylib", "a.bin", "a.msi", "a.com"})
    void rejectsNativeExtensions(String path) throws Exception {
        byte[] bytes = zip(Map.of("SKILL.md", "# skill".getBytes(), path, new byte[0]));
        assertThrows(ServiceException.class, () -> service.parse(bytes, "x.zip"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0x7f454c46, 0xfeedface, 0xfeedfacf, 0xcefaedfe, 0xcffaedfe, 0xcafebabe, 0xbebafeca, 0x4d5a0000})
    void rejectsExecutableMagicEvenWhenRenamed(int magic) throws Exception {
        byte[] bytes = zip(Map.of("SKILL.md", "# skill".getBytes(), "picture.png", java.nio.ByteBuffer.allocate(4).putInt(magic).array()));
        assertThrows(ServiceException.class, () -> service.parse(bytes, "x.zip"));
    }

    @Test
    void rejectsSymlinksInvalidUtf8AndUnsafeYaml() throws Exception {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipArchiveOutputStream(output)) {
            var link = new ZipArchiveEntry("SKILL.md"); link.setUnixMode(0120777);
            zip.putArchiveEntry(link); zip.write("/etc/passwd".getBytes()); zip.closeArchiveEntry();
        }
        assertThrows(ServiceException.class, () -> service.parse(output.toByteArray(), "x.zip"));
        output.reset();
        try (var zip = new ZipArchiveOutputStream(output)) {
            var link = new ZipArchiveEntry("SKILL.md"); link.setExternalAttributes(0120777L << 16);
            zip.putArchiveEntry(link); zip.write("/etc/passwd".getBytes()); zip.closeArchiveEntry();
        }
        assertThrows(ServiceException.class, () -> service.parse(output.toByteArray(), "x.zip"));
        byte[] invalidText = zip(Map.of("SKILL.md", new byte[]{(byte) 0xff}));
        assertThrows(ServiceException.class, () -> service.parse(invalidText, "x.zip"));
        byte[] unsafe = zip(Map.of("SKILL.md", "---\n!!javax.script.ScriptEngineManager []\n---\nbody".getBytes()));
        assertThrows(ServiceException.class, () -> service.parse(unsafe, "x.zip"));
    }

    @Test
    void enforcesArchiveFileCountFileSizeAndExpansionLimits() throws Exception {
        assertThrows(ServiceException.class, () -> service.parse(new byte[20 * 1024 * 1024 + 1], "x.zip"));
        var many = new LinkedHashMap<String, byte[]>(); many.put("SKILL.md", "# skill".getBytes());
        for (int i = 0; i < 200; i++) { many.put("file" + i + ".txt", new byte[0]); }
        byte[] manyZip = zip(many);
        assertThrows(ServiceException.class, () -> service.parse(manyZip, "x.zip"));
        byte[] large = zip(Map.of("SKILL.md", "# skill".getBytes(), "large.txt", new byte[5 * 1024 * 1024 + 1]));
        assertThrows(ServiceException.class, () -> service.parse(large, "x.zip"));
        byte[] bomb = zip(Map.of("SKILL.md", "# skill".getBytes(), "large.txt", new byte[2 * 1024 * 1024]));
        assertEquals("技能包压缩比异常", assertThrows(ServiceException.class, () -> service.parse(bomb, "x.zip")).getMessage());
    }

    @Test
    void rejectsAggregateUncompressedSizeAbove50MbEvenWithSafeCompressionRatio() throws Exception {
        byte[] content = new byte[5 * 1024 * 1024];
        var random = new Random(42);
        for (int i = 0; i < content.length; i++) { content[i] = (byte) ('a' + random.nextInt(4)); }
        Map<String, byte[]> entries = new LinkedHashMap<>(); entries.put("SKILL.md", "# Limits".getBytes());
        for (int i = 0; i < 11; i++) { entries.put("asset" + i + ".txt", content); }
        byte[] bytes = zip(entries);
        assertTrue(bytes.length < 20 * 1024 * 1024);
        assertEquals("技能包解压后不得超过 50MB", assertThrows(ServiceException.class, () -> service.parse(bytes, "x.zip")).getMessage());
    }

    @Test
    void typedHighlyCompressibleTextCanBeReadBackAndDirectoryRenameAcceptsTrailingSlash() {
        String content = "a".repeat(2 * 1024 * 1024);
        service.editFiles(1L, edit("scripts/large.txt", content), "write", null);
        assertEquals(content, service.readFile(1L, "scripts/large.txt").content());
        var rename = new SkillFileEditBo(); rename.setFromPath("scripts/"); rename.setToPath("tools/");
        service.editFiles(1L, rename, "rename", null);
        assertEquals(content, service.readFile(1L, "tools/large.txt").content());
    }

    @Test
    void legacyReadExportAndCompleteIdeCrudSynchronizeMarkdown() throws Exception {
        assertNull(service.files(1L).packageSha256());
        assertEquals(List.of("SKILL.md"), service.files(1L).files().stream().map(f -> f.path()).toList());
        assertEquals(saved.getSkillMdContent(), service.readFile(1L, "SKILL.md").content());
        assertEquals(Set.of("SKILL.md"), service.parse(service.exportPackage(saved), "x.zip").entries().keySet());
        service.editFiles(1L, edit("SKILL.md", "# 新技能\n\n更新正文"), "write", null);
        assertEquals("# 新技能\n\n更新正文", saved.getSkillMdContent());
        assertTrue(Files.exists(Path.of(saved.getPackageStoragePath())));
        service.editFiles(1L, edit("scripts", null), "mkdir", null);
        service.editFiles(1L, edit("scripts/check.py", "print('ok')"), "write", null);
        assertEquals("1", saved.getHasScripts());
        assertTrue(service.readFile(1L, "scripts/check.py").text());
        var rename = new SkillFileEditBo(); rename.setFromPath("scripts"); rename.setToPath("tools");
        SkillFileTreeVo tree = service.editFiles(1L, rename, "rename", null);
        assertTrue(tree.files().stream().anyMatch(f -> f.path().equals("tools/check.py")));
        rename.setFromPath("tools/check.py"); rename.setToPath("tools/main.py");
        service.editFiles(1L, rename, "rename", null);
        var image = new MockMultipartFile("file", "pic.png", "image/png", new byte[]{(byte) 0x89, 'P', 'N', 'G', 0});
        service.editFiles(1L, edit("pic.png", null), "upload", image);
        assertTrue(service.readFile(1L, "pic.png").base64Preview().startsWith("data:image/png;base64,"));
        assertTrue(service.readFile(1L, "pic.png").binary()); assertNull(service.readFile(1L, "pic.png").content());
        var binary = new MockMultipartFile("file", "x.dat", "application/octet-stream", new byte[]{0,1});
        service.editFiles(1L, edit("x.dat", null), "upload", binary);
        service.editFiles(1L, edit("empty.txt", null), "upload", new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]));
        assertEquals("", service.readFile(1L, "empty.txt").content());
        assertNull(service.readFile(1L, "x.dat").base64Preview());
        service.editFiles(1L, edit("tools", null), "delete", null);
        assertEquals("0", saved.getHasScripts());
        assertThrows(ServiceException.class, () -> service.readFile(1L, "tools/main.py"));
        assertEquals(saved.getPackageSha256(), service.parse(service.exportPackage(saved), "x.zip").inspect().getPackageSha256());
        try (var paths = Files.list(directory.resolve("skills/s1"))) { assertEquals(1, paths.count()); }
    }

    @Test
    void guardsSkillMarkdownConflictsPathsAndOptimisticVersion() throws Exception {
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("skill.md", null), "delete", null));
        var rename = new SkillFileEditBo(); rename.setFromPath("SKILL.md"); rename.setToPath("README.md");
        assertThrows(ServiceException.class, () -> service.editFiles(1L, rename, "rename", null));
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("../bad", "x"), "write", null));
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("x".repeat(241), "x"), "write", null));
        service.editFiles(1L, edit("a.txt", "a"), "write", null);
        var stale = edit("a.txt", "changed"); stale.setExpectedSha256("stale");
        assertEquals(409, assertThrows(ServiceException.class, () -> service.editFiles(1L, stale, "write", null)).getCode());
        assertEquals("a", service.readFile(1L, "a.txt").content());
        stale.setExpectedSha256(saved.getPackageSha256()); service.editFiles(1L, stale, "write", null);
        assertEquals("changed", service.readFile(1L, "a.txt").content());
        rename.setFromPath("a.txt"); rename.setToPath("SKILL.md");
        assertThrows(ServiceException.class, () -> service.editFiles(1L, rename, "rename", null));
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("a.txt/child.txt", "x"), "write", null));
        var malicious = new MockMultipartFile("file", "x.png", "image/png", new byte[]{'M','Z',1,2});
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("x.png", null), "upload", malicious));
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("a.txt", "a".repeat(5 * 1024 * 1024 + 1)), "write", null));
    }

    @Test
    void jsonEditSynchronizesStoredZipAndLeavesOtherFiles() throws Exception {
        service.replacePackage(1L, upload(Map.of("SKILL.md", "# Before".getBytes(), "note.txt", "keep".getBytes())));
        var crud = new MaSkillServiceImpl(mapper, mock(MaAgentBindingMapper.class), mock(MaResourceAuthMapper.class), service);
        var bo = new MaSkillBo(); bo.setId(1L); bo.setSkillKey("test-skill"); bo.setSkillName("测试"); bo.setSkillMdContent("# After");
        assertTrue(crud.updateByBo(bo));
        assertEquals("# After", service.readFile(1L, "SKILL.md").content());
        assertEquals("keep", service.readFile(1L, "note.txt").content());
    }

    @Test
    void importRequiresExactBranchPermissionAndPreservesIdentity() throws Exception {
        var file = upload(Map.of("SKILL.md", "---\nname: test-skill\n---\n# imported".getBytes()));
        var bo = new SkillPackageImportBo();
        assertEquals("技能标识已存在，请勾选覆盖升级或修改技能标识",
            assertThrows(ServiceException.class, () -> service.importPackage(file, bo)).getMessage());
        bo.setOverwrite(true);
        try (var permissions = mockStatic(StpUtil.class)) {
            var vo = service.importPackage(file, bo);
            assertEquals(1L, vo.getId()); assertEquals("imported", vo.getSkillName());
            permissions.verify(() -> StpUtil.checkPermission("multiAgent:skill:edit"));
            verify(mapper, never()).insert(any(MaSkill.class));
        }
        saved = null;
        try (var permissions = mockStatic(StpUtil.class)) {
            assertEquals(1L, service.importPackage(file, new SkillPackageImportBo()).getId());
            permissions.verify(() -> StpUtil.checkPermission("multiAgent:skill:add"));
        }
        bo.setSkillKey("invalid/key");
        assertThrows(ServiceException.class, () -> service.importPackage(file, bo));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void defersOldPackageDeletionUntilCommitAndRemovesNewOnRollback(boolean commit) throws Exception {
        service.editFiles(1L, edit("a.txt", "before"), "write", null);
        String old = saved.getPackageStoragePath();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.editFiles(1L, edit("a.txt", "after"), "write", null);
            String replacement = saved.getPackageStoragePath();
            assertTrue(Files.exists(Path.of(old))); assertTrue(Files.exists(Path.of(replacement)));
            for (var callback : TransactionSynchronizationManager.getSynchronizations()) {
                callback.afterCompletion(commit ? TransactionSynchronization.STATUS_COMMITTED : TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertEquals(!commit, Files.exists(Path.of(old))); assertEquals(commit, Files.exists(Path.of(replacement)));
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }

    @Test
    void databaseFailureCleansNewPackageAndKeepsOld() throws Exception {
        service.editFiles(1L, edit("a.txt", "before"), "write", null);
        String old = saved.getPackageStoragePath();
        when(mapper.updateById(any(MaSkill.class))).thenReturn(0);
        assertThrows(ServiceException.class, () -> service.editFiles(1L, edit("a.txt", "after"), "write", null));
        assertTrue(Files.exists(Path.of(old)));
        try (var paths = Files.list(directory.resolve("skills/s1"))) { assertEquals(1, paths.count()); }
    }

    @Test
    void ossModeUsesPrivateSkillPrefixAndRollsBackNewObject() throws Exception {
        ReflectionTestUtils.setField(service, "storageMode", "oss");
        OssClient client = mock(OssClient.class);
        try (var factory = mockStatic(OssFactory.class)) {
            factory.when(() -> OssFactory.instance("minio")).thenReturn(client);
            TransactionSynchronizationManager.initSynchronization();
            try {
                service.replacePackage(1L, upload(Map.of("SKILL.md", "# OSS".getBytes())));
                assertTrue(saved.getPackageStoragePath().matches("oss://minio/multi-agent/skills/s1/[a-f0-9-]{36}\\.zip"));
                verify(client).upload(matches("multi-agent/skills/s1/[a-f0-9-]{36}\\.zip"), any(byte[].class));
                for (var callback : TransactionSynchronizationManager.getSynchronizations()) { callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK); }
                verify(client).delete(saved.getPackageStoragePath().substring("oss://minio/".length()));
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
        }
    }
}
