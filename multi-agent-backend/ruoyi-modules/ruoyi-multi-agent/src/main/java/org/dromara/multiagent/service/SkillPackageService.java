package org.dromara.multiagent.service;

import cn.dev33.satoken.stp.StpUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.multiagent.domain.MaSkill;
import org.dromara.multiagent.domain.SkillPackageData;
import org.dromara.multiagent.domain.bo.SkillFileEditBo;
import org.dromara.multiagent.domain.bo.SkillPackageImportBo;
import org.dromara.multiagent.domain.vo.*;
import org.dromara.multiagent.mapper.MaSkillMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 单技能包校验、规范化、私有存储与 IDE 编辑；数据库事务持有技能行锁避免并发丢失更新。 */
@Slf4j
@RequiredArgsConstructor
@Service
public class SkillPackageService {
    private static final int MB = 1024 * 1024;
    private static final Set<String> SCRIPTS = Set.of("py", "sh", "js", "ts", "mjs", "cjs", "rb", "pl");
    private static final Set<String> TEXT = Set.of("md", "txt", "py", "sh", "js", "ts", "mjs", "cjs", "rb", "pl",
        "json", "yml", "yaml", "toml", "ini", "cfg", "csv", "sql", "xml", "html", "css", "svg", "env", "example",
        "rst", "properties", "conf", "bat", "ps1", "gitignore", "dockerignore", "tsx", "jsx");
    private static final Pattern HEADING = Pattern.compile("(?m)^#\\s+(.+?)\\s*#*\\s*$");
    private final MaSkillMapper skillMapper;
    private final JsonMapper jsonMapper;
    @Autowired(required = false)
    private ObjectProvider<IMaResourceVersionService> resourceVersionServiceProvider;
    @Value("${multi-agent.file.storage-mode:oss}")
    private String storageMode = "oss";
    @Value("${multi-agent.file.oss-config-key:minio}")
    private String ossConfigKey = "minio";
    @Value("${multi-agent.file.local-storage-dir:${java.io.tmpdir}/multi-agent-files}")
    private String localStorageDir = System.getProperty("java.io.tmpdir") + "/multi-agent-files";

    /** 只在内存中校验、规范化并查询重名，不写入数据库或存储。 */
    public SkillPackageInspectVo inspect(MultipartFile file) {
        SkillPackageInspectVo result = parse(readUpload(file, 20 * MB), file.getOriginalFilename()).inspect();
        MaSkill existing = skillMapper.selectOne(QueryBuilder.lambda(MaSkill.class)
            .eq(MaSkill::getSkillKey, result.getSkillKey()).build());
        if (existing != null) {
            result.setExistingSkillId(existing.getId());
            result.setExistingVersion(existing.getVersion());
        }
        return result;
    }

