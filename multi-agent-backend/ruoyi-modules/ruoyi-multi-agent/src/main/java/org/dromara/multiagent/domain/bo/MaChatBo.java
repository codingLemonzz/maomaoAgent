package org.dromara.multiagent.domain.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.io.Serializable;
import java.util.List;

/** 一轮员工对话；用户身份和授权清单只能由服务端生成。 */
@Data
public class MaChatBo implements Serializable {
    /** 个人会话 ID。 */
    @NotNull
    private Long sessionId;
    /** 本轮用户输入。 */
    @NotBlank
    @Size(max = 100000)
    private String prompt;
    /** 本人当前会话中的附件或历史产物 ID。 */
    @Size(max = 100)
    private List<Long> fileIds;
    /** 执行模式：缺省 WORKSPACE_WRITE，可选 READ_ONLY，由服务层严格校验。 */
    private String executionMode;
    /** 本轮选用的模型编码，缺省时优先使用员工有权访问的主脑模型。 */
    @Size(max = 100)
    private String modelName;
}
