package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/** 按部门汇总的 Token 消耗与成本视图。 */
@Data
public class MaDeptUsageVo implements Serializable {

    /** 部门ID（未分配部门为 -1） */
    private Long deptId;

    /** 部门名称 */
    private String deptName;

    /** 活跃用户数 */
    private Long userCount;

    /** 会话数 */
    private Long sessionCount;

    /** 对话轮次数 */
    private Long requestCount;

    /** 输入 Token 数 */
    private Long promptTokens;

    /** 输出 Token 数 */
    private Long completionTokens;

    /** 缓存命中读取 Token 数 */
    private Long cacheReadTokens;

    /** 总 Token 数 */
    private Long totalTokens;

    /** 缓存命中率（%） */
    private Double cacheHitRate;

    /** 估算成本（元） */
    private BigDecimal estimatedCost;
}
