package org.dromara.system.controller.system;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaIgnore;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.web.core.BaseController;
import org.dromara.system.domain.bo.SysBrandingBo;
import org.dromara.system.domain.vo.SysBrandingVo;
import org.dromara.system.service.ISysBrandingService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.concurrent.TimeUnit;

/**
 * 品牌与外观配置接口（支持一键修改 Logo 与项目名称）
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/system/branding")
public class SysBrandingController extends BaseController {

    private final ISysBrandingService brandingService;

    /**
     * 获取公开品牌配置（登录页/注册页/工作台首屏免登录读取）
     */
    @SaIgnore
    @GetMapping("/public")
    public R<SysBrandingVo> getPublicBranding() {
        return R.ok(brandingService.getPublicBranding());
    }

    /**
     * 获取当前已上传的自定义 Logo 图片流
     */
    @SaIgnore
    @GetMapping("/logo")
    public ResponseEntity<byte[]> getLogo() {
        ISysBrandingService.LogoPayload payload = brandingService.loadLogo();
        if (payload == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(payload.contentType()))
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .header("X-Content-Type-Options", "nosniff")
            .body(payload.bytes());
    }

    /**
     * 保存项目名称、简称与副标语
     */
    @SaCheckPermission("system:branding:edit")
    @Log(title = "品牌与外观", businessType = BusinessType.UPDATE)
    @PutMapping
    public R<SysBrandingVo> updateBranding(@Validated @RequestBody SysBrandingBo bo) {
        return R.ok(brandingService.updateBranding(bo));
    }

    /**
     * 上传并替换自定义 Logo（PNG/JPG/WebP，<= 2MB）
     */
    @SaCheckPermission("system:branding:edit")
    @Log(title = "品牌与外观", businessType = BusinessType.UPDATE)
    @PostMapping(value = "/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<SysBrandingVo> uploadLogo(@RequestPart("file") MultipartFile file) {
        return R.ok(brandingService.uploadLogo(file));
    }

    /**
     * 恢复默认 Logo（保留名称配置）
     */
    @SaCheckPermission("system:branding:edit")
    @Log(title = "品牌与外观", businessType = BusinessType.DELETE)
    @DeleteMapping("/logo")
    public R<SysBrandingVo> resetLogo() {
        return R.ok(brandingService.resetLogo());
    }

    /**
     * 一键恢复全部默认品牌配置
     */
    @SaCheckPermission("system:branding:edit")
    @Log(title = "品牌与外观", businessType = BusinessType.UPDATE)
    @PostMapping("/reset")
    public R<SysBrandingVo> resetAll() {
        return R.ok(brandingService.resetAll());
    }
}
