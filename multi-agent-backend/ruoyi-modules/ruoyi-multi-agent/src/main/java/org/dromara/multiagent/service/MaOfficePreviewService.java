package org.dromara.multiagent.service;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;

/**
 * Office 文档（PPT / Word / Excel）高保真转 PDF 预览服务。
 * 支持两种转换引擎：
 * 1) 当配置 multi-agent.preview.docker-image 时，通过 --network=none 的隔离容器调用 LibreOffice（零侵入宿主机且防恶意宏）；
 * 2) 否则自动检测本机 soffice / libreoffice 可执行文件。
 * 转换结果按文件指纹落盘缓存，并做并发去重与限流。
 */
@Slf4j
@Service
public class MaOfficePreviewService {

    public static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
        "pptx", "ppt", "docx", "doc", "xlsx", "xls", "odp", "odt", "ods"
    );
    public static final long MAX_CONVERT_SIZE = 100L * 1024 * 1024;
    private static final int MAX_CACHE_FILES = 400;
    private static final int PRUNE_TARGET_FILES = 300;
    private static final List<String> DEFAULT_SOFFICE_CANDIDATES = List.of(
        "/usr/bin/soffice",
        "/usr/bin/libreoffice",
        "/usr/local/bin/soffice",
        "/opt/homebrew/bin/soffice",
        "/Applications/LibreOffice.app/Contents/MacOS/soffice"
    );

    @Value("${multi-agent.preview.enabled:true}")
    private boolean enabled = true;

    @Value("${multi-agent.preview.soffice-bin:}")
    private String sofficeBin = "";

    @Value("${multi-agent.preview.docker-image:}")
    private String dockerImage = "";

    @Value("${multi-agent.preview.cache-dir:${java.io.tmpdir}/multi-agent-preview-cache}")
    private String cacheDir = System.getProperty("java.io.tmpdir") + "/multi-agent-preview-cache";

    @Value("${multi-agent.preview.timeout-seconds:60}")
    private int timeoutSeconds = 60;

    @Value("${multi-agent.preview.max-concurrent:2}")
    private int maxConcurrent = 2;

    private final ConcurrentHashMap<String, CompletableFuture<Path>> inflight = new ConcurrentHashMap<>();
    private volatile Semaphore concurrencyGate;

    @FunctionalInterface
    public interface SourceWriter {
        void writeTo(OutputStream out) throws IOException;
    }

    public boolean isSupportedFileName(String fileName) {
        return extractExtension(fileName) != null;
    }

    public String extractExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return null;
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return SUPPORTED_EXTENSIONS.contains(ext) ? ext : null;
    }

    /**
     * 获取或生成 Office 文件的高保真 PDF 缓存路径。
     *
     * @param cacheIdentity 唯一缓存标识（包含 fileId / storagePath / fileSize / fileName）
     * @param fileName      原始文件名（仅用于白名单后缀判定）
     * @param sourceWriter  缓存未命中时拉取原始文件内容写出回调
     */
    public Path getOrConvertPdf(String cacheIdentity, String fileName, SourceWriter sourceWriter) {
        if (!enabled) {
            throw new ServiceException("文档高保真预览转换未启用", 501);
        }
        String ext = extractExtension(fileName);
        if (ext == null) {
            throw new ServiceException("当前文件格式不支持高保真 PDF 预览", 400);
        }
        Path cacheRoot = ensureCacheRoot();
        String cacheKey = sha256Hex(cacheIdentity);
        Path cachedPdf = cacheRoot.resolve(cacheKey + ".pdf");
        if (isValidCachedPdf(cachedPdf)) {
            return cachedPdf;
        }

        CompletableFuture<Path> newTask = new CompletableFuture<>();
        CompletableFuture<Path> existing = inflight.putIfAbsent(cacheKey, newTask);
        if (existing != null) {
            return awaitInflight(existing);
        }

        try {
            if (isValidCachedPdf(cachedPdf)) {
                newTask.complete(cachedPdf);
                return cachedPdf;
            }
            Path converted = convertWithLimit(cacheRoot, cachedPdf, ext, sourceWriter);
            newTask.complete(converted);
            pruneCacheBestEffort(cacheRoot);
            return converted;
        } catch (RuntimeException e) {
            newTask.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(cacheKey, newTask);
        }
    }

    private Path awaitInflight(CompletableFuture<Path> future) {
        try {
            return future.get(Math.max(10, timeoutSeconds + 15L), TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ServiceException se) {
                throw se;
            }
            throw new ServiceException("文档高保真预览转换失败", 502);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("文档高保真预览已取消", 503);
        } catch (TimeoutException e) {
            throw new ServiceException("文档高保真预览转换超时，请稍后重试或下载原文件", 504);
        }
    }

    private Path convertWithLimit(Path cacheRoot, Path targetPdf, String ext, SourceWriter sourceWriter) {
        String image = dockerImage == null ? "" : dockerImage.strip();
        String localBin = image.isEmpty() ? resolveLocalSoffice() : null;
        if (image.isEmpty() && localBin == null) {
            throw new ServiceException("当前环境未检测到 LibreOffice 转换引擎", 501);
        }

        Semaphore gate = getGate();
        boolean acquired = false;
        try {
            acquired = gate.tryAcquire(Math.max(10, timeoutSeconds), TimeUnit.SECONDS);
            if (!acquired) {
                throw new ServiceException("当前文档预览转换任务繁忙，请稍后再试", 503);
            }
            if (isValidCachedPdf(targetPdf)) {
                return targetPdf;
            }
            return executeConversion(cacheRoot, targetPdf, ext, image, localBin, sourceWriter);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("文档预览转换被中断", 503);
        } finally {
            if (acquired) {
                gate.release();
            }
        }
    }

    private Path executeConversion(
        Path cacheRoot,
        Path targetPdf,
        String ext,
        String image,
        String localBin,
        SourceWriter sourceWriter
    ) {
        Path workRoot = cacheRoot.resolve("work");
        Path workDir = null;
        try {
            Files.createDirectories(workRoot);
            workDir = Files.createTempDirectory(workRoot, "lo-");
            setPermissionsBestEffort(workDir, "rwxrwxrwx");

            Path sourceFile = workDir.resolve("source." + ext);
            try (OutputStream out = Files.newOutputStream(sourceFile, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                sourceWriter.writeTo(out);
            }
            if (Files.size(sourceFile) == 0) {
                throw new ServiceException("文档内容为空，无法生成预览", 400);
            }
            if (Files.size(sourceFile) > MAX_CONVERT_SIZE) {
                throw new ServiceException("文档超过 100MB，请直接下载原文件查看", 400);
            }
            setPermissionsBestEffort(sourceFile, "rw-r--r--");

            List<String> command = buildCommand(workDir, sourceFile, ext, image, localBin);
            long startMs = System.currentTimeMillis();
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String output = readProcessOutputBounded(process.getInputStream());
            boolean finished = process.waitFor(Math.max(15, timeoutSeconds), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.warn("Office 转 PDF 超时 ext={}, mode={}", ext, image.isEmpty() ? "local" : "docker");
                throw new ServiceException("文档高保真转换超时，建议下载原文件查看", 504);
            }
            int exitCode = process.exitValue();
            Path producedPdf = workDir.resolve("source.pdf");
            if (exitCode != 0 || !isValidCachedPdf(producedPdf)) {
                log.warn("Office 转 PDF 失败 ext={}, mode={}, exitCode={}, output={}",
                    ext, image.isEmpty() ? "local" : "docker", exitCode, output);
                throw new ServiceException("文档高保真预览转换失败，建议下载原文件查看", 502);
            }

            try {
                Files.move(producedPdf, targetPdf, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(producedPdf, targetPdf, StandardCopyOption.REPLACE_EXISTING);
            }
            log.info("Office 转 PDF 成功 ext={}, mode={}, costMs={}, pdfBytes={}",
                ext, image.isEmpty() ? "local" : "docker", System.currentTimeMillis() - startMs, Files.size(targetPdf));
            return targetPdf;
        } catch (ServiceException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException("文档预览转换已取消", 503);
        } catch (IOException e) {
            log.warn("Office 转 PDF IO 异常: {}", e.getMessage());
            throw new ServiceException("文档高保真预览转换失败", 502);
        } finally {
            deleteRecursivelyBestEffort(workDir);
        }
    }

    protected List<String> buildCommand(Path workDir, Path sourceFile, String ext, String image, String localBin) throws IOException {
        if (!image.isEmpty()) {
            String shellCmd = "soffice --headless --nologo --nodefault --nofirststartwizard "
                + "-env:UserInstallation=file:///tmp/lo-profile "
                + "--convert-to pdf --outdir /convert /convert/source." + ext
                + " && chmod 666 /convert/source.pdf";
            return List.of(
                "docker", "run", "--rm",
                "--network=none",
                "--memory=1536m",
                "--cpus=2",
                "-e", "HOME=/tmp",
                "-e", "LANG=C.UTF-8",
                "-e", "LC_ALL=C.UTF-8",
                "-v", workDir.toAbsolutePath() + ":/convert",
                "-w", "/convert",
                image,
                "sh", "-c", shellCmd
            );
        }
        Path profileDir = workDir.resolve("profile");
        Files.createDirectories(profileDir);
        return List.of(
            localBin,
            "--headless",
            "--nologo",
            "--nodefault",
            "--nofirststartwizard",
            "-env:UserInstallation=" + profileDir.toUri(),
            "--convert-to", "pdf",
            "--outdir", workDir.toAbsolutePath().toString(),
            sourceFile.toAbsolutePath().toString()
        );
    }

    private String resolveLocalSoffice() {
        if (sofficeBin != null && !sofficeBin.isBlank()) {
            Path p = Path.of(sofficeBin.strip());
            if (Files.isExecutable(p)) {
                return p.toString();
            }
            return null;
        }
        for (String candidate : DEFAULT_SOFFICE_CANDIDATES) {
            Path p = Path.of(candidate);
            if (Files.isExecutable(p)) {
                return p.toString();
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(File.pathSeparator)) {
                for (String bin : List.of("soffice", "libreoffice")) {
                    Path p = Path.of(dir, bin);
                    if (Files.isExecutable(p)) {
                        return p.toString();
                    }
                }
            }
        }
        return null;
    }

    private Semaphore getGate() {
        Semaphore gate = concurrencyGate;
        if (gate == null) {
            synchronized (this) {
                gate = concurrencyGate;
                if (gate == null) {
                    gate = new Semaphore(Math.max(1, maxConcurrent));
                    concurrencyGate = gate;
                }
            }
        }
        return gate;
    }

    private Path ensureCacheRoot() {
        try {
            Path root = Path.of(cacheDir).toAbsolutePath().normalize();
            Files.createDirectories(root);
            return root;
        } catch (IOException e) {
            throw new ServiceException("无法初始化文档预览缓存目录", 500);
        }
    }

    private boolean isValidCachedPdf(Path pdfPath) {
        try {
            if (!Files.isRegularFile(pdfPath) || Files.size(pdfPath) < 16) {
                return false;
            }
            byte[] header = new byte[5];
            try (InputStream in = Files.newInputStream(pdfPath)) {
                if (in.read(header) < 5) {
                    return false;
                }
            }
            return "%PDF-".equals(new String(header, StandardCharsets.US_ASCII));
        } catch (IOException e) {
            return false;
        }
    }

    private void pruneCacheBestEffort(Path cacheRoot) {
        try (Stream<Path> stream = Files.list(cacheRoot)) {
            List<Path> pdfs = stream
                .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".pdf"))
                .toList();
            if (pdfs.size() <= MAX_CACHE_FILES) {
                return;
            }
            List<Path> sorted = new ArrayList<>(pdfs);
            sorted.sort(Comparator.comparingLong(this::safeLastModified));
            int toDelete = sorted.size() - PRUNE_TARGET_FILES;
            for (int i = 0; i < toDelete; i++) {
                Files.deleteIfExists(sorted.get(i));
            }
        } catch (IOException ignored) {
            // 缓存淘汰失败不影响正常预览响应
        }
    }

    private long safeLastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static String readProcessOutputBounded(InputStream input) {
        try (InputStream in = input) {
            byte[] buf = in.readNBytes(4096);
            return new String(buf, StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            return "";
        }
    }

    private static void setPermissionsBestEffort(Path path, String perms) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(perms));
        } catch (UnsupportedOperationException | IOException ignored) {
            // 非 POSIX 文件系统自动跳过
        }
    }

    private static void deleteRecursivelyBestEffort(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 忽略临时文件清理失败
                }
            });
        } catch (IOException ignored) {
            // 忽略临时目录遍历失败
        }
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
