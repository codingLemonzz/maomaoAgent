package org.dromara.system.service;

import org.dromara.system.domain.bo.SysBrandingBo;
import org.dromara.system.domain.vo.SysBrandingVo;
import org.springframework.web.multipart.MultipartFile;

/**
 * 站点品牌与外观配置服务
 */
public interface ISysBrandingService {

    /**
     * 读取公开品牌配置
     */
    SysBrandingVo getPublicBranding();

    /**
     * 更新项目名称、简称与副标语
     */
    SysBrandingVo updateBranding(SysBrandingBo bo);

    /**
     * 上传并替换自定义 Logo
     */
    SysBrandingVo uploadLogo(MultipartFile file);

    /**
     * 恢复默认 Logo（保留名称配置）
     */
    SysBrandingVo resetLogo();

    /**
     * 一键恢复全部默认品牌配置（名称与 Logo）
     */
    SysBrandingVo resetAll();

    /**
     * 读取已保存的自定义 Logo 二进制数据
     */
    LogoPayload loadLogo();

    record LogoPayload(byte[] bytes, String contentType, String version) {
    }
}
