package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 创建企业内只读分享链接参数。 */
@Data
public class MaSessionShareCreateBo {

    /** 有效天数：0 或 null 表示长期有效，支持 1~365 天。 */
    @Min(value = 0, message = "有效天数不能为负数")
    @Max(value = 365, message = "有效天数最长支持 365 天")
    private Integer expireDays;

    /** 自定义分享标题（为空时自动取当前会话标题）。 */
    @Size(max = 200, message = "分享标题最长 200 字符")
    private String title;
}
