package org.dromara.system.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 站点品牌与外观更新参数
 */
@Data
public class SysBrandingBo {

    /** 项目全称 */
    @NotBlank(message = "项目名称不能为空")
    @Size(max = 40, message = "项目名称长度不能超过 40 个字符")
    private String siteName;

    /** 简称/角标名 */
    @NotBlank(message = "项目简称不能为空")
    @Size(max = 24, message = "项目简称长度不能超过 24 个字符")
    private String shortName;

    /** 英文副标语（可选） */
    @Size(max = 60, message = "副标语长度不能超过 60 个字符")
    private String subtitle;
}
