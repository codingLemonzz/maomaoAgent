package org.dromara.system.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.bo.SysBrandingBo;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysBrandingVo;
import org.dromara.system.mapper.SysConfigMapper;
import org.dromara.system.service.ISysBrandingService;
import org.dromara.system.service.ISysConfigService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Set;

/**
 * 站点品牌与外观配置服务实现（基于 sys_config + 本地持久化目录，兼容 Docker/Podman local 模式）
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class SysBrandingServiceImpl implements ISysBrandingService {

    public static final String KEY_SITE_NAME = "sys.brand.name";
    public static final String KEY_SHORT_NAME = "sys.brand.shortName";
    public static final String KEY_SUBTITLE = "sys.brand.subtitle";
    public static final String KEY_LOGO_FILE = "sys.brand.logoFile";
    public static final String KEY_LOGO_VERSION = "sys.brand.logoVersion";

    public static final String DEFAULT_SITE_NAME = "MaoMaoAgent 智能工作台";
    public static final String DEFAULT_SHORT_NAME = "MaoMaoAgent";
    public static final String DEFAULT_SUBTITLE = "MAOMAO AI WORKSPACE";

    private static final long MAX_LOGO_BYTES = 2L * 1024 * 1024;
    private static final Set<String> ALLOWED_FILES = Set.of("logo.png", "logo.jpg", "logo.webp");
    private static final Map<String, String> FILE_CONTENT_TYPES = Map.of(
        "logo.png", "image/png",
        "logo.jpg", "image/jpeg",
        "logo.webp", "image/webp"
    );

    private final ISysConfigService configService;
    private final SysConfigMapper configMapper;

    @Value("${multi-agent.file.local-storage-dir:${java.io.tmpdir}/multi-agent-files}")
    private String storageBaseDir = System.getProperty("java.io.tmpdir") + "/multi-agent-files";

    /** 测试或自定义覆盖持久化根目录。 */
    public void setStorageBaseDir(String storageBaseDir) {
        this.storageBaseDir = storageBaseDir;
    }

    @Override
    public SysBrandingVo getPublicBranding() {
        String rawSiteName = configService.selectConfigByKey(KEY_SITE_NAME);
        String rawShortName = configService.selectConfigByKey(KEY_SHORT_NAME);
        String rawSubtitle = configService.selectConfigByKey(KEY_SUBTITLE);
        String logoFile = StringUtils.blankToDefault(configService.selectConfigByKey(KEY_LOGO_FILE), "").strip();
        String logoVersion = StringUtils.blankToDefault(configService.selectConfigByKey(KEY_LOGO_VERSION), "").strip();
        return buildBrandingVo(rawSiteName, rawShortName, rawSubtitle, logoFile, logoVersion);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysBrandingVo updateBranding(SysBrandingBo bo) {
        String siteName = sanitizeText(bo.getSiteName(), 40, "项目名称不能为空");
        String shortName = sanitizeText(bo.getShortName(), 24, "项目简称不能为空");
        String subtitle = bo.getSubtitle() == null ? "" : bo.getSubtitle().strip();
        if (subtitle.length() > 60) {
            throw new ServiceException("副标语长度不能超过 60 个字符");
        }
        upsertConfig(KEY_SITE_NAME, "品牌外观-项目名称", siteName);
        upsertConfig(KEY_SHORT_NAME, "品牌外观-项目简称", shortName);
        upsertConfig(KEY_SUBTITLE, "品牌外观-英文副标语", subtitle);
        // 避免在事务提交前读取延迟刷新的 Redis 缓存，直接组合当前写入值与最新 Logo 状态返回
        String logoFile = readFreshConfigValue(KEY_LOGO_FILE);
        String logoVersion = readFreshConfigValue(KEY_LOGO_VERSION);
        return buildBrandingVo(siteName, shortName, subtitle, logoFile, logoVersion);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysBrandingVo uploadLogo(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ServiceException("请选择要上传的 Logo 图片");
        }
        if (file.getSize() > MAX_LOGO_BYTES) {
            throw new ServiceException("Logo 图片大小不能超过 2MB");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ServiceException("读取上传图片失败");
        }
        if (bytes.length == 0 || bytes.length > MAX_LOGO_BYTES) {
            throw new ServiceException("Logo 图片大小必须在 1B 至 2MB 之间");
        }
        String fileName = detectAllowedImageFileName(bytes);
        if (fileName == null) {
            throw new ServiceException("仅支持 PNG、JPG、WebP 格式的有效图片文件");
        }

        Path dir = resolveBrandingDir();
        try {
            Files.createDirectories(dir);
            Path temp = dir.resolve(fileName + ".tmp").normalize();
            Path target = dir.resolve(fileName).normalize();
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            for (String candidate : ALLOWED_FILES) {
                if (!candidate.equals(fileName)) {
                    Files.deleteIfExists(dir.resolve(candidate).normalize());
                }
            }
        } catch (IOException e) {
            log.error("保存品牌 Logo 失败", e);
            throw new ServiceException("保存 Logo 文件失败，请检查服务器目录权限");
        }

        String version = String.valueOf(System.currentTimeMillis());
        upsertConfig(KEY_LOGO_FILE, "品牌外观-自定义Logo文件", fileName);
        upsertConfig(KEY_LOGO_VERSION, "品牌外观-Logo版本号", version);
        return buildBrandingVo(
            readFreshConfigValue(KEY_SITE_NAME),
            readFreshConfigValue(KEY_SHORT_NAME),
            readFreshConfigValue(KEY_SUBTITLE),
            fileName,
            version
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysBrandingVo resetLogo() {
        Path dir = resolveBrandingDir();
        for (String candidate : ALLOWED_FILES) {
            try {
                Files.deleteIfExists(dir.resolve(candidate).normalize());
            } catch (IOException e) {
                log.warn("清理历史 Logo 文件失败: {}", candidate, e);
            }
        }
        upsertConfig(KEY_LOGO_FILE, "品牌外观-自定义Logo文件", "");
        upsertConfig(KEY_LOGO_VERSION, "品牌外观-Logo版本号", "");
        return buildBrandingVo(
            readFreshConfigValue(KEY_SITE_NAME),
            readFreshConfigValue(KEY_SHORT_NAME),
            readFreshConfigValue(KEY_SUBTITLE),
            "",
            ""
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysBrandingVo resetAll() {
        Path dir = resolveBrandingDir();
        for (String candidate : ALLOWED_FILES) {
            try {
                Files.deleteIfExists(dir.resolve(candidate).normalize());
            } catch (IOException e) {
                log.warn("清理历史 Logo 文件失败: {}", candidate, e);
            }
        }
        upsertConfig(KEY_LOGO_FILE, "品牌外观-自定义Logo文件", "");
        upsertConfig(KEY_LOGO_VERSION, "品牌外观-Logo版本号", "");
        upsertConfig(KEY_SITE_NAME, "品牌外观-项目名称", DEFAULT_SITE_NAME);
        upsertConfig(KEY_SHORT_NAME, "品牌外观-项目简称", DEFAULT_SHORT_NAME);
        upsertConfig(KEY_SUBTITLE, "品牌外观-英文副标语", DEFAULT_SUBTITLE);
        return buildBrandingVo(DEFAULT_SITE_NAME, DEFAULT_SHORT_NAME, DEFAULT_SUBTITLE, "", "");
    }

    private SysBrandingVo buildBrandingVo(String rawSiteName, String rawShortName, String rawSubtitle,
                                          String rawLogoFile, String rawLogoVersion) {
        boolean initialized = StringUtils.isNotBlank(rawSiteName) || StringUtils.isNotBlank(rawShortName);
        String siteName = StringUtils.isBlank(rawSiteName) ? DEFAULT_SITE_NAME : rawSiteName.strip();
        String shortName = StringUtils.isBlank(rawShortName) ? DEFAULT_SHORT_NAME : rawShortName.strip();
        String subtitle = initialized
            ? (rawSubtitle == null ? "" : rawSubtitle.strip())
            : (StringUtils.isBlank(rawSubtitle) ? DEFAULT_SUBTITLE : rawSubtitle.strip());
        String logoFile = rawLogoFile == null ? "" : rawLogoFile.strip();
        String logoVersion = rawLogoVersion == null ? "" : rawLogoVersion.strip();

        boolean hasCustomLogo = false;
        String logoUrl = "";
        if (ALLOWED_FILES.contains(logoFile)) {
            Path target = resolveBrandingDir().resolve(logoFile).normalize();
            if (Files.isRegularFile(target)) {
                hasCustomLogo = true;
                String ver = StringUtils.isNotBlank(logoVersion) ? logoVersion : "1";
                logoUrl = "/system/branding/logo?v=" + ver;
            }
        }

        SysBrandingVo vo = new SysBrandingVo();
        vo.setSiteName(siteName);
        vo.setShortName(shortName);
        vo.setSubtitle(subtitle);
        vo.setHasCustomLogo(hasCustomLogo);
        vo.setLogoUrl(logoUrl);
        vo.setLogoVersion(hasCustomLogo ? logoVersion : "");
        return vo;
    }

    private String readFreshConfigValue(String key) {
        SysConfig record = findConfigByKey(key);
        if (record == null || record.getConfigValue() == null) {
            return "";
        }
        return record.getConfigValue().strip();
    }

    @Override
    public LogoPayload loadLogo() {
        String logoFile = StringUtils.blankToDefault(configService.selectConfigByKey(KEY_LOGO_FILE), "").strip();
        if (!ALLOWED_FILES.contains(logoFile)) {
            return null;
        }
        Path target = resolveBrandingDir().resolve(logoFile).normalize();
        if (!Files.isRegularFile(target)) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(target);
            String contentType = FILE_CONTENT_TYPES.getOrDefault(logoFile, "application/octet-stream");
            String version = StringUtils.blankToDefault(configService.selectConfigByKey(KEY_LOGO_VERSION), "1").strip();
            return new LogoPayload(bytes, contentType, version);
        } catch (IOException e) {
            log.warn("读取自定义 Logo 文件失败: {}", target, e);
            return null;
        }
    }

    private Path resolveBrandingDir() {
        String base = StringUtils.blankToDefault(storageBaseDir, System.getProperty("java.io.tmpdir") + "/multi-agent-files");
        return Paths.get(base, "branding").toAbsolutePath().normalize();
    }

    protected SysConfig findConfigByKey(String key) {
        return configMapper.lambda().eq(SysConfig::getConfigKey, key).one();
    }

    private void upsertConfig(String key, String name, String value) {
        SysConfig existing = findConfigByKey(key);
        SysConfigBo bo = new SysConfigBo();
        bo.setConfigName(name);
        bo.setConfigKey(key);
        bo.setConfigValue(value == null ? "" : value);
        bo.setConfigType(SystemConstants.YES);
        bo.setRemark("站点品牌与外观配置");
        if (existing != null) {
            bo.setConfigId(existing.getConfigId());
            configService.updateConfig(bo);
        } else {
            configService.insertConfig(bo);
        }
    }

    private static String sanitizeText(String raw, int maxLen, String emptyMessage) {
        if (raw == null || raw.isBlank()) {
            throw new ServiceException(emptyMessage);
        }
        String trimmed = raw.strip();
        if (trimmed.length() > maxLen) {
            throw new ServiceException("输入内容长度不能超过 " + maxLen + " 个字符");
        }
        return trimmed;
    }

    /** 严格通过文件头魔数识别 PNG / JPEG / WebP，拒绝 SVG 与伪装扩展名文件。 */
    static String detectAllowedImageFileName(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            return null;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47
            && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "logo.png";
        }
        // JPEG: FF D8 FF
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "logo.jpg";
        }
        // WebP: RIFF....WEBP
        if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
            && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "logo.webp";
        }
        // 明确拒绝文本/SVG 等内容
        String head = new String(bytes, 0, Math.min(bytes.length, 64), StandardCharsets.UTF_8).toLowerCase();
        if (head.contains("<svg") || head.contains("<?xml")) {
            return null;
        }
        return null;
    }
}
