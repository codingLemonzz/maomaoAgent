package org.dromara.multiagent.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.file.FileUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.oss.client.OssClient;
import org.dromara.common.oss.factory.OssFactory;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.dromara.multiagent.domain.MaSessionFile;
import org.dromara.multiagent.domain.MaSession;
import org.dromara.multiagent.domain.MaAgent;
import org.dromara.multiagent.domain.vo.MaSessionFileVo;
import org.dromara.multiagent.domain.vo.InternalUserClaims;
import org.dromara.multiagent.domain.bo.MaFileOutputBo;
import org.dromara.multiagent.domain.MaMessage;
import org.dromara.multiagent.mapper.MaSessionFileMapper;
import org.dromara.multiagent.mapper.MaSessionMapper;
import org.dromara.multiagent.mapper.MaMessageMapper;
import org.dromara.multiagent.service.IMaSessionFileService;
import org.dromara.multiagent.service.IMaSessionService;
import org.dromara.multiagent.service.MaOfficePreviewService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/** 本人会话与子表归属双重过滤。 */
@RequiredArgsConstructor
@Slf4j
@Service
public class MaSessionFileServiceImpl implements IMaSessionFileService {
    public static final long MAX_FILE_SIZE = 100L * 1024 * 1024;
    private final MaSessionFileMapper fileMapper;
    private final IMaSessionService sessionService;
    private final MaSessionMapper sessionMapper;
    private final MaMessageMapper messageMapper;
    @Autowired(required = false)
    private MaOfficePreviewService officePreviewService;
    @Value("${multi-agent.file.storage-mode:oss}")
    private String storageMode = "oss";
    @Value("${multi-agent.file.oss-config-key:minio}")
    private String ossConfigKey = "minio";
    @Value("${multi-agent.file.local-storage-dir:${java.io.tmpdir}/multi-agent-files}")
    private String localStorageDir = System.getProperty("java.io.tmpdir") + "/multi-agent-files";

