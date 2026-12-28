package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaMessage;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_message 响应视图。 */
@Data
@AutoMapper(target = MaMessage.class)
public class MaMessageVo implements Serializable {

    /** 主键ID */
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

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private LocalDateTime updateTime;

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
