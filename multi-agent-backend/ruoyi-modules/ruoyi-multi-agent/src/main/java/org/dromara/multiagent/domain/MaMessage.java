package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.time.LocalDateTime;

/** ma_message 数据实体。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ma_message")
public class MaMessage extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId
    private Long id;

    /** 会话ID（ma_session.id） */
    private Long sessionId;

    /** 所属员工ID（防越权冗余字段） */
    private Long userId;

    /** 角色: USER / ASSISTANT */
    private String role;

    /** 消息正文（Markdown） */
    private String content;

    /** 主脑思考过程 */
    private String thinking;

    /** 单轮执行链路ID */
    private String traceId;

    /** 输入Token数 */
    private Integer promptTokens;

    /** 输出Token数 */
    private Integer completionTokens;

    /** 执行耗时（毫秒） */
    private Long costMs;

    /** 状态: RUNNING / DONE / FAILED / CANCELLED */
    private String status;

    /** 失败原因 */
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
