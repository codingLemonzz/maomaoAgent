package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaMessage;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_message 写入及查询参数。 */
@Data
@AutoMapper(target = MaMessage.class, reverseConvertGenerate = false)
public class MaMessageBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 会话ID（ma_session.id） */
    private Long sessionId;

    /** 所属员工ID（防越权冗余字段） */
    private Long userId;

    /** 角色: USER / ASSISTANT */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String role;

    /** 消息正文（Markdown） */
    private String content;

    /** 主脑思考过程 */
    private String thinking;

    /** 单轮执行链路ID */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String traceId;

    /** 输入Token数 */
    private Integer promptTokens;

    /** 输出Token数 */
    private Integer completionTokens;

    /** 执行耗时（毫秒） */
    private Long costMs;

    /** 状态: RUNNING / DONE / FAILED / CANCELLED */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String status;

    /** 失败原因 */
    @Size(max = 1000, groups = {AddGroup.class, EditGroup.class})
    private String errorMsg;

    /** 模型执行步数。 */
    private Integer stepCount;

    /** 首 Token 延迟（毫秒）。 */
    private Long ttftMs;

    /** 模型总耗时（毫秒）。 */
    private Long llmMs;

    /** 工具总耗时（毫秒）。 */
    private Long toolMs;

    /** 缓存命中 Token 数。 */
    private Integer cacheReadTokens;

    /** 上下文窗口 Token 数。 */
    private Integer contextWindow;

}
