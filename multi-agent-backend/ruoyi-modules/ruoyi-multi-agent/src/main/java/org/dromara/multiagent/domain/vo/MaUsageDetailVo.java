package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/** 单轮对话 Token 消耗与成本明细视图。 */
@Data
public class MaUsageDetailVo implements Serializable {

    /** 明细ID */
    private String id;

    /** 统计日期 */
    private String usageDate;

    /** 会话ID */
    private String sessionId;

    /** 会话标题 */
    private String sessionTitle;

    /** 消息ID */
    private String messageId;

    /** 用户ID */
    private String userId;

    /** 登录账号 */
    private String userName;

    /** 用户昵称 */
    private String nickName;

    /** 部门ID */
    private String deptId;

    /** 部门名称 */
    private String deptName;

    /** 模型编码 */
    private String modelCode;

    /** 模型名称 */
    private String modelName;

    /** 用量来源: CHAT / SUBAGENT / COMPACT / MEMORY_EXTRACT */
    private String usageType;

    /** 来源标识（子 Agent 编码等） */
    private String sourceCode;

    /** 输入 Token 数 */
    private Long promptTokens;

    /** 输出 Token 数 */
    private Long completionTokens;

    /** 缓存命中读取 Token 数 */
    private Long cacheReadTokens;

    /** 总 Token 数 */
    private Long totalTokens;

    /** 执行步数 */
    private Integer stepCount;

    /** 耗时（毫秒） */
    private Long costMs;

    /** 估算成本（元） */
    private BigDecimal estimatedCost;

    /** 状态 */
    private String status;

    /** 创建时间 */
    private String createTime;
}
