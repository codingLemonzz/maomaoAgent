package org.dromara.multiagent.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.multiagent.domain.MaExecutionTrace;
import jakarta.validation.constraints.*;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;

import java.io.Serializable;

/** ma_execution_trace 写入及查询参数。 */
@Data
@AutoMapper(target = MaExecutionTrace.class, reverseConvertGenerate = false)
public class MaExecutionTraceBo implements Serializable {

    /** 主键ID */
    @NotNull(groups = EditGroup.class)
    private Long id;

    /** 会话ID */
    private Long sessionId;

    /** 关联助手消息ID */
    private Long messageId;

    /** 所属员工ID */
    private Long userId;

    /** 单轮链路ID */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String traceId;

    /** 节点ID */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String spanId;

    /** 父节点ID */
    @Size(max = 64, groups = {AddGroup.class, EditGroup.class})
    private String parentSpanId;

    /** 类型: PLAN / SKILL / TOOL / SCRIPT / SUBAGENT / FILE */
    @Size(max = 24, groups = {AddGroup.class, EditGroup.class})
    private String spanType;

    /** 目标名称（如子Agent编码/Skill名/脚本命令） */
    @Size(max = 128, groups = {AddGroup.class, EditGroup.class})
    private String targetName;

    /** 入参摘要JSON */
    private String inputJson;

    /** 执行输出摘要 */
    private String outputSummary;

    /** 状态: RUNNING / SUCCESS / FAILED */
    @Size(max = 16, groups = {AddGroup.class, EditGroup.class})
    private String status;

    /** 耗时（毫秒） */
    private Long durationMs;

    /** 执行开始时间戳（毫秒）。 */
    private Long startedAtMs;

    /** 完整事件及执行统计元数据 JSON。 */
    private String metaJson;

}