    /** 读取中央目录属性以拒绝符号链接，限制实际解压字节并移除单层包装目录。 */
    public SkillPackageData parse(byte[] bytes, String filename) {
        if (bytes == null || bytes.length > 20 * MB) { throw new ServiceException("技能压缩包不得超过 20MB"); }
        LinkedHashMap<String, byte[]> entries = new LinkedHashMap<>();
        long total = 0;
        int count = 0;
        try (ZipFile zip = ZipFile.builder().setSeekableByteChannel(new SeekableInMemoryByteChannel(bytes)).get()) {
            var iterator = zip.getEntries();
            while (iterator.hasMoreElements()) {
                ZipArchiveEntry entry = iterator.nextElement();
                if (++count > 200) { throw new ServiceException("技能包文件数不得超过 200"); }
                // Commons Compress 会将 DOS 条目反斜杠转换为斜杠，必须先校验未转换的原始名称。
                safePath(new String(entry.getRawName(), StandardCharsets.UTF_8), entry.isDirectory());
                String path = safePath(entry.getName(), entry.isDirectory());
                if (entry.isUnixSymlink() || (entry.getExternalAttributes() >> 16 & 0170000) == 0120000) {
                    throw new ServiceException("技能包不允许包含符号链接");
                }
                if (noise(path)) { continue; }
                byte[] content;
                try (InputStream input = zip.getInputStream(entry)) { content = input.readNBytes(5 * MB + 1); }
                if (content.length > 5 * MB) { throw new ServiceException("单个文件不得超过 5MB"); }
                total += content.length;
                if (total > 50 * MB) { throw new ServiceException("技能包解压后不得超过 50MB"); }
                if (content.length > MB && content.length > Math.max(1, entry.getCompressedSize()) * 100L
                    || total > MB && total > bytes.length * 100L) {
                    throw new ServiceException("技能包压缩比异常");
                }
                checkBinary(path, content);
                if (entries.putIfAbsent(path, content) != null) { throw new ServiceException("技能包存在重复路径"); }
            }
        } catch (IOException | IllegalArgumentException e) { throw new ServiceException("技能 ZIP 文件无效", e); }
        long skillRoots = entries.keySet().stream().filter(p -> p.equalsIgnoreCase("SKILL.md")
            || p.matches("(?i)^[^/]+/SKILL\\.md$")).count();
        if (skillRoots > 1) { throw new ServiceException("当前仅支持导入单个 Skill 压缩包，检测到多个 SKILL.md"); }
        String wrapper = null;
        if (entries.keySet().stream().noneMatch(p -> p.equalsIgnoreCase("SKILL.md"))) {
            Set<String> roots = new HashSet<>();
            for (String path : entries.keySet()) { roots.add(path.split("/", 2)[0]); }
            if (roots.size() == 1) {
                String root = roots.iterator().next();
                if (entries.keySet().stream().anyMatch(p -> p.equalsIgnoreCase(root + "/SKILL.md"))) { wrapper = root; }
            }
            if (wrapper == null) { throw new ServiceException("压缩包根目录缺少必需的 SKILL.md 文件"); }
        }
        LinkedHashMap<String, byte[]> normalized = new LinkedHashMap<>();
        for (var entry : entries.entrySet()) {
            String path = wrapper == null ? entry.getKey() : entry.getKey().substring(wrapper.length() + 1);
            if (path.isEmpty()) { continue; }
            if (path.equalsIgnoreCase("SKILL.md")) { path = "SKILL.md"; }
            if (normalized.putIfAbsent(path, entry.getValue()) != null) { throw new ServiceException("技能包存在重复路径"); }
        }
        String fallback = wrapper == null ? Objects.toString(filename, "skill").replaceFirst("(?i)\\.zip$", "") : wrapper;
        return normalize(normalized, fallback);
    }

