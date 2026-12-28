package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理员处理 Badcase 反馈参数。 */
@Data
public class MaFeedbackHandleBo {

    /** OPEN / RESOLVED / IGNORED */
    @NotBlank(message = "处理状态不能为空")
    private String status;

    @Size(max = 500, message = "处理备注最长 500 字符")
    private String handleNote;
}