    @Override
    public List<MaSessionFileVo> queryBySession(Long sessionId) {
        MaSession session = sessionService.requireOwned(sessionId);
        return fileMapper.selectVoList(QueryBuilder.lambda(MaSessionFile.class)
            .eq(MaSessionFile::getSessionId, sessionId).eq(MaSessionFile::getUserId, session.getUserId())
            .orderByAsc(MaSessionFile::getCreateTime).orderByAsc(MaSessionFile::getId).build());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionFileVo upload(Long sessionId, MultipartFile file) {
        return uploadForExternal(sessionService.requireOwned(sessionId), file);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionFileVo uploadBytesForExternal(MaSession session, String fileName, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_FILE_SIZE) {
            throw new ServiceException("请选择非空文件，单个文件不得超过 100MB");
        }
        String name = safeFileName(fileName);
        return store(session, name, contentType, "/workspace/uploads/" + name, "INPUT",
            new java.io.ByteArrayInputStream(bytes), bytes.length, null);
    }

    @Override
    public void downloadForExternal(Long fileId, MaAgent agent, HttpServletResponse response) {
        var file = fileMapper.selectById(fileId);
        var session = file == null ? null : sessionMapper.selectById(file.getSessionId());
        if (session == null || !MaSession.OPEN_GROUP.equals(session.getGroupName())
            || !agent.getId().equals(session.getMainAgentId()) || !session.getUserId().equals(file.getUserId())) {
            throw new ServiceException("文件不存在或无权访问");
        }
        writeDownload(file, response);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionFileVo uploadForExternal(MaSession session, MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_SIZE) {
            throw new ServiceException("请选择非空文件，单个文件不得超过 100MB");
        }
        String name = safeFileName(file.getOriginalFilename());
        try (InputStream input = file.getInputStream()) {
            return store(session, name, file.getContentType(), "/workspace/uploads/" + name, "INPUT", input, file.getSize(), null);
        } catch (IOException e) { throw new ServiceException("附件存储失败"); }
    }

    @Override
    public void download(Long fileId, HttpServletResponse response) {
        MaSessionFile file = fileMapper.selectById(fileId);
        Long userId = LoginHelper.getUserId();
        if (file == null || userId == null || !userId.equals(file.getUserId())) {
            throw new ServiceException("文件不存在或无权访问");
        }
        sessionService.requireOwned(file.getSessionId());
        writeDownload(file, response);
    }

    @Override
    public void previewPdf(Long fileId, HttpServletResponse response) {
        MaSessionFile file = fileMapper.selectById(fileId);
        Long userId = LoginHelper.getUserId();
        if (file == null || userId == null || !userId.equals(file.getUserId())) {
            throw new ServiceException("文件不存在或无权访问");
        }
        sessionService.requireOwned(file.getSessionId());
        writePreviewPdf(file, response);
    }

    @Override
    public void downloadForAdmin(Long fileId, HttpServletResponse response) {
        if (fileId == null) {
            throw new ServiceException("文件不存在", 404);
        }
        MaSessionFile file = fileMapper.selectById(fileId);
        if (file == null || file.getSessionId() == null) {
            throw new ServiceException("文件不存在或已删除", 404);
        }
        MaSession session = sessionMapper.selectById(file.getSessionId());
        if (session == null) {
            throw new ServiceException("所属会话不存在或已删除", 404);
        }
        writeDownload(file, response);
    }

    @Override
    public void previewPdfForAdmin(Long fileId, HttpServletResponse response) {
        if (fileId == null) {
            throw new ServiceException("文件不存在", 404);
        }
        MaSessionFile file = fileMapper.selectById(fileId);
        if (file == null || file.getSessionId() == null) {
            throw new ServiceException("文件不存在或已删除", 404);
        }
        MaSession session = sessionMapper.selectById(file.getSessionId());
        if (session == null) {
            throw new ServiceException("所属会话不存在或已删除", 404);
        }
        writePreviewPdf(file, response);
    }

    @Override
    public void downloadForShare(Long fileId, Long expectedSessionId, HttpServletResponse response) {
        if (fileId == null || expectedSessionId == null) {
            throw new ServiceException("文件不存在", 404);
        }
        MaSessionFile file = fileMapper.selectById(fileId);
        if (file == null || !expectedSessionId.equals(file.getSessionId())) {
            throw new ServiceException("文件不存在或不属于当前分享会话", 404);
        }
        writeDownload(file, response);
    }

    @Override
    public void previewPdfForShare(Long fileId, Long expectedSessionId, HttpServletResponse response) {
        if (fileId == null || expectedSessionId == null) {
            throw new ServiceException("文件不存在", 404);
        }
        MaSessionFile file = fileMapper.selectById(fileId);
        if (file == null || !expectedSessionId.equals(file.getSessionId())) {
            throw new ServiceException("文件不存在或不属于当前分享会话", 404);
        }
        writePreviewPdf(file, response);
    }

    @Override
    public void downloadInternal(Long fileId, InternalUserClaims claims, HttpServletResponse response) {
        writeDownload(requireInternalFile(fileId, claims), response);
    }

    @Override
    public Map<String, Object> presignInternal(Long fileId, InternalUserClaims claims, Integer ttlSeconds) {
        MaSessionFile file = requireInternalFile(fileId, claims);
        if (file.getStoragePath() == null || !file.getStoragePath().startsWith("oss://")) {
            throw new ServiceException("当前文件未存储在对象存储，不支持生成临时下载链接");
        }
        String[] location = ossLocation(file);
        int ttl = ttlSeconds == null ? 300 : Math.clamp(ttlSeconds, 60, 300);
        String url;
        try {
            url = OssFactory.instance(location[0]).presignGetUrl(location[1], Duration.ofSeconds(ttl));
        } catch (RuntimeException e) {
            // 存储客户端的异常可能包含签名参数，不记录或转发原始异常。
            throw new ServiceException("生成临时下载链接失败");
        }
        if (url == null || url.isBlank()) {
            throw new ServiceException("生成临时下载链接失败");
        }
        log.info("按需签发短期文件下载链接 userId={}, sessionId={}, fileId={}, ttlSeconds={}",
            claims.userId(), file.getSessionId(), fileId, ttl);
        return Map.of("url", url, "fileName", file.getFileName(), "expiresInSeconds", ttl);
    }

    /** 内部文件通道同时校验子表归属、父会话主键及令牌中的会话标识。 */
    private MaSessionFile requireInternalFile(Long fileId, InternalUserClaims claims) {
        if (fileId == null || claims == null || claims.userId() == null || claims.sessionId() == null) {
            throw new ServiceException("文件不存在或无权访问");
        }
        MaSessionFile file = fileMapper.selectById(fileId);
        if (file == null || file.getSessionId() == null || !claims.userId().equals(file.getUserId())) {
            throw new ServiceException("文件不存在或无权访问");
        }
        MaSession session = sessionMapper.selectById(file.getSessionId());
        if (session == null || !file.getSessionId().equals(session.getId()) || !claims.userId().equals(session.getUserId())
            || !claims.sessionId().equals(session.getSessionKey())) {
            throw new ServiceException("文件不存在或无权访问");
        }
        return file;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionFileVo saveOutput(MaFileOutputBo bo, InternalUserClaims claims) {
        if (!claims.userId().equals(bo.getUserId()) || !claims.sessionId().equals(bo.getSessionId())
            || !claims.traceId().equals(bo.getTraceId())) {
            throw new ServiceException("产物回调身份、会话或链路不匹配");
        }
        MaSession session = sessionMapper.selectOne(QueryBuilder.lambda(MaSession.class)
            .eq(MaSession::getSessionKey, claims.sessionId()).eq(MaSession::getUserId, claims.userId()).build());
        if (session == null) { throw new ServiceException("会话不存在或无权访问"); }
        String name = safeFileName(bo.getFileName());
        String sandboxPath = bo.getSandboxPath();
        if (sandboxPath == null || !sandboxPath.startsWith("/workspace/outputs/") || sandboxPath.contains("\\")
            || sandboxPath.indexOf('\0') >= 0 || Arrays.asList(sandboxPath.split("/", -1)).contains("..")
            || !Path.of(sandboxPath).getFileName().toString().equals(name)) {
            throw new ServiceException("产物路径必须位于 /workspace/outputs/ 且文件名一致");
        }
        if (bo.getSize() == null || bo.getSize() < 0 || bo.getSize() > MAX_FILE_SIZE || bo.getContentBase64() == null
            || bo.getContentBase64().length() > ((MAX_FILE_SIZE + 2) / 3) * 4) {
            throw new ServiceException("产物不得超过 100MB");
        }
        byte[] bytes;
        try { bytes = Base64.getDecoder().decode(bo.getContentBase64()); }
        catch (IllegalArgumentException e) { throw new ServiceException("产物 Base64 编码无效"); }
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (bytes.length != bo.getSize() || bo.getSha256() == null || !hash.equalsIgnoreCase(bo.getSha256())) {
                throw new ServiceException("产物长度或 SHA-256 校验失败");
            }
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        MaMessage message = messageMapper.selectOne(QueryBuilder.lambda(MaMessage.class)
            .eq(MaMessage::getSessionId, session.getId()).eq(MaMessage::getUserId, claims.userId())
            .eq(MaMessage::getTraceId, claims.traceId()).eq(MaMessage::getRole, "ASSISTANT").build());
        return store(session, name, bo.getContentType(), sandboxPath, "OUTPUT", new ByteArrayInputStream(bytes),
            bytes.length, message == null ? null : message.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MaSessionFileVo saveOutputStream(String sessionId, Long userId, String traceId, String fileName,
        String sandboxPath, String contentType, Long expectedSize, String expectedSha256, MultipartFile file,
        InternalUserClaims claims) {
        if (!claims.userId().equals(userId) || !claims.sessionId().equals(sessionId)
            || !claims.traceId().equals(traceId)) {
            throw new ServiceException("产物回调身份、会话或链路不匹配");
        }
        MaSession session = sessionMapper.selectOne(QueryBuilder.lambda(MaSession.class)
            .eq(MaSession::getSessionKey, claims.sessionId()).eq(MaSession::getUserId, claims.userId()).build());
        if (session == null) { throw new ServiceException("会话不存在或无权访问"); }
        String name = safeFileName(fileName);
        if (sandboxPath == null || !sandboxPath.startsWith("/workspace/outputs/") || sandboxPath.contains("\\")
            || sandboxPath.indexOf('\0') >= 0 || Arrays.asList(sandboxPath.split("/", -1)).contains("..")
            || !Path.of(sandboxPath).getFileName().toString().equals(name)) {
            throw new ServiceException("产物路径必须位于 /workspace/outputs/ 且文件名一致");
        }
        if (file == null || expectedSize == null || expectedSize < 0 || expectedSize > MAX_FILE_SIZE || expectedSha256 == null) {
            throw new ServiceException("产物不得超过 100MB");
        }
        Path staging = null;
        try {
            staging = Files.createTempFile("ma-output-", ".tmp");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long actualSize = 0L;
            try (InputStream in = file.getInputStream(); OutputStream out = Files.newOutputStream(staging)) {
                byte[] buf = new byte[16384];
                int read;
                while ((read = in.read(buf)) != -1) {
                    actualSize += read;
                    if (actualSize > MAX_FILE_SIZE) { throw new ServiceException("产物不得超过 100MB"); }
                    digest.update(buf, 0, read);
                    out.write(buf, 0, read);
                }
            }
            String actualHash = HexFormat.of().formatHex(digest.digest());
            if (actualSize != expectedSize || !actualHash.equalsIgnoreCase(expectedSha256)) {
                throw new ServiceException("产物长度或 SHA-256 校验失败");
            }
            MaMessage message = messageMapper.selectOne(QueryBuilder.lambda(MaMessage.class)
                .eq(MaMessage::getSessionId, session.getId()).eq(MaMessage::getUserId, claims.userId())
                .eq(MaMessage::getTraceId, claims.traceId()).eq(MaMessage::getRole, "ASSISTANT").build());
            try (InputStream stagedIn = Files.newInputStream(staging)) {
                return store(session, name, contentType, sandboxPath, "OUTPUT", stagedIn,
                    actualSize, message == null ? null : message.getId());
            }
        } catch (ServiceException e) {
            throw e;
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new ServiceException("产物读取失败");
        } finally {
            if (staging != null) {
                try { Files.deleteIfExists(staging); } catch (IOException ignored) { }
            }
        }
    }

    @Override
    public List<Map<String, Object>> prepareInputFiles(MaSession session, List<Long> fileIds, String internalBaseUrl) {
        if (!MaSession.OPEN_GROUP.equals(session.getGroupName()) && !session.getUserId().equals(LoginHelper.getUserId())) { throw new ServiceException("会话不存在或无权访问"); }
        if (fileIds == null || fileIds.isEmpty()) { return List.of(); }
        if (fileIds.size() > 100) { throw new ServiceException("单轮附件不得超过 100 个"); }
        Set<Long> uniqueIds = new HashSet<>();
        Set<String> names = new HashSet<>();
        List<Map<String, Object>> files = new ArrayList<>();
        for (Long fileId : fileIds) {
            MaSessionFile file = fileId == null ? null : fileMapper.selectById(fileId);
            if (file == null || !session.getId().equals(file.getSessionId()) || !session.getUserId().equals(file.getUserId())
                || !uniqueIds.add(fileId)) { throw new ServiceException("附件不存在、不属于本人会话或存在重复"); }
            String name = safeFileName(file.getFileName());
            if (!names.add(name)) { throw new ServiceException("本轮附件存在同名文件，请先重命名"); }
            if (file.getStoragePath() != null && file.getStoragePath().startsWith("oss://")) { ossLocation(file); }
            else { storedPath(file); }
            files.add(Map.of("fileId", fileId.toString(), "fileName", name,
                "downloadUrl", internalBaseUrl + "/multiAgent/internal/file/download/" + fileId,
                "targetPath", "/workspace/uploads/" + name));
        }
        return files;
    }

    @Override
    public List<Map<String, Object>> prepareWorkspaceRestoreFiles(MaSession session, Collection<Long> excludeFileIds, String internalBaseUrl) {
        if (session == null || session.getId() == null || session.getUserId() == null
            || internalBaseUrl == null || internalBaseUrl.isBlank()) {
            return List.of();
        }
        Set<Long> excluded = excludeFileIds == null ? Set.of() : new HashSet<>(excludeFileIds);
        List<MaSessionFile> historyFiles = fileMapper.selectList(QueryBuilder.lambda(MaSessionFile.class)
            .eq(MaSessionFile::getSessionId, session.getId())
            .eq(MaSessionFile::getUserId, session.getUserId())
            .orderByDesc(MaSessionFile::getCreateTime)
            .orderByDesc(MaSessionFile::getId).build());
        if (historyFiles.isEmpty()) {
            return List.of();
        }
        Set<String> seenPaths = new LinkedHashSet<>();
        List<Map<String, Object>> result = new ArrayList<>();
        long maxRestoreSize = 100L * 1024 * 1024;
        for (MaSessionFile file : historyFiles) {
            if (file.getId() == null || excluded.contains(file.getId())) { continue; }
            if (file.getFileSize() != null && file.getFileSize() > maxRestoreSize) { continue; }
            String sandboxPath = file.getSandboxPath();
            if (sandboxPath == null || (!sandboxPath.startsWith("/workspace/uploads/") && !sandboxPath.startsWith("/workspace/outputs/"))
                || sandboxPath.contains("\\") || sandboxPath.indexOf('\0') >= 0
                || Arrays.asList(sandboxPath.split("/", -1)).contains("..")) {
                continue;
            }
            if (!seenPaths.add(sandboxPath)) { continue; }
            try {
                String name = safeFileName(file.getFileName());
                if (file.getStoragePath() != null && file.getStoragePath().startsWith("oss://")) { ossLocation(file); }
                else { storedPath(file); }
                result.add(Map.of(
                    "fileId", file.getId().toString(),
                    "fileName", name,
                    "downloadUrl", internalBaseUrl + "/multiAgent/internal/file/download/" + file.getId(),
                    "targetPath", sandboxPath
                ));
                if (result.size() >= 50) { break; }
            } catch (ServiceException ignored) {
                // 历史存储异常文件跳过恢复，不阻塞当前对话执行。
            }
        }
        return result;
    }

    /** 文件名不接受任何目录表达式或控制字符，避免路径穿越与响应头注入。 */
    private String safeFileName(String name) {
        if (name == null || name.isBlank() || name.length() > 255 || name.contains("/") || name.contains("\\")
            || name.equals(".") || name.equals("..") || name.chars().anyMatch(Character::isISOControl)
            || name.indexOf(':') >= 0) { throw new ServiceException("文件名非法"); }
        return name;
    }

    /** 创建唯一物理文件并写入记录，数据库失败或事务回滚时清理对应文件。 */
    private MaSessionFileVo store(MaSession session, String name, String contentType, String sandboxPath, String direction,
        InputStream input, long expectedSize, Long messageId) {
        Path destination = null;
        OssClient uploadedClient = null;
        String uploadedKey = null;
        try {
            // 与会话删除竞争同一行锁，避免检查归属后会话被删除而产生孤立文件。
            if (sessionMapper.update(null, new LambdaUpdateWrapper<MaSession>()
                .eq(MaSession::getId, session.getId()).eq(MaSession::getUserId, session.getUserId())
                .ne(MaSession::getSandboxStatus, "DELETING").set(MaSession::getLastActiveTime, LocalDateTime.now())) != 1) {
                throw new ServiceException("会话已删除或正在删除");
            }
            String physicalName = name;
            while (physicalName.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 200) {
                physicalName = physicalName.substring(0, physicalName.offsetByCodePoints(physicalName.length(), -1));
            }
            String storagePath;
            long size;
            if ("oss".equals(storageMode)) {
                Path tempFile = Files.createTempFile("ma-oss-upload-", ".tmp");
                try {
                    size = 0;
                    try (OutputStream out = Files.newOutputStream(tempFile)) {
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            size += read;
                            if (size > MAX_FILE_SIZE) { throw new ServiceException("文件不得超过 100MB"); }
                            out.write(buffer, 0, read);
                        }
                    }
                    if (size != expectedSize) { throw new ServiceException("文件长度不一致"); }
                    boolean useDefault = ossConfigKey == null || ossConfigKey.isBlank();
                    uploadedClient = useDefault ? OssFactory.instance() : OssFactory.instance(ossConfigKey);
                    String configKey = useDefault ? uploadedClient.clientId() : ossConfigKey;
                    if (configKey == null || !configKey.matches("[A-Za-z0-9_-]+")) {
                        throw new ServiceException("OSS 配置标识非法");
                    }
                    uploadedKey = "multi-agent/u" + session.getUserId() + "/s" + session.getId()
                        + "/" + direction.toLowerCase(Locale.ROOT) + "/" + UUID.randomUUID() + "_" + physicalName;
                    uploadedClient.upload(uploadedKey, tempFile);
                    storagePath = "oss://" + configKey + "/" + uploadedKey;
                } finally {
                    try { Files.deleteIfExists(tempFile); } catch (IOException ignored) { }
                }
            } else if ("local".equals(storageMode)) {
                Path configured = Path.of(localStorageDir).toAbsolutePath().normalize();
                Files.createDirectories(configured);
                Path root = configured.toRealPath();
                Path directory = root.resolve(session.getUserId().toString()).resolve(session.getId().toString());
                Files.createDirectories(directory);
                if (!directory.toRealPath().equals(directory)) { throw new ServiceException("文件目录不能包含符号链接"); }
                destination = directory.resolve(UUID.randomUUID() + "_" + physicalName);
                size = 0;
                try (OutputStream output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        size += read;
                        if (size > MAX_FILE_SIZE) { throw new ServiceException("文件不得超过 100MB"); }
                        output.write(buffer, 0, read);
                    }
                }
                if (size != expectedSize) { throw new ServiceException("文件长度不一致"); }
                storagePath = destination.toString();
            } else { throw new ServiceException("不支持的文件存储模式"); }
            MaSessionFile file = new MaSessionFile();
            file.setSessionId(session.getId()); file.setUserId(session.getUserId()); file.setDeptId(session.getDeptId());
            file.setMessageId(messageId); file.setFileName(name); file.setFileSize(size); file.setStoragePath(storagePath);
            file.setContentType(contentType == null || !contentType.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")
                ? "application/octet-stream" : contentType);
            file.setSandboxPath(sandboxPath); file.setDirection(direction); file.setCreateBy(session.getUserId());
            file.setCreateDept(session.getDeptId()); file.setCreateTime(LocalDateTime.now());
            if (fileMapper.insert(file) != 1) { throw new ServiceException("文件记录保存失败"); }
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                Path savedPath = destination;
                OssClient savedClient = uploadedClient;
                String savedKey = uploadedKey;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) {
                            try {
                                if (savedClient != null) { savedClient.delete(savedKey); }
                                else { Files.deleteIfExists(savedPath); }
                            } catch (IOException | RuntimeException e) { log.warn("回滚文件清理失败 fileId={}", file.getId()); }
                        }
                    }
                });
            }
            return MapstructUtils.convert(file, MaSessionFileVo.class);
        } catch (IOException | RuntimeException e) {
            try {
                if (uploadedClient != null && uploadedKey != null) { uploadedClient.delete(uploadedKey); }
                if (destination != null) { Files.deleteIfExists(destination); }
            } catch (IOException | RuntimeException cleanupError) { log.warn("文件保存失败后的清理未完成"); }
            if (e instanceof ServiceException serviceException) { throw serviceException; }
            throw new ServiceException("文件存储失败");
        }
    }

    private Path storedPath(MaSessionFile file) {
        try {
            if (file.getStoragePath() == null) { throw new ServiceException("文件未存储于本地"); }
            Path root = Path.of(localStorageDir).toAbsolutePath().normalize().toRealPath();
            Path expectedDirectory = root.resolve(file.getUserId().toString()).resolve(file.getSessionId().toString());
            Path path = Path.of(file.getStoragePath()).toAbsolutePath().normalize();
            if (!path.startsWith(expectedDirectory) || Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !path.toRealPath().startsWith(expectedDirectory)) { throw new ServiceException("文件存储路径非法"); }
            return path;
        } catch (IOException e) { throw new ServiceException("文件不存在或不可读取"); }
    }

    /** 解析对象存储定位符，并再次固定对象键的员工、会话与文件方向边界。 */
    private String[] ossLocation(MaSessionFile file) {
        String location = file.getStoragePath().substring("oss://".length());
        int slash = location.indexOf('/');
        if (slash < 1) { throw new ServiceException("OSS 文件定位符非法"); }
        String configKey = location.substring(0, slash);
        String key = location.substring(slash + 1);
        String direction = file.getDirection() == null ? "" : file.getDirection().toLowerCase(Locale.ROOT);
        String prefix = "multi-agent/u" + file.getUserId() + "/s" + file.getSessionId() + "/" + direction + "/";
        if (!configKey.matches("[A-Za-z0-9_-]+") || !Set.of("input", "output").contains(direction) || !key.startsWith(prefix)) {
            throw new ServiceException("OSS 对象不属于本人会话");
        }
        safeFileName(key.substring(prefix.length()));
        return new String[]{configKey, key};
    }

    private void writeDownload(MaSessionFile file, HttpServletResponse response) {
        boolean oss = file.getStoragePath() != null && file.getStoragePath().startsWith("oss://");
        String[] location = oss ? ossLocation(file) : null;
        Path path = oss ? null : storedPath(file);
        String name = safeFileName(file.getFileName());
        try {
            OssClient client = oss ? OssFactory.instance(location[0]) : null;
            response.setContentType("application/octet-stream");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Cache-Control", "no-store");
            if (!oss) { response.setContentLengthLong(Files.size(path)); }
            else if (file.getFileSize() != null) { response.setContentLengthLong(file.getFileSize()); }
            FileUtils.setAttachmentResponseHeader(response, name);
            if (client != null) { client.download(location[1], response.getOutputStream()); }
            else {
                try (InputStream input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                    input.transferTo(response.getOutputStream());
                }
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ServiceException serviceException) { throw serviceException; }
            throw new ServiceException("文件下载失败");
        }
    }

    private void writePreviewPdf(MaSessionFile file, HttpServletResponse response) {
        if (officePreviewService == null) {
            throw new ServiceException("高保真文档预览服务未启用", 501);
        }
        String name = safeFileName(file.getFileName());
        if (!officePreviewService.isSupportedFileName(name)) {
            throw new ServiceException("当前文件格式不支持高保真 PDF 预览", 400);
        }
        if (file.getFileSize() != null && file.getFileSize() > MaOfficePreviewService.MAX_CONVERT_SIZE) {
            throw new ServiceException("文档超过 100MB，请直接下载原文件查看", 400);
        }
        boolean oss = file.getStoragePath() != null && file.getStoragePath().startsWith("oss://");
        String[] location = oss ? ossLocation(file) : null;
        Path localPath = oss ? null : storedPath(file);
        String cacheIdentity = file.getId() + "|" + file.getStoragePath() + "|" + file.getFileSize() + "|" + name;
        Path pdfPath = officePreviewService.getOrConvertPdf(cacheIdentity, name, out -> {
            if (oss) {
                OssFactory.instance(location[0]).download(location[1], out);
            } else {
                try (InputStream input = Files.newInputStream(localPath, LinkOption.NOFOLLOW_LINKS)) {
                    input.transferTo(out);
                }
            }
        });
        try {
            String baseName = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            String encodedPdfName = java.net.URLEncoder.encode(baseName + ".pdf", java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
            response.setContentType("application/pdf");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Cache-Control", "private, max-age=300");
            response.setHeader("Content-Disposition", "inline; filename*=utf-8''" + encodedPdfName);
            response.setContentLengthLong(Files.size(pdfPath));
            try (InputStream input = Files.newInputStream(pdfPath)) {
                input.transferTo(response.getOutputStream());
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ServiceException serviceException) { throw serviceException; }
            throw new ServiceException("读取高保真预览 PDF 失败");
        }
    }
}
