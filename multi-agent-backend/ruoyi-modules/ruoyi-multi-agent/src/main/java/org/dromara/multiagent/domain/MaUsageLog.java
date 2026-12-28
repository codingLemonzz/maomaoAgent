package org.dromara.multiagent.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** ma_usage_log AI 对话 Token 消耗与成本明细实体。 */
@Data
@TableName("ma_usage_log")
public class MaUsageLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键ID */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 统计日期（yyyy-MM-dd） */
    private LocalDate usageDate;

    /** 会话ID */
    private Long sessionId;

    /** 助手消息ID（唯一防重） */
    private Long messageId;

    /** 执行链路ID */
    private String traceId;

    /** 所属员工ID */
    private Long userId;

    /** 所属部门ID快照（无部门为 NULL） */
    private Long deptId;

    /** 主脑 Agent ID */
    private Long mainAgentId;

    /** 用量来源: CHAT / SUBAGENT / COMPACT / MEMORY_EXTRACT */
    private String usageType;

    /** 来源标识（如子 Agent 编码 / 压缩触发原因） */
    private String sourceCode;

    /** 实际调用模型编码 */
    private String modelCode;

    /** 模型显示名称快照 */
    private String modelName;

    /** 输入 Token 数 */
    private Long promptTokens;

    /** 输出 Token 数 */
    private Long completionTokens;

    /** 缓存命中读取 Token 数 */
    private Long cacheReadTokens;

    /** 总 Token 数（prompt + completion） */
    private Long totalTokens;

    /** 模型调用步数 */
    private Integer stepCount;

    /** 执行耗时（毫秒） */
    private Long costMs;

    /** 当时输入单价（元/百万 Token） */
    private BigDecimal inputUnitPrice;

    /** 当时输出单价（元/百万 Token） */
    private BigDecimal outputUnitPrice;

    /** 当时缓存单价（元/百万 Token） */
    private BigDecimal cacheUnitPrice;

    /** 估算成本（元） */
    private BigDecimal estimatedCost;

    /** 轮次终态: DONE / FAILED / CANCELLED */
    private String status;

    /** 创建时间 */
    private LocalDateTime createTime;
}
