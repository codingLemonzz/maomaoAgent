package org.dromara.system.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 站点品牌与外观展示对象
 */
@Data
public class SysBrandingVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目全称（如：MaoMaoAgent 智能工作台） */
    private String siteName;

    /** 简称/角标名（如：MaoMaoAgent） */
    private String shortName;

    /** 英文副标语 / Eyebrow（如：MAOMAO AI WORKSPACE） */
    private String subtitle;

    /** 自定义 Logo 访问路径（未自定义时为空串，前端回退内置默认 Logo） */
    private String logoUrl;

    /** 是否已上传自定义 Logo */
    private Boolean hasCustomLogo;

    /** Logo 版本号（用于破除浏览器缓存） */
    private String logoVersion;
}
