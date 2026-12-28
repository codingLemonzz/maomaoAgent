package org.dromara.system.service.impl;

import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.domain.bo.SysBrandingBo;
import org.dromara.system.domain.bo.SysConfigBo;
import org.dromara.system.domain.vo.SysBrandingVo;
import org.dromara.system.mapper.SysConfigMapper;
import org.dromara.system.service.ISysBrandingService;
import org.dromara.system.service.ISysConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SysBrandingServiceImplTest {

    @TempDir
    Path tempDir;

    private final Map<String, SysConfig> store = new HashMap<>();
    private long idSeq = 1L;
    private SysBrandingServiceImpl service;

    @BeforeEach
    void setUp() {
        store.clear();
        ISysConfigService configService = mock(ISysConfigService.class);
        SysConfigMapper configMapper = mock(SysConfigMapper.class);

        when(configService.selectConfigByKey(anyString())).thenAnswer(inv -> {
            SysConfig cfg = store.get(inv.getArgument(0));
            return cfg == null ? "" : cfg.getConfigValue();
        });
        when(configService.insertConfig(any(SysConfigBo.class))).thenAnswer(inv -> {
            SysConfigBo bo = inv.getArgument(0);
            SysConfig cfg = new SysConfig();
            cfg.setConfigId(idSeq++);
            cfg.setConfigKey(bo.getConfigKey());
            cfg.setConfigName(bo.getConfigName());
            cfg.setConfigValue(bo.getConfigValue());
            store.put(bo.getConfigKey(), cfg);
            return bo.getConfigValue();
        });
        when(configService.updateConfig(any(SysConfigBo.class))).thenAnswer(inv -> {
            SysConfigBo bo = inv.getArgument(0);
            SysConfig cfg = store.get(bo.getConfigKey());
            assertNotNull(cfg);
            cfg.setConfigValue(bo.getConfigValue());
            return bo.getConfigValue();
        });

        service = new SysBrandingServiceImpl(configService, configMapper) {
            @Override
            protected SysConfig findConfigByKey(String key) {
                return store.get(key);
            }
        };
        service.setStorageBaseDir(tempDir.toString());
    }

    @Test
    void returnsDefaultBrandingWhenUnconfigured() {
        SysBrandingVo vo = service.getPublicBranding();
        assertEquals(SysBrandingServiceImpl.DEFAULT_SITE_NAME, vo.getSiteName());
        assertEquals(SysBrandingServiceImpl.DEFAULT_SHORT_NAME, vo.getShortName());
        assertEquals(SysBrandingServiceImpl.DEFAULT_SUBTITLE, vo.getSubtitle());
        assertFalse(vo.getHasCustomLogo());
        assertEquals("", vo.getLogoUrl());
        assertNull(service.loadLogo());
    }

    @Test
    void updatesBrandingUploadsLogoReplacesOldFormatAndResetsCleanly() {
        SysBrandingBo bo = new SysBrandingBo();
        bo.setSiteName("星云智能工作台");
        bo.setShortName("NebulaAI");
        bo.setSubtitle("NEBULA WORKSPACE");

        SysBrandingVo updated = service.updateBranding(bo);
        assertEquals("星云智能工作台", updated.getSiteName());
        assertEquals("NebulaAI", updated.getShortName());
        assertEquals("NEBULA WORKSPACE", updated.getSubtitle());

        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D};
        SysBrandingVo withPng = service.uploadLogo(new MockMultipartFile("file", "brand.png", "image/png", png));
        assertTrue(withPng.getHasCustomLogo());
        assertTrue(withPng.getLogoUrl().startsWith("/system/branding/logo?v="));
        assertTrue(Files.isRegularFile(tempDir.resolve("branding/logo.png")));

        ISysBrandingService.LogoPayload loadedPng = service.loadLogo();
        assertNotNull(loadedPng);
        assertEquals("image/png", loadedPng.contentType());
        assertArrayEquals(png, loadedPng.bytes());

        // 替换为 JPG 时自动删除旧 PNG
        byte[] jpg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1};
        service.uploadLogo(new MockMultipartFile("file", "brand.jpg", "image/jpeg", jpg));
        assertFalse(Files.exists(tempDir.resolve("branding/logo.png")));
        assertTrue(Files.isRegularFile(tempDir.resolve("branding/logo.jpg")));
        assertEquals("image/jpeg", service.loadLogo().contentType());

        // 仅重置 Logo 时保留自定义名称
        SysBrandingVo logoReset = service.resetLogo();
        assertFalse(logoReset.getHasCustomLogo());
        assertEquals("", logoReset.getLogoUrl());
        assertEquals("星云智能工作台", logoReset.getSiteName());
        assertNull(service.loadLogo());

        // 一键恢复全部默认
        SysBrandingVo allReset = service.resetAll();
        assertEquals(SysBrandingServiceImpl.DEFAULT_SITE_NAME, allReset.getSiteName());
        assertEquals(SysBrandingServiceImpl.DEFAULT_SHORT_NAME, allReset.getShortName());
        assertEquals(SysBrandingServiceImpl.DEFAULT_SUBTITLE, allReset.getSubtitle());
    }

    @Test
    void rejectsEmptySvgOversizedAndInvalidLogoUploads() {
        assertThrows(ServiceException.class, () ->
            service.uploadLogo(new MockMultipartFile("file", "a.png", "image/png", new byte[0])));
        assertThrows(ServiceException.class, () ->
            service.uploadLogo(new MockMultipartFile("file", "a.svg", "image/svg+xml",
                "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8))));
        assertThrows(ServiceException.class, () ->
            service.uploadLogo(new MockMultipartFile("file", "fake.png", "image/png",
                "not a real png payload".getBytes(StandardCharsets.UTF_8))));
        assertThrows(ServiceException.class, () ->
            service.uploadLogo(new MockMultipartFile("file", "big.png", "image/png", new byte[2 * 1024 * 1024 + 1])));
    }

    @Test
    void writeMethodsReturnFreshValuesEvenWhenTransactionCacheIsStillStale() {
        // 模拟 Spring 事务提交前 @CachePut 尚未刷入 Redis（selectConfigByKey 仍返回旧缓存值）
        ISysConfigService staleCacheConfig = mock(ISysConfigService.class);
        SysConfigMapper mapper = mock(SysConfigMapper.class);
        Map<String, SysConfig> db = new HashMap<>();

        when(staleCacheConfig.selectConfigByKey(anyString())).thenReturn("");
        when(staleCacheConfig.insertConfig(any(SysConfigBo.class))).thenAnswer(inv -> {
            SysConfigBo bo = inv.getArgument(0);
            SysConfig cfg = new SysConfig();
            cfg.setConfigId(idSeq++);
            cfg.setConfigKey(bo.getConfigKey());
            cfg.setConfigValue(bo.getConfigValue());
            db.put(bo.getConfigKey(), cfg);
            return bo.getConfigValue();
        });
        when(staleCacheConfig.updateConfig(any(SysConfigBo.class))).thenAnswer(inv -> {
            SysConfigBo bo = inv.getArgument(0);
            db.get(bo.getConfigKey()).setConfigValue(bo.getConfigValue());
            return bo.getConfigValue();
        });

        SysBrandingServiceImpl txService = new SysBrandingServiceImpl(staleCacheConfig, mapper) {
            @Override
            protected SysConfig findConfigByKey(String key) {
                return db.get(key);
            }
        };
        txService.setStorageBaseDir(tempDir.toString());

        SysBrandingBo bo = new SysBrandingBo();
        bo.setSiteName("星河工作台");
        bo.setShortName("StarAgent");
        bo.setSubtitle("STAR WORKSPACE");
        SysBrandingVo saved = txService.updateBranding(bo);
        assertEquals("星河工作台", saved.getSiteName());

        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D};
        SysBrandingVo uploaded = txService.uploadLogo(new MockMultipartFile("file", "new.png", "image/png", png));
        assertTrue(uploaded.getHasCustomLogo());
        assertTrue(uploaded.getLogoUrl().startsWith("/system/branding/logo?v="));
        assertEquals("星河工作台", uploaded.getSiteName());

        SysBrandingVo reset = txService.resetAll();
        assertFalse(reset.getHasCustomLogo());
        assertEquals("", reset.getLogoUrl());
        assertEquals(SysBrandingServiceImpl.DEFAULT_SITE_NAME, reset.getSiteName());
    }
}
