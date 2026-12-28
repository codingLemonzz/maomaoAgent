package org.dromara.multiagent.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaExecutionTrace;

import java.io.Serializable;
import java.time.LocalDateTime;

/** ma_execution_trace 响应视图。 */
@Data
@AutoMapper(target = MaExecutionTrace.class)
public class MaExecutionTraceVo implements Serializable {

    /** 主键ID */
    private Long id;

    /** 会话ID */
    private Long sessionId;

    /** 关联助手消息ID */
    private Long messageId;

    /** 所属员工ID */
    private Long userId;

    /** 单轮链路ID */
    private String traceId;

    /** 节点ID */
    private String spanId;

    /** 父节点ID */
    private String parentSpanId;

    /** 类型: PLAN / SKILL / TOOL / SCRIPT / SUBAGENT / FILE */
    private String spanType;

    /** 目标名称（如子Agent编码/Skill名/脚本命令） */
    private String targetName;

    /** 入参摘要JSON */
    private String inputJson;

    /** 执行输出摘要 */
    private String outputSummary;

    /** 状态: RUNNING / SUCCESS / FAILED */
    private String status;

    /** 耗时（毫秒） */
    private Long durationMs;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 执行开始时间戳（毫秒）。 */
    private Long startedAtMs;

    /** 完整事件及执行统计元数据 JSON。 */
    private String metaJson;

}
