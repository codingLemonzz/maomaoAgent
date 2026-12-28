package org.dromara.multiagent.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;

/** 按用户汇总的 Token 消耗与成本视图。 */
@Data
public class MaUserUsageVo implements Serializable {

    /** 用户ID */
    private Long userId;

    /** 登录账号 */
    private String userName;

    /** 用户昵称 */
    private String nickName;

    /** 所属部门ID（未分配为 -1） */
    private Long deptId;

    /** 所属部门名称 */
    private String deptName;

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

    /** 最近使用时间 */
    private String lastActiveTime;
}