    /** 从已校验文件重建确定性的 ZIP、清单、摘要与元数据，所有 IDE 操作共用同一约束。 */
    private SkillPackageData normalize(Map<String, byte[]> source, String fallback) {
        if (!source.containsKey("SKILL.md")) { throw new ServiceException("压缩包根目录缺少必需的 SKILL.md 文件"); }
        if (source.size() > 200) { throw new ServiceException("技能包文件数不得超过 200"); }
        LinkedHashMap<String, byte[]> entries = new LinkedHashMap<>();
        List<SkillPackageFileVo> files = new ArrayList<>();
        long total = 0;
        boolean scripts = false;
        for (String original : new TreeSet<>(source.keySet())) {
            boolean directory = original.endsWith("/");
            String path = safePath(original, directory);
            if (noise(path)) { throw new ServiceException("不允许写入被忽略的技能包路径"); }
            byte[] content = source.get(original);
            if (content.length > 5 * MB) { throw new ServiceException("单个文件不得超过 5MB"); }
            total += content.length;
            if (total > 50 * MB) { throw new ServiceException("技能包解压后不得超过 50MB"); }
            checkBinary(path, content);
            String stem = directory ? path.substring(0, path.length() - 1) : path;
            if (source.containsKey(directory ? stem : path + "/")) { throw new ServiceException("文件与目录路径冲突"); }
            int slash = stem.indexOf('/');
            while (slash >= 0) {
                if (source.containsKey(stem.substring(0, slash))) { throw new ServiceException("文件与目录路径冲突"); }
                slash = stem.indexOf('/', slash + 1);
            }
            boolean text = !directory && isText(path, content);
            boolean script = !directory && SCRIPTS.contains(extension(path));
            scripts |= script;
            entries.put(path, content);
            files.add(new SkillPackageFileVo(path, content.length, directory, text, script, mimeType(path, text)));
        }
        byte[] md = entries.get("SKILL.md");
        if (!isText("SKILL.md", md)) { throw new ServiceException("SKILL.md 必须是 UTF-8 文本"); }
        String markdown = new String(md, StandardCharsets.UTF_8);
        String body = markdown.replaceFirst("^\\uFEFF", "");
        Map<?, ?> front = Map.of();
        if (body.startsWith("---\n") || body.startsWith("---\r\n")) {
            var end = Pattern.compile("(?m)^---\\s*$").matcher(body);
            end.find();
            int start = end.end();
            if (!end.find()) { throw new ServiceException("SKILL.md YAML frontmatter 未闭合"); }
            try {
                LoaderOptions options = new LoaderOptions();
                options.setAllowDuplicateKeys(false);
                options.setMaxAliasesForCollections(20);
                options.setNestingDepthLimit(20);
                Object loaded = new Yaml(new SafeConstructor(options)).load(body.substring(start, end.start()));
                if (loaded != null && !(loaded instanceof Map<?, ?>)) { throw new ServiceException("技能元数据必须为 YAML 对象"); }
                if (loaded instanceof Map<?, ?> map) { front = map; }
            } catch (org.yaml.snakeyaml.error.YAMLException e) { throw new ServiceException("SKILL.md YAML 元数据无效", e); }
            body = body.substring(end.end()).strip();
        }
        Map<?, ?> meta = Map.of();
        if (entries.containsKey("_meta.json")) {
            try { meta = jsonMapper.readValue(entries.get("_meta.json"), Map.class); }
            catch (RuntimeException e) { throw new ServiceException("_meta.json 元数据无效", e); }
            if (meta == null) { throw new ServiceException("_meta.json 元数据无效"); }
        }
        String key = firstText(front.get("name"), meta.get("slug"), fallback).toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (key.isEmpty()) { key = "skill"; }
        if (key.length() > 64) { key = key.substring(0, 64).replaceAll("-$", ""); }
        var heading = HEADING.matcher(body);
        StringBuilder paragraph = new StringBuilder();
        boolean inCode = false;
        for (String line : body.lines().toList()) {
            String candidate = line.strip();
            if (candidate.startsWith("```") || candidate.startsWith("~~~")) { inCode = !inCode; continue; }
            if (inCode || candidate.matches("#{1,6}\\s+.*")) { continue; }
            if (candidate.isEmpty()) {
                if (!paragraph.isEmpty()) { break; }
                continue;
            }
            if (!paragraph.isEmpty()) { paragraph.append('\n'); }
            paragraph.append(candidate, 0, Math.min(candidate.length(), 1000 - paragraph.length()));
            if (paragraph.length() >= 1000) { break; }
        }
        SkillPackageInspectVo info = new SkillPackageInspectVo();
        info.setSkillKey(key);
        info.setSkillName(firstText(heading.find() ? heading.group(1) : null, front.get("title"), front.get("name"), key));
        info.setVersion(firstText(front.get("version"), meta.get("version"), "1.0.0"));
        String description = firstText(front.get("description"), paragraph.toString(), "");
        info.setDescription(description.substring(0, Math.min(description.length(), 1000)));
        info.setWhenToUse(firstText(front.get("when_to_use"), front.get("whenToUse"), ""));
        info.setSkillMdContent(markdown);
        info.setHasScripts(scripts);
        info.setSuggestedRiskLevel(scripts ? "MEDIUM" : "LOW");
        info.setFiles(files);
        List<String> requirements = new ArrayList<>();
        for (String path : List.of("requirements.txt", "scripts/requirements.txt")) {
            if (entries.containsKey(path)) {
                if (!isText(path, entries.get(path))) { throw new ServiceException("requirements.txt 必须是 UTF-8 文本"); }
                new String(entries.get(path), StandardCharsets.UTF_8).lines().map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#")).forEach(requirements::add);
            }
        }
        info.setRequirements(requirements);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
                // 高压缩比内容使用 STORED，其余正常压缩，保证生成的包能通过相同读取校验。
                for (var entry : entries.entrySet()) {
                    ZipEntry item = new ZipEntry(entry.getKey());
                    item.setTime(0);
                    java.util.zip.Deflater deflater = new java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true);
                    int compressed = 0;
                    try {
                        deflater.setInput(entry.getValue());
                        deflater.finish();
                        byte[] buffer = new byte[8192];
                        while (!deflater.finished()) { compressed += deflater.deflate(buffer); }
                    } finally { deflater.end(); }
                    if (entry.getValue().length > Math.max(1, compressed) * 100L) {
                        item.setMethod(ZipEntry.STORED);
                        item.setSize(entry.getValue().length);
                        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                        crc.update(entry.getValue());
                        item.setCrc(crc.getValue());
                    }
                    zip.putNextEntry(item);
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            byte[] zip = output.toByteArray();
            if (zip.length > 20 * MB) { throw new ServiceException("规范化技能包不得超过 20MB"); }
            info.setPackageSize(zip.length);
            info.setPackageSha256(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(zip)));
            return new SkillPackageData(zip, entries, info);
        } catch (IOException | java.security.NoSuchAlgorithmException e) { throw new ServiceException("技能包生成失败", e); }
    }

    /** 新建或覆盖技能；分支内再次检查精确权限，覆盖时保留主键、绑定及授权记录。 */
    @Transactional(rollbackFor = Exception.class)
    public MaSkillVo importPackage(MultipartFile file, SkillPackageImportBo bo) {
        SkillPackageData data = parse(readUpload(file, 20 * MB), file.getOriginalFilename());
        String key = bo.getSkillKey() == null ? data.inspect().getSkillKey() : bo.getSkillKey();
        if (key.length() > 64 || !key.matches("^[a-z0-9]+(?:-[a-z0-9]+)*$")) { throw new ServiceException("技能标识必须为 kebab-case"); }
        MaSkill skill = skillMapper.selectOne(QueryBuilder.lambda(MaSkill.class).eq(MaSkill::getSkillKey, key).build());
        boolean create = skill == null;
        if (!create && !bo.isOverwrite()) { throw new ServiceException("技能标识已存在，请勾选覆盖升级或修改技能标识"); }
        StpUtil.checkPermission(create ? "multiAgent:skill:add" : "multiAgent:skill:edit");
        if (create) { skill = new MaSkill(); }
        else { skill = requireSkill(skill.getId(), true); }
        SkillPackageInspectVo info = data.inspect();
        skill.setSkillKey(key);
        skill.setSkillName(bo.getSkillName() == null ? info.getSkillName() : bo.getSkillName());
        skill.setVersion(bo.getVersion() == null ? info.getVersion() : bo.getVersion());
        skill.setDescription(bo.getDescription() == null ? info.getDescription() : bo.getDescription());
        skill.setWhenToUse(bo.getWhenToUse() == null ? info.getWhenToUse() : bo.getWhenToUse());
        skill.setRiskLevel(bo.getRiskLevel() == null ? info.getSuggestedRiskLevel() : bo.getRiskLevel());
        skill.setScopeType(bo.getScopeType() == null ? create ? "ALL" : skill.getScopeType() : bo.getScopeType());
        skill.setStatus(bo.getStatus() == null ? create ? "0" : skill.getStatus() : bo.getStatus());
        if (bo.getRemark() != null) { skill.setRemark(bo.getRemark()); }
        if (skill.getSkillName().isBlank() || skill.getSkillName().length() > 100 || skill.getVersion().length() > 32
            || skill.getWhenToUse().length() > 1000) { throw new ServiceException("技能元数据长度无效，请填写覆盖值"); }
        if (create) {
            skill.setSkillMdContent(info.getSkillMdContent());
            if (skillMapper.insert(skill) != 1) { throw new ServiceException("技能创建失败"); }
        }
        persistPackage(skill, data);
        IMaResourceVersionService versionService = resourceVersionServiceProvider == null
            ? null : resourceVersionServiceProvider.getIfAvailable();
        if (versionService != null) {
            versionService.recordSkillSnapshot(skill, create ? "ZIP 包导入创建" : "ZIP 包覆盖升级");
        }
        return MapstructUtils.convert(skill, MaSkillVo.class);
    }

    /** 替换文件内容及包摘要，保持技能基本信息和授权不变。 */
    @Transactional(rollbackFor = Exception.class)
    public MaSkillVo replacePackage(Long id, MultipartFile file) {
        MaSkill skill = requireSkill(id, true);
        persistPackage(skill, parse(readUpload(file, 20 * MB), file.getOriginalFilename()));
        return MapstructUtils.convert(skill, MaSkillVo.class);
    }

    /** 读取技能，写操作使用行锁与其他编辑、替换操作串行化。 */
    public MaSkill requireSkill(Long id, boolean lock) {
        MaSkill skill = lock ? skillMapper.selectOne(QueryBuilder.lambda(MaSkill.class).eq(MaSkill::getId, id)
            .build().last("FOR UPDATE")) : skillMapper.selectById(id);
        if (skill == null) { throw new ServiceException("技能不存在"); }
        return skill;
    }

    /** 导出旧版技能时临时生成仅含 SKILL.md 的包，不写入存储。 */
    public byte[] exportPackage(MaSkill skill) {
        if (skill.getPackageStoragePath() != null) { return readStored(skill); }
        return loadPackage(skill).zip();
    }

    /** 返回包文件树，旧版技能使用虚拟 SKILL.md。 */
    public SkillFileTreeVo files(Long id) { return tree(requireSkill(id, false)); }

    private SkillFileTreeVo tree(MaSkill skill) {
        SkillPackageInspectVo info = loadPackage(skill).inspect();
        return new SkillFileTreeVo(skill.getId(), skill.getSkillKey(), skill.getPackageSha256(), info.getPackageSize(),
            info.isHasScripts(), info.getRequirements(), info.getFiles());
    }

    /** 读取文本与不超过 2MB 的图片预览，禁止任意二进制正文。 */
    public SkillFileContentVo readFile(Long id, String requestedPath) {
        String path = safePath(requestedPath, false);
        if (path.equalsIgnoreCase("SKILL.md")) { path = "SKILL.md"; }
        MaSkill skill = requireSkill(id, false);
        SkillPackageData data = loadPackage(skill);
        byte[] bytes = data.entries().get(path);
        if (bytes == null) { throw new ServiceException("文件不存在"); }
        boolean text = isText(path, bytes);
        String mime = mimeType(path, text);
        String preview = mime.startsWith("image/") && bytes.length <= 2 * MB
            ? "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes) : null;
        return new SkillFileContentVo(path, bytes.length, text, !text, mime,
            text ? new String(bytes, StandardCharsets.UTF_8) : null, preview, skill.getPackageSha256());
    }

    /** IDE 写入、建目录、重命名、删除与上传统一持锁、校验、重打包并提交。 */
    @Transactional(rollbackFor = Exception.class)
    public SkillFileTreeVo editFiles(Long id, SkillFileEditBo bo, String operation, MultipartFile upload) {
        MaSkill skill = requireSkill(id, true);
        if (bo.getExpectedSha256() != null && skill.getPackageSha256() != null
            && !bo.getExpectedSha256().equals(skill.getPackageSha256())) {
            throw new ServiceException("技能包已被其他人修改，请刷新后重试", 409);
        }
        LinkedHashMap<String, byte[]> entries = loadPackage(skill).entries();
        String requested = "rename".equals(operation) ? bo.getFromPath() : bo.getPath();
        String path = safePath(requested, "mkdir".equals(operation)
            || Set.of("rename", "delete").contains(operation) && requested != null && requested.endsWith("/"));
        if (path.equalsIgnoreCase("SKILL.md")) { path = "SKILL.md"; }
        switch (operation) {
            case "write" -> {
                if (bo.getContent() == null) { throw new ServiceException("文件内容不能为空"); }
                if (bo.getContent().length() > 5 * MB) { throw new ServiceException("单个文件不得超过 5MB"); }
                if (entries.containsKey(path) && !isText(path, entries.get(path))) { throw new ServiceException("二进制文件请使用上传接口替换"); }
                byte[] bytes = bo.getContent().getBytes(StandardCharsets.UTF_8);
                if (!isText(path, bytes)) { throw new ServiceException("文件必须是支持的 UTF-8 文本格式"); }
                entries.put(path, bytes);
            }
            case "mkdir" -> {
                if (entries.containsKey(path) || entries.containsKey(path.substring(0, path.length() - 1))) {
                    throw new ServiceException("目标路径已存在");
                }
                entries.put(path, new byte[0]);
            }
            case "rename", "delete" -> {
                if (path.equals("SKILL.md")) { throw new ServiceException("不允许删除或重命名 SKILL.md"); }
                String prefix = path.endsWith("/") ? path : path + "/";
                List<String> matched = new ArrayList<>();
                for (String item : entries.keySet()) {
                    if (item.equals(path) || item.startsWith(prefix)) { matched.add(item); }
                }
                if (matched.isEmpty()) { throw new ServiceException("文件或目录不存在"); }
                if ("delete".equals(operation)) { matched.forEach(entries::remove); }
                else {
                    boolean folder = !entries.containsKey(path) || path.endsWith("/");
                    String target = safePath(bo.getToPath(), folder);
                    if (target.equalsIgnoreCase("SKILL.md")) { throw new ServiceException("目标路径已存在"); }
                    String targetStem = target.endsWith("/") ? target.substring(0, target.length() - 1) : target;
                    String sourceStem = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
                    if (targetStem.equals(sourceStem) || target.startsWith(prefix)
                        || entries.keySet().stream().anyMatch(p -> p.equals(targetStem) || p.startsWith(targetStem + "/"))) {
                        throw new ServiceException("目标路径已存在或位于原目录内");
                    }
                    Map<String, byte[]> renamed = new LinkedHashMap<>();
                    for (String item : matched) {
                        String destination = folder ? target + item.substring(prefix.length()) : target;
                        renamed.put(destination, entries.get(item));
                    }
                    matched.forEach(entries::remove);
                    entries.putAll(renamed);
                }
            }
            case "upload" -> entries.put(path, readUpload(upload, 5 * MB));
            default -> throw new ServiceException("不支持的文件操作");
        }
        persistPackage(skill, normalize(entries, skill.getSkillKey()));
        IMaResourceVersionService versionService = resourceVersionServiceProvider == null
            ? null : resourceVersionServiceProvider.getIfAvailable();
        if (versionService != null && "SKILL.md".equals(path)) {
            versionService.recordSkillSnapshot(skill, "在线 IDE 编辑 SKILL.md");
        }
        return tree(skill);
    }

    /** JSON 管理接口更新正文时，在同一事务中同步已存储包。调用方已持有技能行锁。 */
    public void synchronizeMarkdown(MaSkill existing, MaSkill update) {
        if (existing.getPackageStoragePath() == null || update.getSkillMdContent() == null
            || Objects.equals(existing.getSkillMdContent(), update.getSkillMdContent())) { return; }
        LinkedHashMap<String, byte[]> entries = loadPackage(existing).entries();
        entries.put("SKILL.md", update.getSkillMdContent().getBytes(StandardCharsets.UTF_8));
        SkillPackageData data = normalize(entries, existing.getSkillKey());
        persistPackage(existing, data);
        update.setPackageStoragePath(existing.getPackageStoragePath());
        update.setPackageSha256(existing.getPackageSha256());
        update.setPackageSize(existing.getPackageSize());
        update.setHasScripts(existing.getHasScripts());
        update.setFileManifestJson(existing.getFileManifestJson());
    }

    private SkillPackageData loadPackage(MaSkill skill) {
        if (skill.getPackageStoragePath() != null) { return parse(readStored(skill), skill.getSkillKey() + ".zip"); }
        return normalize(Map.of("SKILL.md", Objects.toString(skill.getSkillMdContent(), "").getBytes(StandardCharsets.UTF_8)), skill.getSkillKey());
    }

    private byte[] readStored(MaSkill skill) {
        try {
            String location = skill.getPackageStoragePath();
            byte[] bytes;
            if (location.startsWith("oss://")) {
                String[] parts = ossLocation(skill.getId(), location);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                OssFactory.instance(parts[0]).download(parts[1], new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        if (buffer.size() >= 20 * MB) { throw new IOException("技能包过大"); }
                        buffer.write(value);
                    }
                    @Override
                    public void write(byte[] data, int offset, int length) throws IOException {
                        if (buffer.size() + (long) length > 20 * MB) { throw new IOException("技能包过大"); }
                        buffer.write(data, offset, length);
                    }
                });
                bytes = buffer.toByteArray();
            } else {
                try (InputStream input = Files.newInputStream(localPath(skill.getId(), location), LinkOption.NOFOLLOW_LINKS)) {
                    bytes = input.readNBytes(20 * MB + 1);
                }
            }
            if (bytes.length > 20 * MB) { throw new ServiceException("技能包过大"); }
            if (skill.getPackageSha256() != null && !skill.getPackageSha256().equals(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))) {
                throw new ServiceException("技能包摘要校验失败");
            }
            return bytes;
        } catch (IOException | java.security.NoSuchAlgorithmException e) { throw new ServiceException("技能包读取失败", e); }
    }

    /** 新包唯一落盘，更新数据库成功后才安排旧包清理，回滚只清理新包。 */
    private void persistPackage(MaSkill skill, SkillPackageData data) {
        String old = skill.getPackageStoragePath();
        String location = null;
        try {
            String name = UUID.randomUUID() + ".zip";
            if ("oss".equals(storageMode)) {
                OssClient client = ossConfigKey == null || ossConfigKey.isBlank() ? OssFactory.instance() : OssFactory.instance(ossConfigKey);
                String config = ossConfigKey == null || ossConfigKey.isBlank() ? client.clientId() : ossConfigKey;
                if (config == null || !config.matches("[A-Za-z0-9_-]+")) { throw new ServiceException("OSS 配置标识非法"); }
                String key = "multi-agent/skills/s" + skill.getId() + "/" + name;
                location = "oss://" + config + "/" + key;
                client.upload(key, data.zip());
            } else if ("local".equals(storageMode)) {
                Path root = Path.of(localStorageDir).toAbsolutePath().normalize();
                Files.createDirectories(root);
                root = root.toRealPath();
                Path directory = root.resolve("skills/s" + skill.getId());
                Files.createDirectories(directory);
                if (!directory.toRealPath().equals(directory)) { throw new ServiceException("技能包目录不能包含符号链接"); }
                Path destination = directory.resolve(name);
                location = destination.toString();
                Files.write(destination, data.zip(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            } else { throw new ServiceException("不支持的文件存储模式"); }
            SkillPackageInspectVo info = data.inspect();
            skill.setPackageStoragePath(location);
            skill.setPackageSha256(info.getPackageSha256());
            skill.setPackageSize(info.getPackageSize());
            skill.setHasScripts(info.isHasScripts() ? "1" : "0");
            skill.setFileManifestJson(jsonMapper.writeValueAsString(info.getFiles()));
            skill.setSkillMdContent(info.getSkillMdContent());
            if (skillMapper.updateById(skill) != 1) { throw new ServiceException("技能包保存失败"); }
            String saved = location;
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_COMMITTED) { cleanup(skill.getId(), old); }
                        else if (status == STATUS_ROLLED_BACK) { cleanup(skill.getId(), saved); }
                    }
                });
            } else { cleanup(skill.getId(), old); }
        } catch (IOException | RuntimeException e) {
            cleanup(skill.getId(), location);
            if (e instanceof ServiceException service) { throw service; }
            throw new ServiceException("技能包保存失败", e);
        }
    }

    private void cleanup(Long id, String location) {
        if (location == null) { return; }
        try {
            if (location.startsWith("oss://")) {
                String[] parts = ossLocation(id, location);
                OssFactory.instance(parts[0]).delete(parts[1]);
            } else { Files.deleteIfExists(localPath(id, location)); }
        } catch (IOException | RuntimeException e) { log.warn("技能包清理失败 skillId={}", id); }
    }

    private String[] ossLocation(Long id, String location) {
        String[] parts = location.substring(6).split("/", 2);
        if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_-]+")
            || !parts[1].matches("multi-agent/skills/s" + id + "/[a-f0-9-]{36}\\.zip")) {
            throw new ServiceException("技能包存储路径非法");
        }
        return parts;
    }

    private Path localPath(Long id, String location) throws IOException {
        Path root = Path.of(localStorageDir).toAbsolutePath().normalize().toRealPath();
        Path directory = root.resolve("skills/s" + id);
        Path path = Path.of(location).toAbsolutePath().normalize();
        if (!directory.equals(path.getParent()) || !path.getFileName().toString().matches("[a-f0-9-]{36}\\.zip")
            || Files.isSymbolicLink(path) || !path.toRealPath().equals(path) || !path.startsWith(root)) {
            throw new ServiceException("技能包存储路径非法");
        }
        return path;
    }

    private byte[] readUpload(MultipartFile file, int maximum) {
        if (file == null) { throw new ServiceException("上传文件不能为空"); }
        if (file.getSize() > maximum) { throw new ServiceException("上传文件大小超过限制"); }
        try (InputStream input = file.getInputStream()) {
            byte[] bytes = input.readNBytes(maximum + 1);
            if (bytes.length > maximum) { throw new ServiceException("上传文件大小超过限制"); }
            return bytes;
        } catch (IOException e) { throw new ServiceException("上传文件读取失败", e); }
    }

    /** 拒绝任何歧义路径，包括 Windows 路径和空路径分量；目录统一保留尾部斜杠。 */
    private String safePath(String path, boolean directory) {
        if (path == null || path.isBlank() || path.length() > 240 || path.startsWith("/") || path.contains("\\")
            || path.contains(":") || path.chars().anyMatch(c -> c < 32 || c == 127)) { throw new ServiceException("文件路径非法"); }
        String stem = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        for (String part : stem.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) { throw new ServiceException("文件路径非法"); }
        }
        if (!directory && path.endsWith("/")) { throw new ServiceException("文件路径非法"); }
        return directory ? stem + "/" : path;
    }

    private boolean noise(String path) {
        for (String part : path.split("/")) {
            if (Set.of("__MACOSX", ".DS_Store", "__pycache__", ".git", "Thumbs.db").contains(part)) { return true; }
        }
        return false;
    }

    private void checkBinary(String path, byte[] bytes) {
        if (Set.of("exe", "dll", "so", "dylib", "bin", "msi", "com").contains(extension(path))) {
            throw new ServiceException("技能包不允许包含本机可执行二进制文件");
        }
        if (bytes.length >= 2 && bytes[0] == 'M' && bytes[1] == 'Z') { throw new ServiceException("技能包包含 PE 二进制文件"); }
        if (bytes.length >= 4) {
            int magic = ByteBuffer.wrap(bytes).getInt();
            if (Set.of(0x7f454c46, 0xfeedface, 0xfeedfacf, 0xcefaedfe, 0xcffaedfe, 0xcafebabe, 0xbebafeca,
                0xcafebabf, 0xbfbafeca).contains(magic)) { throw new ServiceException("技能包包含本机二进制文件"); }
        }
    }

    private String extension(String path) {
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private boolean isText(String path, byte[] bytes) {
        String basename = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (!TEXT.contains(extension(path)) && !Set.of("license", "dockerfile", "makefile", "readme", "notice", "gemfile", "procfile").contains(basename)) { return false; }
        for (byte value : bytes) { if (value == 0) { return false; } }
        try { StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)); return true; }
        catch (CharacterCodingException e) { return false; }
    }

    private String mimeType(String path, boolean text) {
        return switch (extension(path)) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "svg" -> "image/svg+xml";
            case "json" -> "application/json";
            case "html" -> "text/html";
            case "css" -> "text/css";
            case "md" -> "text/markdown";
            default -> text ? "text/plain" : "application/octet-stream";
        };
    }

    private String firstText(Object... candidates) {
        for (Object value : candidates) {
            if (value != null && !(value instanceof Collection<?>) && !(value instanceof Map<?, ?>)
                && !value.toString().isBlank()) { return value.toString().strip(); }
        }
        return "";
    }
}
